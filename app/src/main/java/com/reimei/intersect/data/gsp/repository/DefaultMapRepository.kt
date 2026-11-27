package com.reimei.intersect.data.gsp.repository

import com.reimei.intersect.data.AppLog
import com.reimei.intersect.data.gsp.GspClock
import com.reimei.intersect.data.gsp.GspException
import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.schema.GspMigrations
import com.reimei.intersect.data.gsp.schema.GspSchema
import com.reimei.intersect.data.gsp.schema.MapMigration
import com.reimei.intersect.data.gsp.schema.SchemaCheck
import com.reimei.intersect.data.gsp.serialization.GspCodec
import com.reimei.intersect.data.gsp.serialization.GspDecoded
import com.reimei.intersect.data.gsp.storage.InMemoryMapStorage
import com.reimei.intersect.data.gsp.storage.MapStorage
import com.reimei.intersect.data.gsp.validation.GspValidator
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.strField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * [MapRepository] 的默认实现。
 *
 * 写路径统一是「**读整份 → 变换 → 校验 → 整份原子替换**」:
 * - 一份地图就是一个文件,所以一次变更天然是一个事务(不存在跨表半更新),不需要额外的事务 API;
 *   需要一次改多处时,用 [updateMap] 传入整份新文档即可;
 * - 校验不过就不写,失败后磁盘内容与调用前**逐字节相同**(T19);
 * - 同一个 mapId 的写操作用 [Mutex] 串行(不同地图互不阻塞),避免并发读改写丢更新。
 *
 * 两条读取守则:
 * - 版本不认识就失败,不静默兼容(见 [GspSchema]);
 * - 解析期丢过实体(缺主键这类)就**禁止覆盖写**:否则一次普通的新增地点,会把那条读不出来的
 *   实体永久删掉 —— 那是不可恢复的静默数据丢失,比报错严重得多。
 *
 * @param clock 写 `updatedAt` 用的时钟。单测注入固定时钟,断言「写进去再读出来完全一样」。
 * @param migrations 版本迁移表,默认取 [GspSchema.MIGRATIONS](一期为空)。
 */
class DefaultMapRepository(
  private val storage: MapStorage,
  private val clock: GspClock = GspClock.SYSTEM,
  private val migrations: List<MapMigration> = GspSchema.MIGRATIONS,
) : MapRepository {

  private val locks = ConcurrentHashMap<String, Mutex>()

  private fun lockOf(mapId: MapId): Mutex = locks.getOrPut(mapId.value) { Mutex() }

  // —— 地图 ——

  override suspend fun createMap(map: MapData): Result<MapData> = runCatchingGsp {
    lockOf(map.mapId).withLock {
      withContext(Dispatchers.IO) {
        if (storage.exists(map.mapId)) throw GspException.MapAlreadyExists(map.mapId)
        persist(map, emptyList())
      }
    }
  }

  override suspend fun getMap(mapId: MapId): Result<MapData> = runCatchingGsp {
    lockOf(mapId).withLock { withContext(Dispatchers.IO) { readOrThrow(mapId).map } }
  }

  override suspend fun getMapDetailed(mapId: MapId): Result<GspDecoded> = runCatchingGsp {
    lockOf(mapId).withLock {
      withContext(Dispatchers.IO) {
        val read = readOrThrow(mapId)
        GspDecoded(read.map, read.warnings, read.unreadable)
      }
    }
  }

  /**
   * 列出全部地图,按 mapId 排序。
   *
   * **刻意 fail-fast**:任何一份地图读不出来(坏了 / 版本不认识)整个调用就失败,
   * 并在异常信息里点名是哪一张。悄悄跳过坏文件会让上层以为「这张图不存在了」,
   * 而正确处置方式是让用户看到「某某地图打不开」。
   */
  override suspend fun getAllMaps(): Result<List<MapData>> = runCatchingGsp {
    withContext(Dispatchers.IO) {
      storage.listMapIds().sortedBy { it.value }.map { readOrThrow(it).map }
    }
  }

  override suspend fun updateMap(map: MapData): Result<MapData> = mutate(map.mapId) { current ->
    // 只允许改内容,不允许借 update 换 mapId 或伪造 createdAt
    map.copy(mapId = current.mapId, createdAt = current.createdAt)
  }

  override suspend fun deleteMap(mapId: MapId): Result<Unit> = runCatchingGsp {
    lockOf(mapId).withLock {
      withContext(Dispatchers.IO) {
        if (!storage.exists(mapId)) throw GspException.MapNotFound(mapId)
        if (!storage.delete(mapId)) throw GspException.Storage("删除地图失败:$mapId")
      }
    }
  }

  // —— 地点 ——

  override suspend fun addLocation(mapId: MapId, location: Location): Result<MapData> =
    mutate(mapId) { current -> current.copy(locations = current.locations + location) }

  override suspend fun getLocation(mapId: MapId, locationId: LocationId): Result<Location> = runCatchingGsp {
    lockOf(mapId).withLock {
      withContext(Dispatchers.IO) {
        readOrThrow(mapId).map.location(locationId)
          ?: throw GspException.LocationNotFound(mapId, locationId)
      }
    }
  }

  override suspend fun updateLocation(mapId: MapId, location: Location): Result<MapData> =
    mutate(mapId) { current ->
      if (current.location(location.id) == null) throw GspException.LocationNotFound(mapId, location.id)
      current.copy(locations = current.locations.map { if (it.id == location.id) location else it })
    }

  override suspend fun deleteLocation(mapId: MapId, locationId: LocationId): Result<MapData> =
    mutate(mapId) { current ->
      if (current.location(locationId) == null) throw GspException.LocationNotFound(mapId, locationId)
      current.copy(
        // 联动清理:指向它的关系与限制全部删掉,不留孤儿引用
        relations = current.relations.filterNot {
          it.fromLocationId == locationId || it.toLocationId == locationId
        },
        travelConstraints = current.travelConstraints.filterNot {
          it.fromLocationId == locationId || it.toLocationId == locationId
        },
        // 子地点不跟着删,只把上级置空:删一个地点不该把整棵子树炸掉
        locations = current.locations
          .filterNot { it.id == locationId }
          .map { if (it.parentId == locationId) it.copy(parentId = null) else it },
      )
    }

  // —— 空间关系 ——

  override suspend fun addRelation(mapId: MapId, relation: SpatialRelation): Result<MapData> =
    mutate(mapId) { current -> current.copy(relations = current.relations + relation) }

  override suspend fun getRelations(mapId: MapId): Result<List<SpatialRelation>> = runCatchingGsp {
    lockOf(mapId).withLock { withContext(Dispatchers.IO) { readOrThrow(mapId).map.relations } }
  }

  override suspend fun deleteRelation(mapId: MapId, relationId: RelationId): Result<MapData> =
    mutate(mapId) { current ->
      if (current.relations.none { it.relationId == relationId }) {
        throw GspException.RelationNotFound(mapId, relationId)
      }
      current.copy(relations = current.relations.filterNot { it.relationId == relationId })
    }

  // —— 通行限制 ——

  override suspend fun addTravelConstraint(mapId: MapId, constraint: TravelConstraint): Result<MapData> =
    mutate(mapId) { current ->
      current.copy(travelConstraints = current.travelConstraints + constraint)
    }

  override suspend fun getTravelConstraints(mapId: MapId): Result<List<TravelConstraint>> = runCatchingGsp {
    lockOf(mapId).withLock { withContext(Dispatchers.IO) { readOrThrow(mapId).map.travelConstraints } }
  }

  override suspend fun deleteTravelConstraint(mapId: MapId, constraintId: ConstraintId): Result<MapData> =
    mutate(mapId) { current ->
      if (current.travelConstraints.none { it.constraintId == constraintId }) {
        throw GspException.ConstraintNotFound(mapId, constraintId)
      }
      current.copy(travelConstraints = current.travelConstraints.filterNot { it.constraintId == constraintId })
    }

  // —— 内部 ——

  /** 读整份 → 变换 → 重新盖 updatedAt → 校验 → 原子落盘。 */
  private suspend fun mutate(
    mapId: MapId,
    transform: (MapData) -> MapData,
  ): Result<MapData> = runCatchingGsp {
    lockOf(mapId).withLock {
      withContext(Dispatchers.IO) {
        val read = readOrThrow(mapId)
        if (read.unreadable > 0) {
          // 这份文档里有内容读不出来:整份写回去等于把它们删了,宁可拒绝。
          // 想看到底是哪些内容,用 getMapDetailed()(告警对调用方可读,不只是日志)。
          throw GspException.Format(
            "地图 '$mapId' 有 ${read.unreadable} 处内容无法解析,写入会把它们丢掉,已拒绝覆盖。"
              + "请先修好文件或重新导出(用 getMapDetailed 可查看具体告警)",
          )
        }
        persist(transform(read.map).copy(updatedAt = clock.nowIso()), read.warnings)
      }
    }
  }

  /**
   * 校验 + 整份写入。校验不过抛 [GspException.Invalid],此时**没有任何写入发生**。
   *
   * [decodeWarnings] 原样并进校验报告:解析期的每一次退化都要跟着数据一起可见。
   */
  private fun persist(map: MapData, decodeWarnings: List<String>): MapData {
    val report = GspValidator.validate(map, decodeWarnings, migrations)
    if (!report.valid) throw GspException.Invalid(report)
    storage.write(map.mapId, GspCodec.encodeMapPretty(map))
    return map
  }

  /**
   * 读取并做版本把关。
   *
   * 版本不认识就直接失败 —— 规范明确要求「未知版本不静默兼容」:
   * 假装读得懂,二期拿这份数据算路会算出错的东西,比报错严重得多。
   */
  private fun readOrThrow(mapId: MapId): ReadResult {
    val raw = storage.read(mapId) ?: throw GspException.MapNotFound(mapId)
    val root = try {
      Json.parse(raw)
    } catch (e: IllegalArgumentException) {
      throw GspException.Format("地图 '$mapId' 的文件不是合法 JSON:${e.message}", e)
    }
    val versionText = root.strField("schemaVersion")
    val migrated = when (val check = GspSchema.check(versionText, migrations)) {
      is SchemaCheck.Supported -> root
      is SchemaCheck.NeedsMigration -> GspMigrations.applyChain(root, check.chain)
      is SchemaCheck.Unsupported -> throw GspException.UnsupportedSchema(
        versionText.orEmpty(),
        check.reason,
      )
    }
    val decoded = GspCodec.decodeMapValueDetailed(migrated)
    if (decoded.map.mapId != mapId) {
      throw GspException.Format("文件内容里的地图 id '${decoded.map.mapId}' 与请求的 '$mapId' 不一致")
    }
    if (decoded.warnings.isNotEmpty()) {
      // 日志是旁路:没初始化时是空操作,绝不影响读写
      AppLog.warn(TAG, "地图 $mapId 解析告警:${decoded.warnings.joinToString(";")}")
    }
    return ReadResult(decoded.map, decoded.warnings, decoded.unreadable)
  }

  /** 读出来的地图 + 解析告警 + 「读不出来的内容」处数(覆盖写之前必须看它)。 */
  private data class ReadResult(val map: MapData, val warnings: List<String>, val unreadable: Int)

  /**
   * 统一的异常边界:已知的 [GspException] 原样透出,
   * 其它异常(比如文件系统的 [java.io.IOException])包成 [GspException.Storage]。
   * **绝不吞异常**,`Result.failure` 里一定有原因。
   *
   * 协程取消要照常上抛(本工程既有约定):`viewModelScope` 取消不是「磁盘坏了」,
   * 包成失败会让已经退出的页面弹出错误提示。
   */
  private suspend fun <T> runCatchingGsp(block: suspend () -> T): Result<T> =
    try {
      Result.success(block())
    } catch (e: CancellationException) {
      throw e
    } catch (e: GspException) {
      Result.failure(e)
    } catch (e: Exception) {
      Result.failure(GspException.Storage(e.message ?: e.javaClass.simpleName, e))
    }

  private companion object {
    const val TAG = "GspRepo"
  }
}

/**
 * 装配入口。本工程没有 DI 框架(见 `docs/gsp/GSP_LITE_PHASE1_ARCH.md` 的架构审查结论),
 * 一律用「对象 + 构造参数注入」,所以这里给两个显式工厂:
 * - [file]:真机用,落到 `files/gsp/maps/`;
 * - [inMemory]:单测、导入预览用。
 *
 * 注意 [file] 每次调用都会新建实例:实例内只按 mapId 串行,跨实例的并发写靠
 * [com.reimei.intersect.data.gsp.storage.FileMapStorage] 的「唯一临时文件 + 原子 rename」兜底
 * (最坏是后写覆盖先写,不会出现半截文件)。
 */
object MapRepositories {

  fun file(
    context: android.content.Context,
    clock: GspClock = GspClock.SYSTEM,
  ): MapRepository = DefaultMapRepository(
    storage = com.reimei.intersect.data.gsp.storage.GspStorage.of(context),
    clock = clock,
  )

  fun inMemory(
    initial: Map<String, String> = emptyMap(),
    clock: GspClock = GspClock.SYSTEM,
  ): MapRepository = DefaultMapRepository(InMemoryMapStorage(initial), clock)
}
