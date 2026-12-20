package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.PricePeriod
import com.reimei.intersect.data.pricing.PriceQuery
import com.reimei.intersect.data.pricing.PriceRate
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleType
import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * 历史重算([UsageRecomputeEngine])的单元测试。
 *
 * 重算的定位很明确:**用现在的价格再看一遍,结果写进另一组列**,原始结算结果一动不动。
 * 所以这里的断言集中在「重算结果自己是什么」以及「算不出来时不许写 0」。
 */
class UsageRecomputeTest {

  @Test
  fun auditFailureDoesNotEraseCommittedSummary() {
    val summary = RecomputeSummary(2, 1, 1, 2, 42)
    assertEquals(summary.copy(auditRecorded = true), recordAudit(summary) {})
    assertEquals(summary.copy(auditRecorded = false), recordAudit(summary) { error("disk failure") })
  }

  @Test
  fun auditCancellationPropagates() {
    val cancellation = kotlinx.coroutines.CancellationException("cancelled")
    try {
      recordAudit(RecomputeSummary(1, 1, 0, 1, 42)) { throw cancellation }
      org.junit.Assert.fail("cancellation swallowed")
    } catch (actual: kotlinx.coroutines.CancellationException) {
      assertTrue(actual === cancellation)
    }
  }

  private val at = GregorianCalendar(TimeZone.getTimeZone("Asia/Shanghai"), Locale.US).apply {
    clear()
    set(2026, 10, 30, 10, 0, 0) // 周一 10:00 = 高峰
  }.timeInMillis

  private val peakRule = PriceRule(
    id = "preset:deepseek-flash",
    version = 5,
    providerId = "api.deepseek.com",
    model = "deepseek-flash",
    type = PriceRuleType.TIME_OF_DAY,
    baseRate = PriceRate(BigDecimal("1"), BigDecimal("0.02"), BigDecimal("1"), BigDecimal("4")),
    periods = listOf(
      PricePeriod("peak", "高峰", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60,
        PriceRate(BigDecimal("2"), BigDecimal("0.04"), BigDecimal("2"), BigDecimal("8")))
    ),
    timeZoneId = "Asia/Shanghai",
  )

  private fun row(
    id: Long = 1L,
    model: String = "deepseek-flash",
    provider: String = "api.deepseek.com",
    prompt: Int = 1_000_000,
    cached: Int = 0,
    completion: Int = 0,
  ) = UsageRecomputeRow(
    id = id,
    timestamp = at,
    keyGroupId = "key-1",
    providerId = provider,
    model = model,
    modelRole = UsageModelRole.CHAT,
    promptTokens = prompt,
    cachedTokens = cached,
    completionTokens = completion,
  )

  @Test
  fun `能算出价 - 用当前规则重算并带上规则 id 与版本`() {
    val plan = UsageRecomputeEngine.plan(listOf(row()), PriceRuleConfig(rules = listOf(peakRule)))
    assertEquals(1, plan.size)
    val result = plan.first()
    assertTrue(result.estimated)
    assertEquals("2", result.amountText)
    assertEquals("CNY", result.currency)
    assertEquals("preset:deepseek-flash", result.ruleId)
    assertEquals(PricingStatus.ESTIMATED, result.status)
  }

  @Test
  fun `算不出价 - 留空并写明状态,不写 0`() {
    val plan = UsageRecomputeEngine.plan(listOf(row(model = "没人配过价的模型")), PriceRuleConfig(rules = listOf(peakRule)))
    val result = plan.first()
    assertFalse(result.estimated)
    assertEquals("", result.amountText)
    assertNull(result.amount)
    assertEquals("", result.currency)
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, result.status)
  }

  @Test
  fun `规则冲突 - 重算同样报冲突,不随机挑一条`() {
    val other = peakRule.copy(id = "another")
    val plan = UsageRecomputeEngine.plan(listOf(row()), PriceRuleConfig(rules = listOf(peakRule, other)))
    val result = plan.first()
    assertFalse(result.estimated)
    assertEquals(PricingStatus.UNESTIMATED_CONFLICT, result.status)
  }

  @Test
  fun `兜底参考价 - 没有规则时用内置价,标记来源仍是 builtin`() {
    val legacy = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
    val plan = UsageRecomputeEngine.plan(
      listOf(row()),
      PriceRuleConfig(),
      fallbackOf = { if (it == "deepseek-flash") legacy else null },
    )
    val result = plan.first()
    assertTrue(result.estimated)
    assertEquals("2", result.amountText)
    assertEquals("builtin:deepseek-flash", result.ruleId)
  }

  @Test
  fun `单条异常 - 整批计划失败而不返回部分结果`() {
    val boom = IllegalStateException("配置读坏了")
    val failure = runCatching {
      UsageRecomputeEngine.plan(
        listOf(row(id = 1), row(id = 2, model = "boom-model")),
        PriceRuleConfig(rules = listOf(peakRule)),
        fallbackOf = { model -> if (model == "boom-model") throw boom else null },
      )
    }.exceptionOrNull()
    assertTrue(failure === boom)
  }

  @Test
  fun `峰谷 - 同一行的时刻决定用哪一档,重算不会把高峰算成空闲`() {
    val config = PriceRuleConfig(rules = listOf(peakRule))
    val peakRow = row()
    val offPeak = peakRow.copy(timestamp = at + 10 * 3_600_000L) // 20:00
    assertEquals("2", UsageRecomputeEngine.plan(listOf(peakRow), config).first().amountText)
    assertEquals("1", UsageRecomputeEngine.plan(listOf(offPeak), config).first().amountText)
  }

  @Test
  fun `重算只读事实 - 行里没有原结算金额可读,金额列无从被覆盖`() {
    // 结构性保证:[UsageRecomputeRow] 根本不带 cost / estimated_amount / price_amount_text
    val row = row(prompt = 2_000_000, cached = 1_000_000, completion = 500_000)
    val call = row.toCall()
    assertNotNull(call.usage)
    assertEquals(2_000_000, call.usage!!.promptTokens)
    assertEquals(1_000_000, call.usage!!.cachedTokens)
    assertEquals(500_000, call.usage!!.completionTokens)
    // 计价用的时间与匹配事实必须原样带过去
    assertEquals(row.timestamp, call.timestamp)
    assertEquals(row.keyGroupId, call.keyGroupId)
    assertEquals(row.providerId, call.providerId)
    assertEquals(row.modelRole, call.modelRole)
  }

  @Test
  fun `汇总 - 统计扫描数、已估算数、未估算状态分布`() {
    val plan = UsageRecomputeEngine.plan(
      listOf(row(id = 1), row(id = 2), row(id = 3, model = "未知模型")),
      PriceRuleConfig(rules = listOf(peakRule)),
    )
    val estimated = plan.count { it.estimated }
    val unknown = plan.count { !it.estimated }
    assertEquals(2, estimated)
    assertEquals(1, unknown)
    val byStatus = plan.filterNot { it.estimated }.groupingBy { it.status }.eachCount()
    assertEquals(1, byStatus[PricingStatus.UNESTIMATED_NO_RULE])
  }

  @Test
  fun `空区间 - 什么都没扫到也是合法结果`() {
    val plan = UsageRecomputeEngine.plan(emptyList(), PriceRuleConfig(rules = listOf(peakRule)))
    assertTrue(plan.isEmpty())
    val summary = RecomputeSummary(plan.size, 0, 0, 0, at)
    assertFalse(summary.ran)
  }

  @Test
  fun `未估算结果对象 - 金额字段为空而不是 '0'`() {
    val unknown = RecomputeResult.unknown(7L, PricingStatus.UNESTIMATED_NO_RULE)
    assertEquals("", unknown.amountText)
    assertNull(unknown.amount)
    assertEquals("", unknown.currency)
    assertEquals(7L, unknown.rowId)
  }

  @Test
  fun `重算保留各规则原币种而不把换算金额写成原币金额`() {
    val usdRule = peakRule.copy(id = "usd", model = "usd-model", type = PriceRuleType.FLAT,
      periods = emptyList(), baseRate = peakRule.baseRate.copy(currency = "USD"))
    val cnyRule = peakRule.copy(id = "cny", model = "cny-model", type = PriceRuleType.FLAT,
      periods = emptyList(), baseRate = peakRule.baseRate.copy(currency = "CNY"))
    val plan = UsageRecomputeEngine.plan(
      listOf(row(id = 1, model = "usd-model"), row(id = 2, model = "cny-model")),
      PriceRuleConfig(rules = listOf(usdRule, cnyRule)),
      fx = com.reimei.intersect.data.pricing.FxPolicy(targetCurrency = "CNY", rates = mapOf("USD" to BigDecimal("7.2"))),
    )
    assertEquals(listOf("USD", "CNY"), plan.map { it.currency })
    assertEquals(listOf("1", "1"), plan.map { it.amountText })
    assertEquals(listOf(1L, 2L), plan.map { it.rowId })
  }

  @Test
  fun `查询构造 - PriceQuery 与生产链路口径一致`() {
    val query = PriceQuery(at, "api.deepseek.com", "key-1", "deepseek-flash", UsageModelRole.CHAT)
    assertEquals(at, query.timestamp)
    assertEquals("api.deepseek.com", query.providerId)
    assertEquals("key-1", query.apiConfigId)
  }
}
