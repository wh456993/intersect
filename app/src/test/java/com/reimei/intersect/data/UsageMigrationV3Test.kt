package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PriceRuleSource
import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * v2 → v3 迁移脚本本身的单元测试(不连数据库)。
 *
 * 真机上的建表 / 回填 / 回滚由 `app/src/androidTest` 的 UsageMigrationDbTest 跑真实 SQLite 盯;
 * 这里管的是「只增不改、不删表、历史一律标未知、重算列迁移时不许顺手算」这些**静态约定**。
 */
class UsageMigrationV3Test {

  private val v3 = UsageSchema.MIGRATIONS.first { it.from == 2 && it.to == 3 }
  private val statements = v3.statements.map { it.sql.trim() }
  private val combined = statements.joinToString("\n").uppercase(Locale.US)

  @Test
  fun `结构版本是 3 且迁移链连续`() {
    assertEquals(3, UsageSchema.VERSION)
    assertNotNull(UsageSchema.plan(1, 3))
    assertNotNull(UsageSchema.plan(2, 3))
    assertEquals(2, UsageSchema.plan(1, 3)!!.size)
    // 无路径的情形:降级、版本 0
    assertEquals(null, UsageSchema.plan(3, 2))
    assertEquals(null, UsageSchema.plan(0, 3))
  }

  @Test
  fun `不允许删表重建`() {
    assertFalse(combined.contains("DROP TABLE"))
    assertFalse(combined.contains("DROP TABLE IF EXISTS"))
  }

  @Test
  fun `价格快照列齐 - 规则 id 版本 单价 时区 本地时刻 状态`() {
    UsageSchema.columnsOf(3).let { columns ->
      listOf(
        UsageSchema.Columns.PRICE_RULE_ID,
        UsageSchema.Columns.PRICE_RULE_VERSION,
        UsageSchema.Columns.PRICE_RULE_TYPE,
        UsageSchema.Columns.PRICE_RULE_SOURCE,
        UsageSchema.Columns.PRICE_PERIOD_ID,
        UsageSchema.Columns.PRICE_PERIOD_LABEL,
        UsageSchema.Columns.PRICE_UNIT_TOKENS,
        UsageSchema.Columns.PRICE_UNIT_CURRENCY,
        UsageSchema.Columns.PRICE_UNIT_INPUT,
        UsageSchema.Columns.PRICE_UNIT_CACHE_HIT,
        UsageSchema.Columns.PRICE_UNIT_CACHE_MISS,
        UsageSchema.Columns.PRICE_UNIT_OUTPUT,
        UsageSchema.Columns.PRICING_TIMEZONE,
        UsageSchema.Columns.PRICING_LOCAL_TIME,
        UsageSchema.Columns.PRICING_STATUS,
        UsageSchema.Columns.PRICE_AMOUNT_TEXT,
        UsageSchema.Columns.METERING_STATUS,
        UsageSchema.Columns.PRICE_PRESET_ID,
        UsageSchema.Columns.PRICE_PRESET_VERSION,
      ).forEach { column -> assertTrue("缺少列 $column", columns.contains(column)) }
    }
    // 单价一律存定点文本,不存 REAL
    listOf(
      UsageSchema.Columns.PRICE_UNIT_INPUT,
      UsageSchema.Columns.PRICE_UNIT_CACHE_HIT,
      UsageSchema.Columns.PRICE_UNIT_CACHE_MISS,
      UsageSchema.Columns.PRICE_UNIT_OUTPUT,
      UsageSchema.Columns.PRICE_AMOUNT_TEXT,
    ).forEach { column ->
      val line = statements.first { it.contains(column) }
      assertTrue("$column 应该是 TEXT:$line", line.contains("TEXT"))
    }
  }

  @Test
  fun `历史数据一律标未知 - 不伪造价格信息`() {
    val pricingStatus = statements.first { it.contains(UsageSchema.Columns.PRICING_STATUS) }
    assertTrue(pricingStatus.contains("'${PricingStatus.UNKNOWN}'"))
    val meteringStatus = statements.first { it.contains(UsageSchema.Columns.METERING_STATUS) }
    assertTrue(meteringStatus.contains("'${MeteringStatus.UNKNOWN}'"))
    val ruleSource = statements.first { it.contains(UsageSchema.Columns.PRICE_RULE_SOURCE) }
    assertTrue(ruleSource.contains("'${PriceRuleSource.UNKNOWN.id}'"))
    // 单价 / 规则 id / 时区 / 本地时刻默认空串 = 未记录
    listOf(
      UsageSchema.Columns.PRICE_RULE_ID,
      UsageSchema.Columns.PRICE_UNIT_INPUT,
      UsageSchema.Columns.PRICING_TIMEZONE,
      UsageSchema.Columns.PRICING_LOCAL_TIME,
    ).forEach { column ->
      assertTrue(
        "$column 默认应为空串",
        statements.first { it.contains(column) }.contains("DEFAULT ''")
      )
    }
  }

  @Test
  fun `重算列 - 迁移时不写任何重算结果`() {
    val recomputeWrites = statements.filter { sql ->
      sql.uppercase(Locale.US).startsWith("UPDATE") &&
        listOf(
          UsageSchema.Columns.RECOMPUTED_AMOUNT,
          UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
          UsageSchema.Columns.RECOMPUTED_AT,
          UsageSchema.Columns.RECOMPUTED_RULE_ID,
        ).any { sql.contains(it) }
    }
    assertTrue("迁移脚本不许顺手做历史重算:$recomputeWrites", recomputeWrites.isEmpty())
    UsageSchema.columnsOf(3).let { columns ->
      assertTrue(columns.contains(UsageSchema.Columns.RECOMPUTED_AMOUNT))
      assertTrue(columns.contains(UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT))
      assertTrue(columns.contains(UsageSchema.Columns.RECOMPUTED_CURRENCY))
      assertTrue(columns.contains(UsageSchema.Columns.RECOMPUTED_AT))
      assertTrue(columns.contains(UsageSchema.Columns.RECOMPUTED_RULE_ID))
    }
  }

  @Test
  fun `回填 - 只把已知的 CNY 金额换成定点文本,不新增任何事实`() {
    val update = statements.first { it.uppercase(Locale.US).startsWith("UPDATE") && it.contains(UsageSchema.Columns.PRICE_AMOUNT_TEXT) }
    assertTrue(update.contains("estimated_amount"))
    assertTrue(update.contains("estimated_currency = 'CNY'"))
    assertTrue(update.contains("price_amount_text = ''"))
  }

  @Test
  fun `未计量事件表 - 独立建表,不污染流水口径`() {
    assertTrue(combined.contains("CREATE TABLE IF NOT EXISTS ${UsageSchema.TABLE_UNMETERED.uppercase(Locale.US)}"))
    UsageSchema.UNMETERED_COLUMNS.forEach { column ->
      assertTrue("未计量表缺少列 $column", combined.contains(column.uppercase(Locale.US)))
    }
    // 独立建索引:按时间与状态查「为什么这段时间不完整」
    assertTrue(combined.contains("INDEX_UNMETERED_TIMESTAMP"))
    assertTrue(combined.contains("INDEX_UNMETERED_STATUS"))
  }

  @Test
  fun `索引 - 多维聚合与状态筛选都有索引`() {
    listOf(
      "index_call_logs_model_role",
      "index_call_logs_pricing_status",
      "index_call_logs_metering_status",
      "index_call_logs_estimated_currency",
      "index_call_logs_provider_model",
    ).forEach { index ->
      assertTrue("缺少索引 $index", combined.contains(index.uppercase(Locale.US)))
    }
  }

  @Test
  fun `新库与升级库结构一致 - 脚本里新增的列必须都在 v3 的列集合里`() {
    // UsageDb.onCreate 先建 v1 再跑迁移,所以「新装」与「升级」的终点必须同构:
    // 脚本里 ALTER 出来的列,一个都不能漏在 columnsOf(3) 之外
    val added = statements.filter { it.uppercase(Locale.US).startsWith("ALTER TABLE") }
      .map { it.substringAfter("ADD COLUMN ").substringBefore(' ') }
    assertEquals(24, added.size)
    val expected = UsageSchema.columnsOf(3)
    added.forEach { column -> assertTrue("columnsOf(3) 缺少 $column", expected.contains(column)) }
    // 反向:阶段 3 的新列也确实都由 v3 脚本加进来(v1/v2 的列不该出现在这里)
    val v3Only = expected - UsageSchema.columnsOf(2)
    assertEquals(added.toSet(), v3Only)
  }
}
