package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 通用费用计算引擎([PriceCalculator])的单元测试。
 *
 * 这里盯的是「同一个公式,所有规则类型都走它」:固定价 / 峰谷价 / 缓存差异价 / 自定义计价单位
 * 的区别只在传给它的 [PriceRate],不在公式里。任何一档算错,历史账就是错的。
 */
class PriceCalculatorTest {

  /** 1000 输入(其中 400 命中缓存)、500 输出。 */
  private val prompt = 1_000_000
  private val cached = 400_000
  private val completion = 500_000

  private fun rate(
    input: String,
    cacheHit: String,
    output: String,
    cacheMiss: String = input,
    currency: String = "CNY",
    unitTokens: Long = DEFAULT_UNIT_TOKENS,
  ) = PriceRate(
    input = BigDecimal(input),
    cacheHit = BigDecimal(cacheHit),
    cacheMiss = BigDecimal(cacheMiss),
    output = BigDecimal(output),
    currency = currency,
    unitTokens = unitTokens,
  )

  @Test
  fun `固定价格 - 缓存命中与未命中分别计价`() {
    val breakdown = PriceCalculator.compute(rate("2", "0.5", "8"), prompt, cached, completion)
    // 未命中 600k × 2 + 命中 400k × 0.5 + 输出 500k × 8,全部 / 1e6
    assertEquals("1.2", Decimal.plain(breakdown.uncachedAmount))
    assertEquals("0.2", Decimal.plain(breakdown.cacheHitAmount))
    assertEquals("4", Decimal.plain(breakdown.outputAmount))
    assertEquals("5.4", Decimal.plain(breakdown.amount))
    assertEquals(600_000L, breakdown.uncachedTokens)
    assertEquals(400_000L, breakdown.cachedHitTokens)
  }

  @Test
  fun `不区分缓存的服务商 - 命中与未命中同价时总额等于输入总价`() {
    val split = PriceCalculator.compute(rate("2.4", "2.4", "9.6"), prompt, cached, completion)
    val flat = PriceCalculator.compute(rate("2.4", "2.4", "9.6", cacheMiss = "2.4"), prompt, 0, completion)
    // 命中 400k 与未命中 600k 同价 ⇒ 与「一次都没有命中」等价
    assertEquals(Decimal.plain(flat.amount), Decimal.plain(split.amount))
  }

  @Test
  fun `多档价格 - 高峰与低峰用各自单价`() {
    val peak = PriceCalculator.compute(rate("2", "0.04", "8"), prompt, cached, completion)
    val offPeak = PriceCalculator.compute(rate("1", "0.02", "4"), prompt, cached, completion)
    // (600k×2 + 400k×0.04 + 500k×8)/1e6 = 1.2 + 0.016 + 4 = 5.216
    assertEquals("5.216", Decimal.plain(peak.amount))
    // (600k×1 + 400k×0.02 + 500k×4)/1e6 = 0.6 + 0.008 + 2 = 2.608
    assertEquals("2.608", Decimal.plain(offPeak.amount))
  }

  @Test
  fun `自定义计价单位 - 每千 token 标价时按千折算`() {
    val breakdown = PriceCalculator.compute(
      rate("2", "0.5", "8", unitTokens = 1_000L),
      prompt, cached, completion
    )
    assertEquals("5400", Decimal.plain(breakdown.amount))
    assertEquals(1_000L, breakdown.unitTokens)
  }

  @Test
  fun `多币种 - 币种原样带出,不做任何换算`() {
    val usd = PriceCalculator.compute(rate("0.3", "0.03", "1.2", currency = "USD"), prompt, cached, completion)
    assertEquals("USD", usd.currency)
    // (600k×0.3 + 400k×0.03 + 500k×1.2)/1e6 = 0.18 + 0.012 + 0.6
    assertEquals("0.792", Decimal.plain(usd.amount))
  }

  @Test
  fun `高精度 - 极小单价不丢有效数字`() {
    // 1 token × 0.02 / 1e6 = 2e-8;用 Double 算这里会掉到浮点噪声里
    val breakdown = PriceCalculator.compute(rate("1", "0.02", "4"), 1, 1, 0)
    assertEquals("0.00000002", Decimal.plain(breakdown.amount))
  }

  @Test
  fun `脏数据 - 缓存命中数超过输入总量时收敛到输入总量,未命中不为负`() {
    val counts = PriceCalculator.split(promptTokens = 100, cachedTokens = 500, completionTokens = 10)
    assertEquals(100L, counts.cachedHitTokens)
    assertEquals(0L, counts.uncachedTokens)
    val breakdown = PriceCalculator.compute(rate("2", "0.5", "8"), 100, 500, 10)
    assertTrue(breakdown.uncachedAmount.signum() == 0)
  }

  @Test
  fun `负数与零 token 不会算出负费用`() {
    val breakdown = PriceCalculator.compute(rate("2", "0.5", "8"), -100, -20, -5)
    assertTrue(breakdown.amount.signum() == 0)
    assertEquals(0L, breakdown.uncachedTokens)
  }

  @Test
  fun `计价单位写坏成 0 时退回每百万,不除零`() {
    val breakdown = PriceCalculator.compute(rate("2", "0.5", "8", unitTokens = 0L), prompt, cached, completion)
    assertEquals(DEFAULT_UNIT_TOKENS, breakdown.unitTokens)
    assertEquals("5.4", Decimal.plain(breakdown.amount))
  }
}
