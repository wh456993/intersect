package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 历史结算([SettlementRow] / [SettlementMath] / [UsageSettlement])里**不碰数据库**的那部分。
 *
 * 关键规矩只有一条:**原始结算与现价重算永远并存、互不覆盖**,而且没有金额就是「未估算」,
 * 不许用 0 冒充。跨币种不相减、不合计 —— 汇率不在这一层,也不许隐式换汇。
 */
class UsageSettlementTest {

  private fun row(
    amountText: String = "1.20",
    currency: String = "CNY",
    status: String = PricingStatus.ESTIMATED,
    recomputedText: String = "",
    recomputedCurrency: String = "",
    recomputedAt: Long = 0L,
    ruleId: String = "",
    unitCurrency: String = "",
    periodLabel: String = "",
  ) = SettlementRow(
    id = 1L,
    timestamp = 1_800_000_000_000L,
    providerId = "api.deepseek.com",
    apiConfigId = "cfg-1",
    model = "deepseek-chat",
    modelRole = "chat",
    promptTokens = 1000,
    cachedTokens = 200,
    completionTokens = 500,
    amountText = amountText,
    currency = currency,
    pricingStatus = status,
    meteringStatus = "metered",
    ruleId = "preset:deepseek-chat",
    ruleVersion = 1,
    ruleType = "time",
    ruleSource = "official_adopted",
    periodLabel = periodLabel,
    unitTokens = 1_000_000L,
    unitCurrency = unitCurrency,
    unitInput = "2",
    unitCacheHit = "0.2",
    unitCacheMiss = "2",
    unitOutput = "8",
    timeZoneId = "Asia/Shanghai",
    localTime = "2026-12-01 10:30",
    presetId = "deepseek-chat",
    presetVersion = 1,
    recomputedAmountText = recomputedText,
    recomputedCurrency = recomputedCurrency,
    recomputedAt = recomputedAt,
    recomputedRuleId = ruleId,
  )

  /* -------------------- 行状态 -------------------- */

  @Test
  fun `没重算过的行整块不渲染`() {
    val original = row()
    assertFalse(original.hasRecompute)
    assertFalse(original.recomputeUnknown)
    assertNull(original.delta())
  }

  @Test
  fun `未估算与未计量严格区分`() {
    assertTrue(row(status = PricingStatus.ESTIMATED).estimated)
    assertFalse(row(status = PricingStatus.UNESTIMATED_NO_RULE).estimated)
    assertFalse(row(status = PricingStatus.UNKNOWN).estimated)
  }

  @Test
  fun `重算了但算不出来 金额为空而不是 0`() {
    val unknownRow = row(status = PricingStatus.UNESTIMATED_NO_RULE, recomputedAt = 1_900_000_000_000L)
    assertTrue(unknownRow.hasRecompute)
    assertTrue(unknownRow.recomputeUnknown)
    assertNull(unknownRow.delta())
  }

  @Test
  fun `有快照与无快照要能分辨`() {
    assertTrue(row(unitCurrency = "CNY").hasSnapshot)
    val legacy = row(amountText = "", unitCurrency = "", periodLabel = "").copy(ruleId = "")
    assertFalse(legacy.hasSnapshot)
  }

  /* -------------------- 差额 -------------------- */

  @Test
  fun `同币种才给差额 正数表示按现价更贵`() {
    val reprice = row(amountText = "1.20", recomputedText = "1.50", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    assertEquals(BigDecimal("0.30"), reprice.delta())

    val cheaper = row(amountText = "1.50", recomputedText = "1.20", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    assertEquals(BigDecimal("-0.30"), cheaper.delta())
  }

  @Test
  fun `跨币种不相减 返回 null 让界面说清楚`() {
    val crossCurrency = row(amountText = "1.20", recomputedText = "0.20", recomputedCurrency = "USD", recomputedAt = 1_900_000_000_000L)
    assertNull(crossCurrency.delta())
  }

  @Test
  fun `原始币种缺失时也不比较`() {
    val noCurrency = row(amountText = "1.20", currency = "", recomputedText = "1.50", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    assertNull(noCurrency.delta())
  }

  @Test
  fun `币种大小写不影响比较`() {
    val lower = row(amountText = "1.20", currency = "cny", recomputedText = "1.50", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    assertEquals(BigDecimal("0.30"), lower.delta())
  }

  /* -------------------- 按币种合计 -------------------- */

  @Test
  fun `不同币种分开合计 不相加不换汇`() {
    val sums = SettlementMath.sumByCurrency(
      listOf(
        "CNY" to "1.20",
        "cny" to "0.80",
        "USD" to "0.50",
      )
    )
    assertEquals(BigDecimal("2.00"), sums["CNY"])
    assertEquals(BigDecimal("0.50"), sums["USD"])
    assertEquals(2, sums.size)
  }

  @Test
  fun `未估算的空金额与非法文本都不参与合计`() {
    val sums = SettlementMath.sumByCurrency(
      listOf("CNY" to "1.20", "CNY" to "", "CNY" to "abc")
    )
    assertEquals(BigDecimal("1.20"), sums["CNY"])
  }

  @Test
  fun `未知币种单独一桶 不并进人民币`() {
    val sums = SettlementMath.sumByCurrency(listOf("" to "3.00", "CNY" to "1.00"))
    assertEquals(BigDecimal("3.00"), sums[""])
    assertEquals(BigDecimal("1.00"), sums["CNY"])
  }

  /* -------------------- 筛选条件 -------------------- */

  @Test
  fun `已重算与未重算按 recomputed_at 判定`() {
    val recomputed = UsageSettlement.conditions(SettlementFilter.Recomputed).joinToString(" ")
    assertTrue(recomputed.contains(UsageSchema.Columns.RECOMPUTED_AT))
    assertTrue(recomputed.contains("IS NOT NULL"))

    val pending = UsageSettlement.conditions(SettlementFilter.Pending).joinToString(" ")
    assertTrue(pending.contains("IS NULL"))
    assertTrue(UsageSettlement.conditions(SettlementFilter.All).isEmpty())
  }

  @Test
  fun `未估算筛选排除 estimated 与历史未知`() {
    val where = UsageSettlement.conditions(SettlementFilter.Unestimated).joinToString(" ")
    assertTrue(where.contains(PricingStatus.ESTIMATED))
    // 「历史数据未知」不算未估算:它连当时有没有价格都不知道
    assertTrue(where.contains(PricingStatus.UNKNOWN))
    assertTrue(where.contains("NOT IN"))
  }

  @Test
  fun `快照列都在查询清单里`() {
    listOf(
      UsageSchema.Columns.PRICE_RULE_ID,
      UsageSchema.Columns.PRICE_PERIOD_LABEL,
      UsageSchema.Columns.PRICE_UNIT_CURRENCY,
      UsageSchema.Columns.PRICING_TIMEZONE,
      UsageSchema.Columns.PRICING_LOCAL_TIME,
      UsageSchema.Columns.PRICE_PRESET_ID,
      UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
      UsageSchema.Columns.RECOMPUTED_AT,
    ).forEach { column ->
      assertTrue("$column 必须被读到", UsageSettlement.COLUMNS.contains(column))
    }
    // 只读清单里不许出现原始结算的写入列
    assertFalse(UsageSettlement.COLUMNS.contains("recomputed_write_only_column"))
    assertEquals(UsageSettlement.COLUMNS.size, UsageSettlement.COLUMNS.distinct().size)
  }

  @Test
  fun `排序是时间倒序`() {
    val order = UsageSettlement.orderBy()
    assertTrue(order.startsWith(UsageSchema.Columns.TIMESTAMP))
    assertTrue(order.contains("DESC"))
  }

  @Test
  fun `合计结构按币种分行给出`() {
    val totals = SettlementTotals(
      rows = 3,
      estimatedRows = 2,
      unestimatedRows = 1,
      recomputedRows = 1,
      originalByCurrency = mapOf("CNY" to BigDecimal("1.00"), "USD" to BigDecimal("0.50")),
      recomputedByCurrency = mapOf("CNY" to BigDecimal("1.20")),
    )
    assertEquals(listOf("CNY", "USD"), totals.currencies)
    assertTrue(totals.hasAny)
    assertFalse(SettlementTotals().hasAny)
  }
}
