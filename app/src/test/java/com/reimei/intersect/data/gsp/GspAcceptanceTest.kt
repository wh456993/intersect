package com.reimei.intersect.data.gsp

import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.Confidence
import com.reimei.intersect.data.gsp.model.DataSource
import com.reimei.intersect.data.gsp.model.DataSourceTypes
import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.Direction
import com.reimei.intersect.data.gsp.model.DistanceAccuracy
import com.reimei.intersect.data.gsp.model.DistanceRange
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.LocationType
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.model.TravelModes
import com.reimei.intersect.data.gsp.repository.DefaultMapRepository
import com.reimei.intersect.data.gsp.repository.MapRepository
import com.reimei.intersect.data.gsp.schema.GspSchema
import com.reimei.intersect.data.gsp.serialization.GspCodec
import com.reimei.intersect.data.gsp.storage.FileMapStorage
import com.reimei.intersect.data.gsp.storage.InMemoryMapStorage
import com.reimei.intersect.data.gsp.storage.MapStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * GSP-Lite 一期验收测试:任务书里的 T01~T20 **逐条对应一个测试方法**。
 *
 * 每个方法名都带用例号,交付报告里的「测试结果」表直接按编号引用,
 * 不存在「报告说覆盖了、代码里找不到」的含糊。
 *
 * 仓储读写走**真实文件系统**(JUnit 的临时目录),不是内存假实现:
 * T17「重启后数据可读取」只有真落盘才能验。
 */
class GspAcceptanceTest {

  private lateinit var root: File

  @Before
  fun setUp() {
    root = Files.createTempDirectory("gsp-acceptance").toFile()
  }

  @After
  fun tearDown() {
    root.deleteRecursively()
  }

  private fun fileRepo(clock: GspClock = GspFixtures.clock): MapRepository =
    DefaultMapRepository(FileMapStorage(root), clock)

  private fun memoryRepo(): MapRepository = DefaultMapRepository(InMemoryMapStorage(), GspFixtures.clock)

  private fun reason(result: Result<*>): Throwable =
    result.exceptionOrNull() ?: fail("期望失败,实际成功").let { AssertionError() }

  private fun errorCodes(result: Result<*>): List<String> {
    val error = reason(result)
    assertTrue("期望 GspException.Invalid,实际 ${error.javaClass.simpleName}", error is GspException.Invalid)
    return (error as GspException.Invalid).validation.errors.map { it.code }
  }

  // —— T01 ——

  @Test
  fun t01_create_map_object() {
    val map = MapData.create(
      mapId = MapId("game_world_001"),
      name = "测试游戏地图",
      now = GspFixtures.NOW,
      description = "GSP-Lite 测试地图",
    )
    assertEquals(MapId("game_world_001"), map.mapId)
    assertEquals("测试游戏地图", map.name)
    assertEquals(GspSchema.CURRENT, map.schemaVersion)
    assertEquals(GspFixtures.NOW, map.createdAt)
    assertEquals(GspFixtures.NOW, map.updatedAt)
    assertTrue(map.locations.isEmpty())
    assertTrue(map.relations.isEmpty())
    assertTrue(map.travelConstraints.isEmpty())
    assertTrue(map.metadata.isEmpty())
  }

  // —— T02 ——

  @Test
  fun t02_create_location_object() {
    val location = Location(
      id = LocationId("forest"),
      name = "森林",
      aliases = listOf("北部森林"),
      type = LocationType.TERRAIN,
      subtype = "forest",
      description = "大型森林区域",
    )
    assertEquals(LocationId("forest"), location.id)
    assertEquals(listOf("北部森林"), location.aliases)
    assertEquals(LocationType.TERRAIN, location.type)
    // 不强制地点带坐标/边界:没坐标就是 null,不会被补成 (0,0)
    assertNull(location.position)
    assertNull(location.boundary)
    assertNull(location.parentId)
    assertEquals(Confidence.UNKNOWN, location.confidence)
  }

  // —— T03 ——

  @Test
  fun t03_create_spatial_relation() {
    val relation = GspFixtures.relation()
    assertEquals(RelationId("relation_001"), relation.relationId)
    assertEquals(LocationId("military_base"), relation.fromLocationId)
    assertEquals(LocationId("forest"), relation.toLocationId)
    assertEquals(Direction.NORTH, relation.direction)
    assertEquals(5.0, relation.spatialDistance?.min ?: -1.0, 0.0001)
    assertEquals(8.0, relation.spatialDistance?.max ?: -1.0, 0.0001)
    assertEquals(DistanceAccuracy.RANGE, relation.spatialDistance?.accuracy)
  }

  // —— T04 ——

  @Test
  fun t04_create_travel_constraint() {
    val constraint = TravelConstraint(
      constraintId = ConstraintId("constraint_001"),
      fromLocationId = LocationId("military_base"),
      toLocationId = LocationId("forest"),
    )
    // 没有通行信息时默认 unknown —— 不是 available、更不是 unavailable
    assertEquals(Availability.UNKNOWN, constraint.availability)
    assertEquals(TravelModes.OTHER, constraint.mode)
    assertNull(constraint.reason)
  }

  // —— T05 ——

  @Test
  fun t05_json_serialization() {
    val json = GspCodec.encodeMap(GspFixtures.sampleMap())
    listOf(
      "\"schemaVersion\":\"1.0.0\"",
      "\"mapId\":\"game_world_001\"",
      "\"locations\"",
      "\"relations\"",
      "\"travelConstraints\"",
      "\"spatialDistance\"",
      "\"accuracy\":\"range\"",
      "\"availability\":\"available\"",
    ).forEach { fragment ->
      assertTrue("序列化结果里缺少 $fragment:$json", json.contains(fragment))
    }
    // 整数距离写成 5 而不是 5.0(与规范样例一致)
    assertTrue(json.contains("\"min\":5"))
  }

  // —— T06 ——

  @Test
  fun t06_json_deserialization() {
    val map = GspCodec.decodeMap(GspFixtures.SAMPLE_JSON)
    assertEquals(GspFixtures.sampleMap(), map)
  }

  // —— T07 ——

  @Test
  fun t07_json_round_trip() {
    val map = GspFixtures.sampleMap()
    assertTrue("往返后模型必须完全相等", GspCodec.verifyRoundTrip(map))
    assertEquals(map, GspCodec.decodeMap(GspCodec.encodeMap(map)))
    // 落盘用的缩进格式解析回来必须一模一样
    assertEquals(map, GspCodec.decodeMap(GspCodec.encodeMapPretty(map)))
    // 二次往返仍然稳定(不会每轮多/少字段)
    assertEquals(GspCodec.encodeMap(map), GspCodec.encodeMap(GspCodec.roundTrip(map)))
  }

  // —— T08 ——

  @Test
  fun t08_duplicate_location_id_rejected() = runBlocking {
    val duplicated = GspFixtures.minimalMap().copy(
      locations = listOf(GspFixtures.forest(), GspFixtures.forest()),
    )
    val result = memoryRepo().createMap(duplicated)
    assertTrue("重复地点 id 必须被拒", result.isFailure)
    assertTrue("LOCATION_ID_DUPLICATE" in errorCodes(result))
  }

  // —— T09 ——

  @Test
  fun t09_invalid_location_reference_rejected() = runBlocking {
    val broken = GspFixtures.minimalMap().copy(
      relations = listOf(
        GspFixtures.relation().copy(toLocationId = LocationId("atlantis")),
      ),
    )
    val result = memoryRepo().createMap(broken)
    assertTrue(result.isFailure)
    assertTrue("RELATION_REF_UNKNOWN" in errorCodes(result))
  }

  // —— T10 ——

  @Test
  fun t10_negative_distance_rejected() = runBlocking {
    val broken = GspFixtures.minimalMap().copy(
      relations = listOf(
        GspFixtures.relation().copy(
          spatialDistance = DistanceRange(-3.0, 5.0, "km", DistanceAccuracy.RANGE),
        ),
      ),
    )
    val result = memoryRepo().createMap(broken)
    assertTrue(result.isFailure)
    assertTrue("DISTANCE_NEGATIVE" in errorCodes(result))
  }

  // —— T11 ——

  @Test
  fun t11_unknown_distance_saved() = runBlocking {
    val repo = fileRepo()
    val map = GspFixtures.minimalMap().copy(
      relations = listOf(
        // 完全不知道有多远
        GspFixtures.relation().copy(spatialDistance = null),
        // 有估计但精度未知
        GspFixtures.relation().copy(
          relationId = RelationId("relation_unknown_accuracy"),
          direction = Direction.UNKNOWN,
          spatialDistance = DistanceRange(0.0, 0.0, "km", DistanceAccuracy.UNKNOWN),
        ),
      ),
    )
    assertTrue(repo.createMap(map).isSuccess)
    val reloaded = repo.getMap(map.mapId).getOrThrow()
    assertNull("未知距离必须原样保留成 null,不能补 0", reloaded.relations[0].spatialDistance)
    assertEquals(DistanceAccuracy.UNKNOWN, reloaded.relations[1].spatialDistance?.accuracy)
    assertEquals(Direction.UNKNOWN, reloaded.relations[1].direction)
  }

  // —— T12 ——

  @Test
  fun t12_unknown_availability_saved() = runBlocking {
    val repo = fileRepo()
    val map = GspFixtures.minimalMap().copy(
      travelConstraints = listOf(
        GspFixtures.constraint().copy(availability = Availability.UNKNOWN),
        // 未知交通方式也照存(可扩展字符串)
        GspFixtures.constraint().copy(
          constraintId = ConstraintId("constraint_teleport"),
          mode = "teleport",
          availability = Availability.UNKNOWN,
        ),
      ),
    )
    val saved = repo.createMap(map).getOrThrow()
    val reloaded = repo.getMap(saved.mapId).getOrThrow()
    assertEquals(Availability.UNKNOWN, reloaded.travelConstraints[0].availability)
    assertEquals("teleport", reloaded.travelConstraints[1].mode)
    assertEquals(Availability.UNKNOWN, reloaded.travelConstraints[1].availability)
  }

  // —— T13 ——

  @Test
  fun t13_map_write() = runBlocking {
    val repo = fileRepo()
    val result = repo.createMap(GspFixtures.sampleMap())
    assertTrue(result.isSuccess)
    assertEquals(GspFixtures.sampleMap(), result.getOrThrow())
    assertTrue("必须真的落盘", File(root, FileMapStorage.fileNameOf(GspFixtures.MAP_ID)).isFile)
  }

  // —— T14 ——

  @Test
  fun t14_map_read() = runBlocking {
    val repo = fileRepo()
    repo.createMap(GspFixtures.sampleMap()).getOrThrow()
    val read = repo.getMap(GspFixtures.MAP_ID).getOrThrow()
    assertEquals(GspFixtures.sampleMap(), read)
    assertEquals(listOf(GspFixtures.MAP_ID), repo.getAllMaps().getOrThrow().map { it.mapId })
    assertEquals("森林", repo.getLocation(GspFixtures.MAP_ID, LocationId("forest")).getOrThrow().name)
  }

  // —— T15 ——

  @Test
  fun t15_map_update() = runBlocking {
    val repo = fileRepo(GspFixtures.fixedClockLater)
    repo.createMap(GspFixtures.sampleMap())
    val renamed = GspFixtures.sampleMap().copy(name = "改名后的地图")
    val updated = repo.updateMap(renamed).getOrThrow()
    assertEquals("改名后的地图", updated.name)
    assertEquals("update 必须重写 updatedAt", GspFixtures.LATER, updated.updatedAt)
    assertEquals("createdAt 不许被改", GspFixtures.NOW, updated.createdAt)
    assertEquals("改名后的地图", repo.getMap(GspFixtures.MAP_ID).getOrThrow().name)
  }

  // —— T16 ——

  @Test
  fun t16_map_delete() = runBlocking {
    val repo = fileRepo()
    repo.createMap(GspFixtures.sampleMap())
    assertTrue(repo.deleteMap(GspFixtures.MAP_ID).isSuccess)
    assertTrue(repo.getMap(GspFixtures.MAP_ID).isFailure)
    assertTrue("删掉后文件也不该在", !File(root, FileMapStorage.fileNameOf(GspFixtures.MAP_ID)).exists())
    assertTrue("重复删除要报不存在", repo.deleteMap(GspFixtures.MAP_ID).exceptionOrNull() is GspException.MapNotFound)
  }

  // —— T17 ——

  @Test
  fun t17_data_survives_restart() = runBlocking {
    fileRepo().createMap(GspFixtures.sampleMap()).getOrThrow()
    // 换一套完全新的 storage + repository 实例 = 模拟进程重启
    val afterRestart = DefaultMapRepository(FileMapStorage(root), GspFixtures.clock)
    assertEquals(GspFixtures.sampleMap(), afterRestart.getMap(GspFixtures.MAP_ID).getOrThrow())
  }

  // —— T18 ——

  @Test
  fun t18_unknown_schema_version_detected() = runBlocking {
    val raw = GspFixtures.SAMPLE_JSON.replace("\"schemaVersion\": \"1.0.0\"", "\"schemaVersion\": \"2.0.0\"")
    val storage = InMemoryMapStorage(mapOf(GspFixtures.MAP_ID.value to raw))
    val error = DefaultMapRepository(storage, GspFixtures.clock)
      .getMap(GspFixtures.MAP_ID)
      .exceptionOrNull()
    assertTrue("未知版本不能被静默兼容,实际 ${error?.javaClass?.simpleName}", error is GspException.UnsupportedSchema)
    assertEquals("2.0.0", (error as GspException.UnsupportedSchema).version)
  }

  // —— T19 ——

  @Test
  fun t19_failed_transaction_leaves_no_partial_write() = runBlocking {
    val storage = FlakyStorage(FileMapStorage(root))
    val repo = DefaultMapRepository(storage, GspFixtures.fixedClockLater)
    repo.createMap(GspFixtures.sampleMap()).getOrThrow()
    val before = File(root, FileMapStorage.fileNameOf(GspFixtures.MAP_ID)).readText()

    // 1) 校验失败:不许动盘
    val invalid = GspFixtures.sampleMap().copy(
      relations = listOf(GspFixtures.relation().copy(
        spatialDistance = DistanceRange(9.0, 1.0, "km", DistanceAccuracy.RANGE),
      )),
    )
    assertTrue(repo.updateMap(invalid).isFailure)
    assertEquals("校验失败后磁盘必须逐字节不变", before, File(root, FileMapStorage.fileNameOf(GspFixtures.MAP_ID)).readText())

    // 2) 写盘抛异常:磁盘上必须还是旧内容,不能是半截
    storage.failNextWrite = true
    assertTrue(repo.updateMap(GspFixtures.sampleMap().copy(name = "写盘会失败")).isFailure)
    assertEquals("写盘失败后磁盘必须逐字节不变", before, File(root, FileMapStorage.fileNameOf(GspFixtures.MAP_ID)).readText())
    assertEquals("内存里的地图仍是旧名字", "测试游戏地图", repo.getMap(GspFixtures.MAP_ID).getOrThrow().name)
  }

  // —— T20 ——

  @Test
  fun t20_multi_map_isolation() = runBlocking {
    val repo = fileRepo()
    val first = GspFixtures.minimalMap("world_a")
    val second = GspFixtures.minimalMap("world_b")
    repo.createMap(first).getOrThrow()
    repo.createMap(second).getOrThrow()

    repo.addLocation(first.mapId, Location(LocationId("cave"), "洞窟")).getOrThrow()

    val a = repo.getMap(first.mapId).getOrThrow()
    val b = repo.getMap(second.mapId).getOrThrow()
    assertEquals(3, a.locations.size)
    assertEquals("另一张地图不能被牵连", 2, b.locations.size)
    assertEquals(listOf("world_a", "world_b"), repo.getAllMaps().getOrThrow().map { it.mapId.value })
  }

  /** 可以指定「下一次写入抛异常」的存储包装,用来验 T19 的原子性。 */
  private class FlakyStorage(private val delegate: MapStorage) : MapStorage by delegate {
    var failNextWrite = false

    override fun write(mapId: MapId, json: String) {
      if (failNextWrite) {
        failNextWrite = false
        throw java.io.IOException("磁盘满了(测试注入)")
      }
      delegate.write(mapId, json)
    }
  }
}
