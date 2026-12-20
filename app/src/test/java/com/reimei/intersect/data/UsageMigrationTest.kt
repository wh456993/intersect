package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 版本化迁移脚本本身的单元测试(不连数据库,只验「计划」)。
 *
 * 真正的建表 / 回填 / 回滚由真机测试 UsageMigrationDbTest 跑一遍真 SQLite 来盯,
 * 这里管的是那些**光看代码就能定死**的约定:
 * - 版本链连续、缺失路径一律返回 null(= 禁止升级);
 * - 脚本里不许再出现删表重建;
 * - 新增列覆盖齐、回填口径正确、索引建在新列上。
 */
class UsageMigrationTest {
  private val v1ToV2 = UsageMigrationTestData.v1ToV2
  private val statements = v1ToV2.statements.map { it.sql.trim() }
  private val combined = statements.joinToString("\n").uppercase(Locale.US)

  @Test
  fun `v1 到最新版本有一条完整路径`() {
    val plan = UsageSchema.plan(1, UsageSchema.VERSION)
    assertNotNull(plan)
    assertEquals(UsageSchema.VERSION - 1, plan!!.size)
    assertEquals(1, plan.first().from)
    assertEquals(UsageSchema.VERSION, plan.last().to)
  }

  @Test
  fun `版本链首尾相接且每个起点只出现一次`() {
    UsageSchema.MIGRATIONS.forEach { step ->
      assertEquals(step.from + 1, step.to)
    }
    assertEquals(
      UsageSchema.MIGRATIONS.size,
      UsageSchema.MIGRATIONS.map { it.from }.distinct().size
    )
  }

  @Test
  fun `新库不走升级路径`() {
    assertNull(UsageSchema.plan(0, UsageSchema.VERSION))
  }

  @Test
  fun `降级一律没有安全路径`() {
    assertNull(UsageSchema.plan(2, 1))
  }

  @Test
  fun `路径中间缺一步时不支持升级`() {
    // 当前只到 v2:要求升到 v3 必然无路可走
    assertNull(UsageSchema.plan(1, UsageSchema.VERSION + 1))
  }

  @Test
  fun `版本相同时不需要迁移`() {
    assertEquals(emptyList<UsageMigration>(), UsageSchema.plan(2, 2))
  }

  @Test
  fun `迁移脚本里不再有删表重建`() {
    assertFalse("迁移不能 DROP TABLE", combined.contains("DROP TABLE"))
    assertFalse("迁移不能 DELETE 历史流水", combined.contains("DELETE FROM"))
    assertFalse("迁移不能做列重命名", combined.contains("RENAME"))
  }

  @Test
  fun `新增字段逐个落到表上`() {
    val added = statements
      .filter { it.uppercase(Locale.US).startsWith("ALTER TABLE API_CALL_LOGS ADD COLUMN ") }
      .map { it.split(" ")[5] }
      .toSet()
    val expected = UsageSchema.columnsOf(2) - UsageSchema.columnsOf(1)
    assertEquals(expected, added)
  }

  @Test
  fun `v1 的列在 v2 里一个都不少`() {
    assertTrue(UsageSchema.columnsOf(2).containsAll(UsageSchema.columnsOf(1)))
    assertTrue(UsageSchema.columnsOf(1).contains(UsageSchema.Columns.COST))
    assertTrue(UsageSchema.columnsOf(1).contains(UsageSchema.Columns.CHAT_WINDOW_ID))
  }

  @Test
  fun `历史金额从 cost 回填,币种固定人民币`() {
    assertTrue(statements.contains("UPDATE api_call_logs SET estimated_amount = cost"))
    assertTrue(statements.contains("UPDATE api_call_logs SET estimated_currency = 'CNY'"))
  }

  @Test
  fun `历史模型角色标记为未知`() {
    assertTrue(statements.contains("UPDATE api_call_logs SET model_role = 'unknown'"))
  }

  @Test
  fun `历史角色从聊天窗口回填但跳过开发者控制台`() {
    val backfill = v1ToV2.statements.first { it.sql.startsWith("UPDATE api_call_logs SET character_id") }
    assertTrue(backfill.sql.contains("character_id = chat_window_id"))
    assertTrue(backfill.sql.contains("chat_window_id <> ''"))
    assertEquals(listOf<Any?>(UsageSchema.WINDOW_DEVELOPER_CONSOLE), backfill.args)
  }

  @Test
  fun `新字段都有必要的索引`() {
    listOf(
      UsageSchema.Columns.CHARACTER_ID,
      UsageSchema.Columns.CHARACTER_UID,
      UsageSchema.Columns.CONVERSATION_ID,
      UsageSchema.Columns.PROVIDER_ID,
    ).forEach { column ->
      val hit = statements.any {
        it.startsWith("CREATE INDEX") && it.contains("api_call_logs($column)") ||
          it.startsWith("CREATE INDEX") && it.contains("api_call_logs($column, ")
      }
      assertTrue("缺少 $column 的索引", hit)
    }
  }

  @Test
  fun `历史没有的字段留空,不编造`() {
    // 可空列:原始金额 / 汇率 / 延迟 / 流式标记 / 角色 UID
    listOf(
      UsageSchema.Columns.CHARACTER_UID,
      UsageSchema.Columns.ORIGINAL_AMOUNT,
      UsageSchema.Columns.FX_RATE,
      UsageSchema.Columns.LATENCY_MS,
      UsageSchema.Columns.IS_STREAM,
    ).forEach { column ->
      val statement = statements.first {
        it.uppercase(Locale.US).startsWith("ALTER TABLE API_CALL_LOGS ADD COLUMN ${column.uppercase(Locale.US)} ")
      }
      assertFalse("$column 不该带默认值", statement.uppercase(Locale.US).contains("DEFAULT"))
    }
    // 文本列:用空串表示未记录(不可为 NULL,查询更省事)
    listOf(
      UsageSchema.Columns.CONVERSATION_ID,
      UsageSchema.Columns.PROVIDER_ID,
      UsageSchema.Columns.ORIGINAL_CURRENCY,
    ).forEach { column ->
      val statement = statements.first {
        it.uppercase(Locale.US).startsWith("ALTER TABLE API_CALL_LOGS ADD COLUMN ${column.uppercase(Locale.US)} ")
      }
      assertTrue("$column 应以空串为默认", statement.contains("DEFAULT ''"))
    }
  }
}

/** 测试用的常量抽取:避免测试里到处写 `UsageSchema.MIGRATIONS.first()`。 */
private object UsageMigrationTestData {
  val v1ToV2: UsageMigration = UsageSchema.MIGRATIONS.first { it.from == 1 && it.to == 2 }
}
