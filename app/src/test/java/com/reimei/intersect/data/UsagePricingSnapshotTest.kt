package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.FxPolicy
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PriceEngine
import com.reimei.intersect.data.pricing.PricePeriod
import com.reimei.intersect.data.pricing.PriceQuery
import com.reimei.intersect.data.pricing.PriceRate
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleType
import com.reimei.intersect.data.pricing.PricingInput
import com.reimei.intersect.data.pricing.PricingOutcome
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
 * 流水写入([UsageWriter.build] + 快照落列)的单元测试。
 *
 * 两条口径必须同时成立:
 * - **价格快照进得了流水**(规则 id / 版本 / 四类单价 / 时区 / 本地时刻 / 币种 / 状态);
 * - **未估算不写成 0 元**(金额 REAL 列是 0,但状态列明确未估算,`originalAmount` 是 null)。
 */
class UsagePricingSnapshotTest {

  private val at = GregorianCalendar(TimeZone.getTimeZone("Asia/Shanghai"), Locale.US).apply {
    clear()
    set(2026, 10, 30, 10, 0, 0) // 2026-11-30(周一)10:00 北京时间 = 高峰
  }.timeInMillis

  private val peakRule = PriceRule(
    id = "preset:deepseek-flash",
    version = 4,
    providerId = "api.deepseek.com",
    providerName = "DeepSeek",
    model = "deepseek-flash",
    type = PriceRuleType.TIME_OF_DAY,
    baseRate = PriceRate(BigDecimal("1"), BigDecimal("0.02"), BigDecimal("1"), BigDecimal("4")),
    periods = listOf(
      PricePeriod("peak-morning", "高峰时段(上午)", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60,
        PriceRate(BigDecimal("2"), BigDecimal("0.04"), BigDecimal("2"), BigDecimal("8")))
    ),
    timeZoneId = "Asia/Shanghai",
    presetId = "deepseek-flash",
    adoptedPresetVersion = 4,
    verifiedOn = "2026-11-29",
  )

  private fun call(
    prompt: Int = 1_000_000,
    cached: Int = 400_000,
    completion: Int = 100_000,
    usage: Boolean = true,
  ) = UsageCall(
    timestamp = at,
    keyGroupId = "key-1",
    model = "deepseek-flash",
    chatWindowId = "角色A",
    usage = if (usage) ApiUsage(prompt, completion, cached, prompt + completion) else null,
    characterId = "c1",
    conversationId = "conv-1",
    providerId = "api.deepseek.com",
    modelRole = UsageModelRole.CHAT,
    isStream = true,
  )

  private fun outcome(call: UsageCall, rules: List<PriceRule>, fx: FxPolicy = FxPolicy()): PricingOutcome {
    val usage = call.usage!!
    return PriceEngine.price(
      PricingInput(
        query = PriceQuery(call.timestamp, call.providerId.orEmpty(), call.keyGroupId, call.model, call.modelRole),
        promptTokens = usage.promptTokens,
        cachedTokens = usage.cachedTokens,
        completionTokens = usage.completionTokens,
      ),
      rules = rules,
      fx = fx,
    )
  }

  @Test
  fun `已估算 - 价格快照逐字段落进流水`() {
    val c = call()
    val entry = UsageWriter.build(c, outcome(c, listOf(peakRule)))!!
    assertEquals("preset:deepseek-flash", entry.priceRuleId)
    assertEquals(4, entry.priceRuleVersion)
    assertEquals("time", entry.priceRuleType)
    assertEquals("user", entry.priceRuleSource) // 这条规则没标来源,默认就是用户配置
    assertEquals("peak-morning", entry.pricePeriodId)
    assertEquals("高峰时段(上午)", entry.pricePeriodLabel)
    assertEquals(1_000_000L, entry.priceUnitTokens)
    assertEquals("CNY", entry.priceUnitCurrency)
    assertEquals("2", entry.priceUnitInput)
    assertEquals("0.04", entry.priceUnitCacheHit)
    assertEquals("2", entry.priceUnitCacheMiss)
    assertEquals("8", entry.priceUnitOutput)
    assertEquals("Asia/Shanghai", entry.pricingTimeZone)
    assertEquals("2026-11-30T10:00:00+08:00", entry.pricingLocalTime)
    assertEquals(PricingStatus.ESTIMATED, entry.pricingStatus)
    assertEquals(MeteringStatus.RECORDED, entry.meteringStatus)
    assertEquals("deepseek-flash", entry.pricePresetId)
    assertEquals(4, entry.pricePresetVersion)
    // 未命中 600k×2 + 命中 400k×0.04 + 输出 100k×8 = 1.2 + 0.016 + 0.8
    assertEquals("2.016", entry.priceAmountText)
    assertEquals("CNY", entry.originalCurrency)
    assertEquals("CNY", entry.estimatedCurrency)
    assertEquals(2.016, entry.originalAmount!!, 1e-12)
    assertEquals(2.016, entry.estimatedAmount, 1e-12)
  }

  @Test
  fun `已估算 - token 拆分与原字段一致,不重复计费`() {
    val c = call(prompt = 1_000_000, cached = 400_000, completion = 100_000)
    val entry = UsageWriter.build(c, outcome(c, listOf(peakRule)))!!
    assertEquals(1_000_000, entry.promptTokens)
    assertEquals(400_000, entry.cachedTokens)
    assertEquals(100_000, entry.completionTokens)
    // 命中数必须落在输入总量以内(未命中 = 600k),不能把命中再算一次
    assertTrue(entry.cachedTokens <= entry.promptTokens)
  }

  @Test
  fun `未估算 - 金额留 0 但状态明确,originalAmount 是 null 而不是 0`() {
    val c = call()
    val entry = UsageWriter.build(c, outcome(c, emptyList()))!!
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, entry.pricingStatus)
    assertNull(entry.originalAmount)
    assertEquals("", entry.priceAmountText)
    assertEquals(0.0, entry.cost, 1e-12)
    assertEquals(0.0, entry.estimatedAmount, 1e-12)
    // token 照记,不受计价失败影响
    assertEquals(1_000_000, entry.promptTokens)
    assertEquals(400_000, entry.cachedTokens)
    // 币种兜底成仓库口径,不留空串(统计按币种分组,空串会漏掉整行)
    assertEquals(Pricing.CURRENCY_CNY, entry.estimatedCurrency)
  }

  @Test
  fun `多币种 - 原币种金额与汇率分别落列`() {
    val usdRule = peakRule.copy(
      id = "usd-rule",
      // 换成固定价(清空峰谷档):否则高峰时刻会用档位里的 CN 单,币种永远归不到 USD
      type = PriceRuleType.FLAT,
      periods = emptyList(),
      baseRate = PriceRate(BigDecimal("0.3"), BigDecimal("0.03"), BigDecimal("0.3"), BigDecimal("1.2"), currency = "USD"),
    )
    val c = call()
    val entry = UsageWriter.build(
      c,
      outcome(c, listOf(usdRule), FxPolicy(targetCurrency = "CNY", rates = mapOf("USD" to BigDecimal("7.2")))),
    )!!
    assertEquals("USD", entry.originalCurrency)
    assertEquals("CNY", entry.estimatedCurrency)
    assertEquals("0.3", entry.priceUnitCacheMiss)
    assertEquals("USD", entry.priceUnitCurrency)
    assertEquals("7.2", Decimal.plain(Decimal.of(entry.fxRate!!)))
    assertEquals(entry.originalAmount!! * 7.2, entry.estimatedAmount, 1e-9)
  }

  @Test
  fun `脏数据 - 缓存命中数超过输入总量时被收敛`() {
    val c = call(prompt = 100, cached = 999, completion = 10)
    val entry = UsageWriter.build(c, outcome(c, listOf(peakRule)))!!
    assertEquals(100, entry.cachedTokens)
  }

  @Test
  fun `没有 usage - 不产出流水(不编 token)`() {
    val c = call(usage = false)
    assertNull(UsageWriter.build(c, PricingOutcome(snapshot = com.reimei.intersect.data.pricing.PricingSnapshot())))
  }

  @Test
  fun `落库异常 - 只返回 false,不把异常扔回聊天`() {
    val c = call()
    val entry = UsageWriter.build(c, outcome(c, listOf(peakRule)))
    assertNotNull(entry)
    assertFalse(UsageWriter.write(entry) { throw IllegalStateException("磁盘满") })
    assertTrue(UsageWriter.write(entry) { })
    assertFalse(UsageWriter.write(null) { })
  }

  @Test
  fun `旧口径保留 - build(call, ModelPrice) 的 cost 仍与 v1 公式逐位相同`() {
    val price = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
    val c = call()
    val entry = UsageWriter.build(c, price)!!
    val legacy = Pricing.costInCny(price, 1_000_000, 400_000, 100_000)
    assertEquals(legacy, entry.cost, 0.0)
    assertEquals(PricingStatus.ESTIMATED, entry.pricingStatus)
    assertEquals("CNY", entry.originalCurrency)
  }
}
