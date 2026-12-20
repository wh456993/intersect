package com.reimei.intersect.data.pricing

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
 * 计价总入口([PriceEngine])的单元测试:规则 → 档位 → 费用 → 快照。
 *
 * 这里同时钉住「未估算不是 0 元」这条规矩:没有规则时 `amount` / `originalAmount` 必须是 null,
 * `status` 必须是 `unestimated_*`,而不是一个看起来很像结果的 0。
 */
class PriceEngineTest {

  private fun localMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: String = "Asia/Shanghai"): Long =
    GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US).apply {
      clear()
      set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

  private fun rate(input: String, hit: String, output: String, currency: String = "CNY", unit: Long = DEFAULT_UNIT_TOKENS) =
    PriceRate(BigDecimal(input), BigDecimal(hit), BigDecimal(input), BigDecimal(output), currency, unit)

  private fun query(atMs: Long, model: String = "deepseek-flash", provider: String = "api.deepseek.com") =
    PriceQuery(timestamp = atMs, providerId = provider, apiConfigId = "key-1", model = model, modelRole = "chat")

  private fun rule(
    rate: PriceRate,
    periods: List<PricePeriod> = emptyList(),
    timeZoneId: String = "Asia/Shanghai",
    model: String = "deepseek-flash",
    id: String = "preset:deepseek-flash",
  ) = PriceRule(
    id = id,
    version = 3,
    providerId = "api.deepseek.com",
    model = model,
    type = if (periods.isEmpty()) PriceRuleType.FLAT else PriceRuleType.TIME_OF_DAY,
    baseRate = rate,
    periods = periods,
    timeZoneId = timeZoneId,
    source = PriceRuleSource.OFFICIAL_ADOPTED,
    presetId = "deepseek-flash",
    adoptedPresetVersion = 3,
    verifiedOn = "2026-11-29",
  )

  private val peakPeriods = listOf(
    PricePeriod("peak-morning", "高峰时段(上午)", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60, rate("2", "0.04", "8")),
    PricePeriod("peak-afternoon", "高峰时段(下午)", setOf(1, 2, 3, 4, 5), 14 * 60, 18 * 60, rate("2", "0.04", "8")),
  )

  private fun input(atMs: Long, prompt: Int, cached: Int, completion: Int) = PricingInput(
    query = query(atMs),
    promptTokens = prompt,
    cachedTokens = cached,
    completionTokens = completion,
  )

  // ---- 峰谷 ----

  @Test
  fun `高峰时段按高峰价,空闲时段按空闲价`() {
    val rule = rule(rate("1", "0.02", "4"), peakPeriods)
    val peak = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0), listOf(rule))
    val offPeak = PriceEngine.price(input(localMs(2026, 11, 30, 20, 0), 1_000_000, 0, 0), listOf(rule))
    assertEquals("2", Decimal.plain(peak.originalAmount!!))
    assertEquals("peak-morning", peak.snapshot.periodId)
    assertEquals("1", Decimal.plain(offPeak.originalAmount!!))
    assertEquals("base", offPeak.snapshot.periodId)
  }

  @Test
  fun `周末全天走空闲价`() {
    val rule = rule(rate("1", "0.02", "4"), peakPeriods)
    // 2026-11-28 是周六 10:00
    val weekend = PriceEngine.price(input(localMs(2026, 11, 28, 10, 0), 1_000_000, 0, 0), listOf(rule))
    assertEquals("1", Decimal.plain(weekend.originalAmount!!))
    assertEquals("base", weekend.snapshot.periodId)
  }

  @Test
  fun `缓存命中 - 命中与未命中分别计价,不重复计费`() {
    val rule = rule(rate("1", "0.02", "4"), peakPeriods)
    // 高峰:未命中 500k × 2 + 命中 500k × 0.04 + 输出 100k × 8 = 1 + 0.02 + 0.8
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 500_000, 100_000), listOf(rule))
    assertEquals("1.82", Decimal.plain(outcome.originalAmount!!))
    val breakdown = outcome.breakdown!!
    assertEquals(500_000L, breakdown.cachedHitTokens)
    assertEquals(500_000L, breakdown.uncachedTokens)
    assertEquals("0.02", Decimal.plain(breakdown.cacheHitAmount))
    assertEquals("1", Decimal.plain(breakdown.uncachedAmount))
    assertEquals("0.8", Decimal.plain(breakdown.outputAmount))
  }

  @Test
  fun `跨午夜时段 - 次日凌晨仍按昨夜那一档计价`() {
    val night = PricePeriod("night", "夜间优惠", setOf(1), 22 * 60, 6 * 60, rate("0.5", "0.01", "2"))
    val rule = rule(rate("2", "0.04", "8"), listOf(night))
    // 周二 02:00,靠「前一天是周一」命中夜间档
    val outcome = PriceEngine.price(input(localMs(2026, 12, 1, 2, 0), 1_000_000, 0, 0), listOf(rule))
    assertEquals("night", outcome.snapshot.periodId)
    assertEquals("0.5", Decimal.plain(outcome.originalAmount!!))
    // 周二 20:00 不在夜间档
    val evening = PriceEngine.price(input(localMs(2026, 12, 1, 20, 0), 1_000_000, 0, 0), listOf(rule))
    assertEquals("base", evening.snapshot.periodId)
    assertEquals("2", Decimal.plain(evening.originalAmount!!))
  }

  @Test
  fun `时区切换 - 同一条规则在不同时区下命中不同档位`() {
    val peak = listOf(PricePeriod("peak", "高峰", emptySet(), 9 * 60, 12 * 60, rate("4", "0.1", "16")))
    val shanghaiRule = rule(rate("1", "0.02", "4"), peak, timeZoneId = "Asia/Shanghai")
    val utcRule = rule(rate("1", "0.02", "4"), peak, timeZoneId = "UTC")
    // 同一瞬间:北京 10:00(高峰) / UTC 02:00(空闲)
    val instant = localMs(2026, 11, 30, 10, 0, "Asia/Shanghai")
    val cn = PriceEngine.price(input(instant, 1_000_000, 0, 0), listOf(shanghaiRule))
    val utc = PriceEngine.price(input(instant, 1_000_000, 0, 0), listOf(utcRule))
    assertEquals("peak", cn.snapshot.periodId)
    assertEquals("4", Decimal.plain(cn.originalAmount!!))
    assertEquals("base", utc.snapshot.periodId)
    assertEquals("1", Decimal.plain(utc.originalAmount!!))
    assertEquals("UTC", utc.snapshot.timeZoneId)
  }

  // ---- 快照 ----

  @Test
  fun `快照 - 规则 id 版本 单价 时区 本地时刻 币种 全部落下来`() {
    val rule = rule(rate("1", "0.02", "4"), peakPeriods)
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0), listOf(rule))
    val snapshot = outcome.snapshot
    assertEquals("preset:deepseek-flash", snapshot.ruleId)
    assertEquals(3, snapshot.ruleVersion)
    assertEquals("time", snapshot.ruleType)
    assertEquals("official_adopted", snapshot.ruleSource)
    assertEquals("2026-11-30T10:00:00+08:00", snapshot.localTime)
    assertEquals("Asia/Shanghai", snapshot.timeZoneId)
    assertEquals("CNY", snapshot.currency)
    assertEquals("2", Decimal.plain(snapshot.unitCacheMiss!!))
    assertEquals("0.04", Decimal.plain(snapshot.unitCacheHit!!))
    assertEquals("8", Decimal.plain(snapshot.unitOutput!!))
    assertEquals(DEFAULT_UNIT_TOKENS, snapshot.unitTokens)
    assertEquals("deepseek-flash", snapshot.presetId)
    assertEquals(3, snapshot.presetVersion)
    assertEquals(PricingStatus.ESTIMATED, snapshot.status)
    assertTrue(outcome.estimated)
  }

  @Test
  fun `快照 - 改价后旧快照不变(历史费用稳定的根本)`() {
    // 固定价规则(不带档位):改价与时段无关,断言只盯「旧快照会不会被改价带走」
    val original = rule(rate("1", "0.02", "4"), id = "rule-v1")
    val at = localMs(2026, 11, 30, 10, 0)
    val first = PriceEngine.price(input(at, 1_000_000, 0, 0), listOf(original))
    // 用户把规则改成四倍价
    val repriced = rule(rate("4", "0.08", "16"), id = "rule-v2")
    val second = PriceEngine.price(input(at, 1_000_000, 0, 0), listOf(repriced))
    assertEquals("1", Decimal.plain(first.originalAmount!!))
    assertEquals("4", Decimal.plain(second.originalAmount!!))
    // 快照是不可变值:第二次计价不会回写第一次的结果
    assertEquals("1", Decimal.plain(first.snapshot.amount!!))
    assertEquals("1", Decimal.plain(first.snapshot.unitCacheMiss!!))
    assertEquals("rule-v1", first.snapshot.ruleId)
    assertEquals("4", Decimal.plain(second.snapshot.unitCacheMiss!!))
  }

  // ---- 未估算 ----

  @Test
  fun `没有规则 - 状态是未估算,金额是 null 而不是 0`() {
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0), emptyList())
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, outcome.snapshot.status)
    assertNull(outcome.originalAmount)
    assertNull(outcome.estimatedAmount)
    assertNull(outcome.snapshot.amount)
    assertFalse(outcome.estimated)
    assertTrue(PricingStatus.isUnestimated(outcome.snapshot.status))
  }

  @Test
  fun `规则不覆盖这个模型 - 同样落到未估算`() {
    val rule = rule(rate("1", "0.02", "4"), peakPeriods, model = "deepseek-v4-pro")
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1000, 0, 0), listOf(rule))
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, outcome.snapshot.status)
    assertNull(outcome.snapshot.amount)
  }

  @Test
  fun `规则冲突 - 状态是冲突,不产出金额`() {
    val a = rule(rate("1", "0.02", "4"), peakPeriods, id = "a")
    val b = rule(rate("9", "0.9", "36"), peakPeriods, id = "b")
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0), listOf(a, b))
    assertEquals(PricingStatus.UNESTIMATED_CONFLICT, outcome.snapshot.status)
    assertNull(outcome.snapshot.amount)
    assertTrue(outcome.snapshot.note.contains("a"))
  }

  @Test
  fun `时区写错 - 状态是时区非法,不退回 GMT 算钱`() {
    val bad = rule(rate("1", "0.02", "4"), peakPeriods, timeZoneId = "Asia/Shangai")
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0), listOf(bad))
    assertEquals(PricingStatus.UNESTIMATED_INVALID_TIMEZONE, outcome.snapshot.status)
    assertNull(outcome.snapshot.amount)
  }

  @Test
  fun `兜底参考价 - 没有规则时用内置参考价,并标明来源`() {
    val outcome = PriceEngine.price(
      input(localMs(2026, 11, 30, 10, 0), 1_000_000, 0, 0),
      emptyList(),
      fallback = rate("2", "0.5", "8"),
    )
    assertEquals(PricingStatus.ESTIMATED, outcome.snapshot.status)
    assertEquals("builtin", outcome.snapshot.ruleSource)
    assertEquals("2", Decimal.plain(outcome.originalAmount!!))
  }

  // ---- 多币种 / 汇率 ----

  @Test
  fun `多币种 - 规则是美元时原币种保留,汇率明确时才换算`() {
    val usd = rule(rate("0.3", "0.03", "1.2", currency = "USD"), id = "usd")
    val at = localMs(2026, 11, 30, 10, 0)
    val withFx = PriceEngine.price(
      input(at, 1_000_000, 0, 0),
      listOf(usd),
      fx = FxPolicy(targetCurrency = "CNY", rates = mapOf("USD" to BigDecimal("7.2"))),
    )
    assertEquals("USD", withFx.originalCurrency)
    assertEquals("0.3", Decimal.plain(withFx.originalAmount!!))
    assertEquals("CNY", withFx.estimatedCurrency)
    assertEquals("2.16", Decimal.plain(withFx.estimatedAmount!!))
    assertEquals("7.2", Decimal.plain(withFx.fxRate!!))

    // 没有配置汇率:不换算,估算币种仍是原币种,绝不擅自乘一个猜出来的数
    val noFx = PriceEngine.price(input(at, 1_000_000, 0, 0), listOf(usd), fx = FxPolicy(targetCurrency = "CNY"))
    assertEquals("USD", noFx.originalCurrency)
    assertEquals("USD", noFx.estimatedCurrency)
    assertEquals("0.3", Decimal.plain(noFx.estimatedAmount!!))
    assertNull(noFx.fxRate)
    assertTrue(noFx.snapshot.note.contains("无可用汇率"))
  }

  @Test
  fun `多币种 - 自定义计价单位(每千 token)照样算对`() {
    val perThousand = rule(rate("0.002", "0.0004", "0.008", unit = 1_000L), id = "per-1k")
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 1_000, 0, 0), listOf(perThousand))
    assertEquals(1_000L, outcome.snapshot.unitTokens)
    assertEquals("0.002", Decimal.plain(outcome.originalAmount!!))
  }

  @Test
  fun `异常不会外泄 - 计价入口永不抛`() {
    // 把时段写成开始=结束(0..0)这类病态配置扔进去,只允许返回结果,不允许抛
    val broken = rule(rate("1", "0.02", "4"), listOf(PricePeriod("p", "坏档", emptySet(), 0, 0, rate("1", "0.02", "4"))))
    val outcome = PriceEngine.price(input(localMs(2026, 11, 30, 10, 0), 100, 0, 0), listOf(broken))
    assertNotNull(outcome.snapshot.status)
  }
}
