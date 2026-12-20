package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.PriceRate
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleType
import com.reimei.intersect.data.pricing.PricePeriod
import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 历史重算的**写入边界**(阶段 4-B 的「历史数据保护」)。
 *
 * 这一层是本轮唯一会 UPDATE 历史流水的地方,所以规矩必须由测试钉死:
 *
 * 1. 只允许写 [RECOMPUTED_COLUMNS] 那五列;`cost` / `estimated_*` / `original_*` / `price_*`
 *    一个都不许出现 —— 原始结算必须一直留得住,两套数字才能并排看;
 * 2. 算不出来时金额列写 **null**、文本与币种写空串,**绝不写 0**(0 元是一个会骗人的结论);
 * 3. 写入值不经过 Double 文本化:金额文本是定点十进制,REAL 列只是兼容用。
 */
class UsageRecomputeWriteTest {

  /** 原始结算与价格快照的列:重算**永远**不许碰这些。 */
  private val forbidden = listOf(
    "cost",
    UsageSchema.Columns.ESTIMATED_AMOUNT,
    UsageSchema.Columns.ORIGINAL_AMOUNT,
    UsageSchema.Columns.ORIGINAL_CURRENCY,
    UsageSchema.Columns.PRICE_AMOUNT_TEXT,
    UsageSchema.Columns.PRICE_RULE_ID,
    UsageSchema.Columns.PRICE_UNIT_INPUT,
    UsageSchema.Columns.PRICE_UNIT_OUTPUT,
  )

  private fun result(
    rowId: Long = 1L,
    estimated: Boolean = true,
    amountText: String = "0.0123",
    amount: Double? = 0.0123,
    currency: String = "CNY",
    ruleId: String = "preset:deepseek-chat",
    status: String = PricingStatus.ESTIMATED,
  ) = RecomputeResult(
    rowId = rowId,
    estimated = estimated,
    amountText = amountText,
    amount = amount,
    currency = currency,
    ruleId = ruleId,
    status = status,
  )

  @Test
  fun `写入列恰好是那五列`() {
    assertEquals(
      listOf(
        UsageSchema.Columns.RECOMPUTED_AMOUNT,
        UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
        UsageSchema.Columns.RECOMPUTED_CURRENCY,
        UsageSchema.Columns.RECOMPUTED_AT,
        UsageSchema.Columns.RECOMPUTED_RULE_ID,
      ),
      RECOMPUTED_COLUMNS
    )
    val write = UsageRecomputeEngine.writeOf(result(), at = 1_900_000_000_000L)
    assertEquals(RECOMPUTED_COLUMNS.toSet(), write.columns)
  }

  @Test
  fun `绝不写原始结算与价格快照列`() {
    val write = UsageRecomputeEngine.writeOf(result(), at = 1L)
    forbidden.forEach { column ->
      assertFalse("重算不许写 $column", write.columns.contains(column))
    }
    // 也不许顺手写事实列
    assertFalse(write.columns.contains(UsageSchema.Columns.COMPLETION_TOKENS))
    assertFalse(write.columns.contains(UsageSchema.Columns.PRICING_STATUS))
  }

  @Test
  fun `估算成功时写入定点文本与规则 id`() {
    val at = 1_900_000_000_000L
    val write = UsageRecomputeEngine.writeOf(result(amountText = "0.0123", ruleId = "preset:x"), at = at)
    assertEquals("0.0123", write.values[UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT])
    assertEquals("CNY", write.values[UsageSchema.Columns.RECOMPUTED_CURRENCY])
    assertEquals(at, write.values[UsageSchema.Columns.RECOMPUTED_AT])
    assertEquals("preset:x", write.values[UsageSchema.Columns.RECOMPUTED_RULE_ID])
    assertEquals(0.0123, write.values[UsageSchema.Columns.RECOMPUTED_AMOUNT])
  }

  @Test
  fun `未估算时金额为 null 文本与币种为空 而不是 0`() {
    val unknown = RecomputeResult.unknown(rowId = 7L, status = PricingStatus.UNESTIMATED_NO_RULE)
    assertFalse(unknown.estimated)
    assertEquals("", unknown.amountText)
    assertNull(unknown.amount)
    assertEquals("", unknown.currency)

    val write = UsageRecomputeEngine.writeOf(unknown, at = at())
    assertTrue(write.values.containsKey(UsageSchema.Columns.RECOMPUTED_AMOUNT))
    assertNull("未估算不许写 0", write.values[UsageSchema.Columns.RECOMPUTED_AMOUNT])
    assertEquals("", write.values[UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT])
    assertEquals("", write.values[UsageSchema.Columns.RECOMPUTED_CURRENCY])
    // 仍然写时间与状态来源:否则界面上「重算过但算不出来」和「没重算」分不开
    assertEquals(at(), write.values[UsageSchema.Columns.RECOMPUTED_AT])
  }

  @Test
  fun `计划重算走的是同一套计价入口 且不读原结算金额`() {
    val rate = PriceRate(
      input = BigDecimal("2"),
      cacheHit = BigDecimal("0.2"),
      cacheMiss = BigDecimal("2"),
      output = BigDecimal("8"),
      currency = "CNY",
      unitTokens = 1_000_000L,
    )
    val config = PriceRuleConfig(rules = listOf(flatRule(rate)))
    val rows = listOf(recomputeRow(promptTokens = 1_000_000, completionTokens = 1_000_000))
    val plan = UsageRecomputeEngine.plan(rows, config, fallbackOf = { null })
    assertEquals(1, plan.size)
    assertTrue("有规则就该算得出来", plan[0].estimated)
    // 1M 输入 + 1M 输出 = 2 + 8 = 10 元(缓存未命中按输入价,没有缓存 token)
    assertEquals("10", plan[0].amountText)
    assertEquals("CNY", plan[0].currency)
    assertEquals("r-flat", plan[0].ruleId)
  }

  @Test
  fun `没有规则时计划结果为空金额 状态说明原因`() {
    val rows = listOf(recomputeRow())
    val plan = UsageRecomputeEngine.plan(rows, PriceRuleConfig(), fallbackOf = { null })
    assertEquals(1, plan.size)
    assertFalse(plan[0].estimated)
    assertEquals("", plan[0].amountText)
    assertNull(plan[0].amount)
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, plan[0].status)
  }

  @Test
  fun `停用的规则不参与重算`() {
    val rate = PriceRate(BigDecimal("2"), BigDecimal("0.2"), BigDecimal("2"), BigDecimal("8"))
    val config = PriceRuleConfig(rules = listOf(flatRule(rate).copy(enabled = false)))
    val plan = UsageRecomputeEngine.plan(listOf(recomputeRow()), config, fallbackOf = { null })
    assertFalse("停用规则等于没有规则", plan[0].estimated)
    assertEquals("", plan[0].amountText)
  }

  @Test
  fun `时段规则在峰谷不同时刻给不同单价`() {
    val base = PriceRate(BigDecimal("1"), BigDecimal("0.1"), BigDecimal("1"), BigDecimal("4"))
    val peak = PriceRate(BigDecimal("2"), BigDecimal("0.2"), BigDecimal("2"), BigDecimal("8"))
    val rule = PriceRule(
      id = "r-peak",
      model = "*",
      type = PriceRuleType.TIME_OF_DAY,
      baseRate = base,
      periods = listOf(
        PricePeriod(
          id = "peak",
          label = "高峰",
          days = emptySet(),
          startMinute = 9 * 60,
          endMinute = 12 * 60,
          rate = peak,
        )
      ),
      timeZoneId = "Asia/Shanghai",
    )
    val config = PriceRuleConfig(rules = listOf(rule))
    val peakRow = recomputeRow(at = shanghai(hour = 10)) // 高峰 09:00-12:00
    val offRow = recomputeRow(at = shanghai(hour = 20)) // 默认档
    val plan = UsageRecomputeEngine.plan(listOf(peakRow, offRow), config, fallbackOf = { null })
    assertTrue(plan[0].estimated)
    assertEquals("10", plan[0].amountText)
    assertTrue(plan[1].estimated)
    assertEquals("5", plan[1].amountText)
  }

  @Test
  fun `汇总把扫描 估算 未估算分开数`() {
    val summary = RecomputeSummary(
      scanned = 10,
      estimated = 7,
      unknown = 3,
      written = 10,
      at = 1L,
      unknownByStatus = mapOf(PricingStatus.UNESTIMATED_NO_RULE to 2, PricingStatus.UNESTIMATED_CONFLICT to 1),
    )
    assertTrue(summary.ran)
    assertEquals(10, summary.written)
    assertEquals(3, summary.unknownByStatus.values.sum())
    assertFalse(RecomputeSummary(0, 0, 0, 0, 0L).ran)
  }

  private fun at(): Long = 1_900_000_000_000L

  /** 规则时区(Asia/Shanghai)下某天某个整点的时间戳。 */
  private fun shanghai(hour: Int, day: Int = 15): Long =
    java.util.GregorianCalendar(
      java.util.TimeZone.getTimeZone("Asia/Shanghai"),
      java.util.Locale.US,
    ).apply {
      clear()
      set(2027, 0, day, hour, 0, 0)
    }.timeInMillis

  private fun flatRule(rate: PriceRate) = PriceRule(
    id = "r-flat",
    model = "*",
    type = PriceRuleType.FLAT,
    baseRate = rate,
    timeZoneId = "Asia/Shanghai",
  )

  private fun recomputeRow(
    at: Long = 1_800_000_000_000L,
    promptTokens: Int = 1_000_000,
    completionTokens: Int = 1_000_000,
  ) = UsageRecomputeRow(
    id = 1L,
    timestamp = at,
    keyGroupId = "cfg-1",
    providerId = "api.deepseek.com",
    model = "deepseek-chat",
    modelRole = "chat",
    promptTokens = promptTokens,
    cachedTokens = 0,
    completionTokens = completionTokens,
  )
}
