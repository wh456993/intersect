package com.reimei.intersect.data.gsp

import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.repository.DefaultMapRepository
import com.reimei.intersect.data.gsp.repository.MapRepository
import com.reimei.intersect.data.gsp.storage.InMemoryMapStorage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 仓储层的**行为约定**(验收测试只覆盖 T 编号,这里补 CRUD 边界与并发)。
 *
 * 重点是三件事:
 * 1. 写失败时磁盘内容逐字节不变;
 * 2. 删地点会联动清掉关系/限制,不留孤儿引用;
 * 3. 同一地图的并发写不会丢更新(每条写都在 Mutex 里读改写)。
 */
class GspRepositoryTest {

  private val storage = InMemoryMapStorage()

  private fun repo(): MapRepository = DefaultMapRepository(storage, GspFixtures.fixedClockLater)

  private fun seed(): MapRepository {
    val repository = repo()
    runBlocking { repository.createMap(GspFixtures.sampleMap()).getOrThrow() }
    return repository
  }

  @Test
  fun `新建重复地图被拒`() = runBlocking {
    val repository = seed()
    val error = repository.createMap(GspFixtures.sampleMap()).exceptionOrNull()
    assertTrue(error is GspException.MapAlreadyExists)
  }

  @Test
  fun `读不存在的地图报 MapNotFound`() = runBlocking {
    val error = repo().getMap(MapId("nope")).exceptionOrNull()
    assertTrue(error is GspException.MapNotFound)
  }

  @Test
  fun `getAllMaps 按 mapId 排序`() = runBlocking {
    val repository = repo()
    repository.createMap(GspFixtures.minimalMap("c")).getOrThrow()
    repository.createMap(GspFixtures.minimalMap("a")).getOrThrow()
    repository.createMap(GspFixtures.minimalMap("b")).getOrThrow()
    assertEquals(
      listOf("a", "b", "c"),
      repository.getAllMaps().getOrThrow().map { it.mapId.value },
    )
  }

  @Test
  fun `加地点成功并立刻可读`() = runBlocking {
    val repository = seed()
    val cave = Location(LocationId("cave"), "洞窟")
    assertEquals(3, repository.addLocation(GspFixtures.MAP_ID, cave).getOrThrow().locations.size)
    assertEquals("洞窟", repository.getLocation(GspFixtures.MAP_ID, LocationId("cave")).getOrThrow().name)
  }

  @Test
  fun `加重复 id 的地点被拒且不写盘`() = runBlocking {
    val repository = seed()
    val before = storage.snapshot()
    val error = repository.addLocation(GspFixtures.MAP_ID, GspFixtures.forest()).exceptionOrNull()
    assertTrue(error is GspException.Invalid)
    assertEquals("失败后一个字节都不许变", before, storage.snapshot())
  }

  @Test
  fun `改不存在的地点报 LocationNotFound`() = runBlocking {
    val repository = seed()
    val error = repository
      .updateLocation(GspFixtures.MAP_ID, Location(LocationId("ghost"), "鬼城"))
      .exceptionOrNull()
    assertTrue(error is GspException.LocationNotFound)
  }

  @Test
  fun `更新地点属性`() = runBlocking {
    val repository = seed()
    val renamed = GspFixtures.forest().copy(name = "黑森林")
    val map = repository.updateLocation(GspFixtures.MAP_ID, renamed).getOrThrow()
    assertEquals("黑森林", map.location(LocationId("forest"))?.name)
  }

  @Test
  fun `删地点会联动清掉关系与限制并把子地点上级置空`() = runBlocking {
    val repository = seed()
    val child = Location(LocationId("clearing"), "林间空地", parentId = LocationId("forest"))
    repository.addLocation(GspFixtures.MAP_ID, child).getOrThrow()

    val map = repository.deleteLocation(GspFixtures.MAP_ID, LocationId("forest")).getOrThrow()
    assertNull("地点本身要删掉", map.location(LocationId("forest")))
    assertTrue("指向它的空间关系必须一起删", map.relations.isEmpty())
    assertTrue("指向它的通行限制必须一起删", map.travelConstraints.isEmpty())
    assertNull("子地点不跟着删,只把上级置空", map.location(LocationId("clearing"))?.parentId)
  }

  @Test
  fun `删除关系与限制`() = runBlocking {
    val repository = seed()
    assertEquals(0, repository.deleteRelation(GspFixtures.MAP_ID, RelationId("relation_001")).getOrThrow().relations.size)
    assertEquals(
      0,
      repository.deleteTravelConstraint(GspFixtures.MAP_ID, ConstraintId("constraint_001")).getOrThrow().travelConstraints.size,
    )
  }

  @Test
  fun `删除不存在的关系或限制报对应异常`() = runBlocking {
    val repository = seed()
    assertTrue(
      repository.deleteRelation(GspFixtures.MAP_ID, RelationId("ghost")).exceptionOrNull()
        is GspException.RelationNotFound,
    )
    assertTrue(
      repository.deleteTravelConstraint(GspFixtures.MAP_ID, ConstraintId("ghost")).exceptionOrNull()
        is GspException.ConstraintNotFound,
    )
  }

  @Test
  fun `加引用了不存在地点的关系被拒且不写盘`() = runBlocking {
    val repository = seed()
    val before = storage.snapshot()
    val broken = GspFixtures.relation().copy(
      relationId = RelationId("relation_bad"),
      toLocationId = LocationId("atlantis"),
    )
    assertTrue(repository.addRelation(GspFixtures.MAP_ID, broken).isFailure)
    assertEquals(before, storage.snapshot())
  }

  @Test
  fun `updateMap 不允许换 mapId`() = runBlocking {
    val repository = seed()
    val error = repository
      .updateMap(GspFixtures.sampleMap().copy(mapId = MapId("other_world")))
      .exceptionOrNull()
    assertTrue(error is GspException.MapNotFound)
  }

  @Test
  fun `同一地图的并发写不会丢更新`() = runBlocking {
    val repository = seed()
    val ids = (1..20).map { LocationId("spot_$it") }
    ids.map { id ->
      async { repository.addLocation(GspFixtures.MAP_ID, Location(id, "点$id")) }
    }.awaitAll().forEach { assertTrue(it.isSuccess) }

    val map = repository.getMap(GspFixtures.MAP_ID).getOrThrow()
    assertEquals("20 条并发写必须全部落进去", 22, map.locations.size)
  }

  @Test
  fun `文件里是坏 JSON 时报 Format 而不是崩`() = runBlocking {
    storage.write(GspFixtures.MAP_ID, "{ broken")
    val error = repo().getMap(GspFixtures.MAP_ID).exceptionOrNull()
    assertTrue("实际 ${error?.javaClass?.simpleName}", error is GspException.Format)
  }

  @Test
  fun `文件内容的地图 id 与请求不一致时报 Format`() = runBlocking {
    storage.write(GspFixtures.MAP_ID, GspFixtures.SAMPLE_JSON.replace("game_world_001", "someone_else"))
    val error = repo().getMap(GspFixtures.MAP_ID).exceptionOrNull()
    assertTrue(error is GspException.Format)
  }

  @Test
  fun `写操作会重写 updatedAt`() = runBlocking {
    val repository = seed()
    val map = repository.addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟")).getOrThrow()
    assertEquals(GspFixtures.LATER, map.updatedAt)
    assertEquals("createdAt 必须保留", GspFixtures.NOW, map.createdAt)
  }

  @Test
  fun `unknown 通行状态在读回后仍然是 unknown`() = runBlocking {
    val repository = seed()
    repository.addTravelConstraint(
      GspFixtures.MAP_ID,
      GspFixtures.constraint().copy(
        constraintId = ConstraintId("constraint_unknown"),
        availability = Availability.UNKNOWN,
      ),
    ).getOrThrow()
    val reloaded = repository.getTravelConstraints(GspFixtures.MAP_ID).getOrThrow()
    assertEquals(Availability.UNKNOWN, reloaded.first { it.constraintId == ConstraintId("constraint_unknown") }.availability)
  }

  @Test
  fun `空地图也能正常读写`() = runBlocking {
    val repository = repo()
    val empty = MapData.create(MapId("empty_world"), "空", GspFixtures.NOW)
    repository.createMap(empty).getOrThrow()
    assertEquals(empty, repository.getMap(MapId("empty_world")).getOrThrow())
    assertTrue(repository.getRelations(MapId("empty_world")).getOrThrow().isEmpty())
  }

  // —— 读取告警与「不许静默删数据」——

  @Test
  fun `读不出来实体的文档拒绝被覆盖写`() = runBlocking {
    // 一条地点缺 id → 解析时被整条跳过。此时若允许「读-改-写」,那条实体就被永久删掉了。
    val brokenJson = GspFixtures.SAMPLE_JSON.replace("\"id\": \"military_base\",", "")
    storage.write(GspFixtures.MAP_ID, brokenJson)
    val before = storage.snapshot()

    val add = repo().addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟"))
    val error = add.exceptionOrNull()
    assertTrue("必须拒绝而不是静默丢弃,实际 ${error?.javaClass?.simpleName}", error is GspException.Format)
    assertTrue(error!!.message!!.contains("无法解析"))
    assertEquals("拒绝之后磁盘一个字节都不许变", before, storage.snapshot())
  }

  @Test
  fun `未知字段不会阻止正常读写`() = runBlocking {
    val json = GspFixtures.SAMPLE_JSON.replace("\"metadata\": {}", "\"metadata\": {}, \"future\": 1")
    storage.write(GspFixtures.MAP_ID, json)
    val repository = repo()
    assertEquals("森林", repository.getLocation(GspFixtures.MAP_ID, LocationId("forest")).getOrThrow().name)
    assertTrue(repository.addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟")).isSuccess)
  }

  @Test
  fun `整表结构错位同样拒绝覆盖写`() = runBlocking {
    val json = """
      {
        "schemaVersion": "1.0.0",
        "mapId": "game_world_001",
        "name": "测试游戏地图",
        "createdAt": "2026-11-22T00:00:00Z",
        "updatedAt": "2026-11-22T00:00:00Z",
        "locations": { "oops": 1 }
      }
    """.trimIndent()
    storage.write(GspFixtures.MAP_ID, json)
    val before = storage.snapshot()
    val error = repo().addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟"))
      .exceptionOrNull()
    assertTrue("整张地点表读不出来时不许写回,实际 ${error?.javaClass?.simpleName}", error is GspException.Format)
    assertEquals(before, storage.snapshot())
  }

  @Test
  fun `距离缺单位的文档能读但写入被校验拦下`() = runBlocking {
    storage.write(
      GspFixtures.MAP_ID,
      GspFixtures.SAMPLE_JSON.replace("\"unit\": \"km\"", "\"unit\": \"\""),
    )
    val repository = repo()
    val map = repository.getMap(GspFixtures.MAP_ID).getOrThrow()
    assertEquals("数值必须还在,不能被悄悄删掉", 5.0, map.relations.first().spatialDistance?.min ?: -1.0, 0.0001)
    val error = repository.addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟"))
      .exceptionOrNull()
    assertTrue("单位不合法必须拦住写入", error is GspException.Invalid)
    assertTrue(
      (error as GspException.Invalid).validation.errors.any { it.code == "DISTANCE_UNIT_UNKNOWN" },
    )
  }

  @Test
  fun `getMapDetailed 报告告警与损失`() = runBlocking {
    storage.write(
      GspFixtures.MAP_ID,
      GspFixtures.SAMPLE_JSON.replace("\"id\": \"military_base\",", ""),
    )
    val detailed = repo().getMapDetailed(GspFixtures.MAP_ID).getOrThrow()
    assertEquals(1, detailed.unreadable)
    assertTrue(detailed.hasLoss)
    assertTrue(detailed.warnings.any { it.contains("缺少 id") })

    storage.write(GspFixtures.MAP_ID, GspFixtures.SAMPLE_JSON)
    val clean = repo().getMapDetailed(GspFixtures.MAP_ID).getOrThrow()
    assertTrue(!clean.hasLoss)
    assertTrue(clean.warnings.isEmpty())
  }

  @Test
  fun `getAllMaps 遇到坏文件会点名失败而不是悄悄少一张`() = runBlocking {
    val repository = repo()
    repository.createMap(GspFixtures.minimalMap("good")).getOrThrow()
    storage.write(MapId("broken"), "{ 半截文档")
    val error = repository.getAllMaps().exceptionOrNull()
    assertTrue(error is GspException.Format)
    assertTrue("错误信息要点名是哪一张", error!!.message!!.contains("broken"))
  }

  // —— 版本迁移端到端(二期升级版本时唯一会走的路)——

  @Test
  fun `旧版本文档经迁移链读出并写回新版本`() = runBlocking {
    val migration = object : com.reimei.intersect.data.gsp.schema.MapMigration {
      override val from: String = "0.9.0"
      override val to: String = "1.0.0"

      override fun migrate(root: com.reimei.intersect.data.time.JsonValue) = root
    }
    storage.write(
      GspFixtures.MAP_ID,
      GspFixtures.SAMPLE_JSON.replace("\"schemaVersion\": \"1.0.0\"", "\"schemaVersion\": \"0.9.0\""),
    )
    val repository = DefaultMapRepository(
      storage,
      GspFixtures.fixedClockLater,
      listOf(migration),
    )
    val loaded = repository.getMap(GspFixtures.MAP_ID).getOrThrow()
    assertEquals("读出来就是迁移后的版本", "1.0.0", loaded.schemaVersion)

    repository.addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟")).getOrThrow()
    val onDisk = storage.read(GspFixtures.MAP_ID)!!
    assertTrue("写回磁盘的必须是新版本号", onDisk.contains("\"schemaVersion\": \"1.0.0\""))
    assertTrue(onDisk.contains("\"cave\""))
  }

  @Test
  fun `没有迁移链时旧版本文档被拒绝`() = runBlocking {
    storage.write(
      GspFixtures.MAP_ID,
      GspFixtures.SAMPLE_JSON.replace("\"schemaVersion\": \"1.0.0\"", "\"schemaVersion\": \"0.9.0\""),
    )
    val error = repo().getMap(GspFixtures.MAP_ID).exceptionOrNull()
    assertTrue(error is GspException.UnsupportedSchema)
  }
}
