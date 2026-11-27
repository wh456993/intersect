package com.reimei.intersect.data.gsp

import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.repository.DefaultMapRepository
import com.reimei.intersect.data.gsp.repository.MapRepository
import com.reimei.intersect.data.gsp.schema.MapMigration
import com.reimei.intersect.data.gsp.storage.InMemoryMapStorage
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.strField
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 迁移分支的**端到端**验证。
 *
 * 一期的迁移注册表是空的,所以单靠正式代码永远走不到 `NeedsMigration` 这条路径 ——
 * 这里预置一份 0.9.0 的旧文件、注入一条 0.9.0 → 1.0.0 的迁移,把整条链路跑通:
 * 版本识别 → 迁移链应用 → 解码 → 校验 → 落盘成新版本。
 *
 * 0.9.0 与 1.0.0 的真实差异用两处代替(`constraints` 字段后来改名为 `travelConstraints`、
 * 旧的 `legacyNote` 字段被废弃),这样断言能明确区分「迁移真的改了结构」与「只是改了个版本号」。
 */
class GspMigrationEndToEndTest {

  /** 0.9.0 的旧文档:字段名是 `constraints`,还带一个 1.0.0 里已经没有的 `legacyNote`。 */
  private val legacyJson: String = GspFixtures.SAMPLE_JSON
    .replace("\"schemaVersion\": \"1.0.0\"", "\"schemaVersion\": \"0.9.0\"")
    .replace("\"travelConstraints\"", "\"constraints\"")
    .replace("\"metadata\": {}", "\"metadata\": {},\n      \"legacyNote\": \"旧版备注\"")

  /** 0.9.0 → 1.0.0:字段改名 + 丢掉废弃字段(纯函数,不改入参)。 */
  private val legacyMigration: MapMigration = object : MapMigration {
    override val from: String = "0.9.0"
    override val to: String = "1.0.0"

    override fun migrate(root: JsonValue): JsonValue {
      val fields = LinkedHashMap((root as JsonValue.Obj).fields)
      fields.remove("legacyNote")?.let { /* 废弃字段:直接丢 */ }
      fields.remove("constraints")?.let { fields["travelConstraints"] = it }
      return jobj(*fields.map { (key, value) -> key to value }.toTypedArray())
    }
  }

  private fun storageWithLegacy(): InMemoryMapStorage =
    InMemoryMapStorage(mapOf(GspFixtures.MAP_ID.value to legacyJson))

  private fun repo(
    storage: InMemoryMapStorage,
    migrations: List<MapMigration>,
  ): MapRepository = DefaultMapRepository(storage, GspFixtures.fixedClockLater, migrations)

  @Test
  fun `预置文件确实还是 0-9-0`() {
    // 前置自检:如果夹具本身不是旧版本,后面的断言就都是空跑
    assertTrue(legacyJson.contains("\"schemaVersion\": \"0.9.0\""))
    assertTrue(legacyJson.contains("\"constraints\""))
    assertTrue(legacyJson.contains("\"legacyNote\""))
  }

  @Test
  fun `注入迁移后旧文件能读出来且结构已被改写`() = runBlocking {
    val storage = storageWithLegacy()
    val map = repo(storage, listOf(legacyMigration)).getMap(GspFixtures.MAP_ID).getOrThrow()

    // `constraints` 被迁移改名成 `travelConstraints` 后才是可解码的
    assertEquals(1, map.travelConstraints.size)
    assertEquals("walking", map.travelConstraints.single().mode)
    assertEquals(listOf("forest", "military_base"), map.locations.map { it.id.value }.sorted())
    assertEquals("迁移不改动内容字段", GspFixtures.NOW, map.createdAt)
  }

  @Test
  fun `只读不会把迁移结果写回磁盘`() = runBlocking {
    val storage = storageWithLegacy()
    repo(storage, listOf(legacyMigration)).getMap(GspFixtures.MAP_ID).getOrThrow()
    // 迁移是读路径上的即时转换:没发生写入,磁盘上仍是旧版本(否则一次读取就悄悄改盘)
    assertEquals(legacyJson, storage.read(GspFixtures.MAP_ID))
    assertTrue(storage.read(GspFixtures.MAP_ID)!!.contains("\"schemaVersion\": \"0.9.0\""))
  }

  @Test
  fun `一次写入后磁盘升级为 1-0-0 且脱离迁移表也能读`() = runBlocking {
    val storage = storageWithLegacy()
    val migrating = repo(storage, listOf(legacyMigration))
    // 触发一次读-改-写:write 走的永远是当前的编码器,所以落盘即新版本
    migrating.addLocation(GspFixtures.MAP_ID, Location(LocationId("cave"), "洞窟")).getOrThrow()

    val written = storage.read(GspFixtures.MAP_ID)
    assertNotNull(written)
    assertTrue(written!!.contains("\"schemaVersion\": \"${com.reimei.intersect.data.gsp.schema.GspSchema.CURRENT}\""))
    assertTrue("落盘内容不该再留着旧字段名", !written.contains("\"constraints\""))
    assertTrue("落盘内容不该再留着废弃字段", !written.contains("legacyNote"))

    // 换一个**不带迁移表**的仓储读同一份文件:已经是当前版本,不需要迁移
    val plain = repo(storage, emptyList())
    val reread = plain.getMap(GspFixtures.MAP_ID).getOrThrow()
    assertEquals(3, reread.locations.size)
    assertEquals(1, reread.travelConstraints.size)
    assertEquals(GspFixtures.LATER, reread.updatedAt)
  }

  @Test
  fun `不注入迁移时旧文件被拒绝`() = runBlocking {
    val storage = storageWithLegacy()
    val error = repo(storage, emptyList()).getMap(GspFixtures.MAP_ID).exceptionOrNull()
    assertTrue(error is GspException.UnsupportedSchema)
    assertEquals("0.9.0", (error as GspException.UnsupportedSchema).version)
    assertTrue("拒绝时不许动磁盘", storage.read(GspFixtures.MAP_ID) == legacyJson)
  }

  @Test
  fun `迁移链缺口时拒绝`() = runBlocking {
    val storage = storageWithLegacy()
    // 只注册了 0.8.0 → 0.9.0,而文件是 0.9.0:缺最后一跳,必须拒绝而不是硬读
    val broken: MapMigration = object : MapMigration {
      override val from: String = "0.8.0"
      override val to: String = "0.9.0"

      override fun migrate(root: JsonValue): JsonValue = root
    }
    val error = repo(storage, listOf(broken)).getMap(GspFixtures.MAP_ID).exceptionOrNull()
    assertTrue(error is GspException.UnsupportedSchema)
  }

  @Test
  fun `迁移实现是纯函数_重复跑结果一致`() {
    // 迁移链可能在同一次会话里被多次应用(每次读都会跑),所以必须可重复
    val once = legacyMigration.migrate(com.reimei.intersect.data.time.Json.parse(legacyJson))
    val twice = legacyMigration.migrate(com.reimei.intersect.data.time.Json.parse(legacyJson))
    assertEquals(once.encode(), twice.encode())
    assertTrue((once as JsonValue.Obj).fields.containsKey("travelConstraints"))
    assertEquals("1.0.0", com.reimei.intersect.data.gsp.schema.GspMigrations.retag(once, "1.0.0").strField("schemaVersion"))
  }
}
