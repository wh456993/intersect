package com.reimei.intersect.data.gsp.schema

import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.strField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本管理:识别、比较、迁移链。
 *
 * 一期只有 1.0.0,迁移链是空的 —— 所以这里用**假迁移**验证「链能不能算出来、能不能应用」,
 * 保证二期真加版本时这套逻辑是活的,不是一段从没跑过的死代码。
 */
class GspSchemaTest {

  private fun migration(from: String, to: String, patch: String = "migrated"): MapMigration =
    object : MapMigration {
      override val from: String = from
      override val to: String = to

      override fun migrate(root: JsonValue): JsonValue {
        val fields = (root as JsonValue.Obj).fields.toMutableMap()
        fields["patched"] = jstr(patch)
        return jobj(*fields.map { (k, v) -> k to v }.toTypedArray())
      }
    }

  // —— 版本号解析与比较 ——

  @Test
  fun `版本号解析`() {
    assertEquals(SchemaVersion(1, 0, 0), SchemaVersion.parse("1.0.0"))
    assertEquals(SchemaVersion(1, 2, 0), SchemaVersion.parse("1.2"))
    assertEquals(SchemaVersion(2, 10, 3), SchemaVersion.parse(" 2.10.3 "))
    assertNull(SchemaVersion.parse("v1.0.0"))
    assertNull(SchemaVersion.parse("1.0.0.0"))
    assertNull(SchemaVersion.parse(""))
    assertNull(SchemaVersion.parse(null))
  }

  @Test
  fun `版本大小比较`() {
    assertTrue(SchemaVersion.parse("1.0.0")!! < SchemaVersion.parse("1.0.1")!!)
    assertTrue(SchemaVersion.parse("1.9.9")!! < SchemaVersion.parse("2.0.0")!!)
    assertEquals(0, SchemaVersion.parse("1.0")!!.compareTo(SchemaVersion.parse("1.0.0")!!))
  }

  // —— check ——

  @Test
  fun `当前版本直接支持`() {
    val check = GspSchema.check(GspSchema.CURRENT)
    assertTrue(check is SchemaCheck.Supported)
  }

  @Test
  fun `更高版本拒绝`() {
    val check = GspSchema.check("2.0.0")
    assertTrue(check is SchemaCheck.Unsupported)
    assertTrue((check as SchemaCheck.Unsupported).reason.contains("高于"))
  }

  @Test
  fun `同大版本更高次版本也拒绝`() {
    // 1.1.0 > 1.0.0:本端不认识新字段的语义,不能假装能读
    assertTrue(GspSchema.check("1.1.0") is SchemaCheck.Unsupported)
  }

  @Test
  fun `大版本不同且没有迁移链时拒绝`() {
    assertTrue(GspSchema.check("0.9.0") is SchemaCheck.Unsupported)
  }

  @Test
  fun `版本号写坏了拒绝且说明原因`() {
    val check = GspSchema.check("v1")
    assertTrue(check is SchemaCheck.Unsupported)
    assertTrue((check as SchemaCheck.Unsupported).reason.contains("不是合法的版本号"))
  }

  @Test
  fun `缺 schemaVersion 拒绝`() {
    val check = GspSchema.check(null)
    assertTrue(check is SchemaCheck.Unsupported)
    assertTrue((check as SchemaCheck.Unsupported).reason.contains("缺少 schemaVersion"))
  }

  @Test
  fun `有迁移链时判为需要迁移`() {
    val chain = listOf(migration("0.9.0", "1.0.0"))
    val check = GspSchema.check("0.9.0", chain)
    assertTrue(check is SchemaCheck.NeedsMigration)
    assertEquals(SchemaVersion(0, 9, 0), (check as SchemaCheck.NeedsMigration).from)
    assertEquals(1, check.chain.size)
  }

  @Test
  fun `迁移链缺口时返回 null`() {
    val migrations = listOf(migration("0.8.0", "0.9.0"))
    assertNull(GspMigrations.chain(SchemaVersion(0, 8, 0), SchemaVersion(1, 0, 0), migrations))
  }

  @Test
  fun `多跳迁移链按顺序串起来`() {
    val migrations = listOf(
      migration("0.8.0", "0.9.0", "p1"),
      migration("0.9.0", "1.0.0", "p2"),
    )
    val steps = GspMigrations.chain(SchemaVersion(0, 8, 0), SchemaVersion(1, 0, 0), migrations)
    assertEquals(listOf("0.8.0", "0.9.0"), steps!!.map { it.from })
  }

  @Test
  fun `倒退的迁移实现不会被采用`() {
    val loop = listOf(migration("0.9.0", "0.8.0"))
    assertNull(GspMigrations.chain(SchemaVersion(0, 9, 0), SchemaVersion(1, 0, 0), loop))
  }

  @Test
  fun `应用迁移链后版本号被改写且其它字段不丢`() {
    val root = jobj("schemaVersion" to jstr("0.9.0"), "mapId" to jstr("m1"), "extra" to jstr("keep"))
    val migrated = GspMigrations.applyChain(root, listOf(migration("0.9.0", "1.0.0")))
    assertEquals("1.0.0", migrated.strField("schemaVersion"))
    assertEquals("m1", migrated.strField("mapId"))
    assertEquals("keep", migrated.strField("extra"))
    assertTrue(migrated.encode().contains("\"patched\":\"migrated\""))
  }

  @Test
  fun `retag 只改版本字段`() {
    val root = jobj("mapId" to jstr("m1"), "schemaVersion" to jstr("0.1.0"))
    val retagged = GspMigrations.retag(root, "1.0.0")
    assertEquals("1.0.0", retagged.strField("schemaVersion"))
    assertEquals("m1", retagged.strField("mapId"))
  }

  @Test
  fun `一期注册表为空是刻意的`() {
    // 只有 1.0.0 一个版本,不需要迁移;二期升版本时这里会开始非空
    assertTrue(GspSchema.MIGRATIONS.isEmpty())
  }
}
