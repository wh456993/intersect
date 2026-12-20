package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 多维聚合的纯计算部分([UsageAggregator])与维度定义([UsageDimensionV3])的单元测试。
 *
 * SQL 只能在真机上跑,所以「币种不许混加」「未估算不是 0 元」「未计量与未估算分开统计」
 * 这些规矩必须在这里用纯函数钉死 —— 它们一旦错了,统计页会给出一个漂亮但错误的数字。
 */
class UsageAggregatorTest {

  private fun row(
    key: String,
    currency: String = "CNY",
    status: String = PricingStatus.ESTIMATED,
    requests: Long = 1,
    prompt: Long = 1_000,
    cached: Long = 200,
    completion: Long = 500,
    amount: String = "0.01",
  ) = UsageAggregateRow(key, currency, status, requests, prompt, cached, completion, BigDecimal(amount))

  @Test
  fun `切片 - 同一维度值合并成一个切片`() {
    val slices = UsageAggregator.slices(
      listOf(
        row("角色A", requests = 2, prompt = 2_000, completion = 1_000),
        row("角色A", requests = 3, prompt = 3_000, completion = 1_500),
        row("角色B", requests = 1, prompt = 100, completion = 50),
      )
    )
    assertEquals(2, slices.size)
    val a = slices.first { it.key == "角色A" }
    assertEquals(5, a.requests)
    assertEquals(5_000, a.promptTokens)
    assertEquals(2_500, a.completionTokens)
    assertEquals(7_500, a.totalTokens)
  }

  @Test
  fun `币种 - 不同币种分开累加,绝不相加`() {
    val slices = UsageAggregator.slices(
      listOf(
        row("角色A", currency = "CNY", amount = "1.5"),
        row("角色A", currency = "USD", amount = "0.25"),
      )
    )
    val slice = slices.first()
    assertEquals(2, slice.estimatedByCurrency.size)
    assertEquals("1.5", com.reimei.intersect.data.pricing.Decimal.plain(slice.amountOf("CNY")))
    assertEquals("0.25", com.reimei.intersect.data.pricing.Decimal.plain(slice.amountOf("USD")))
    // 没统计过的币种返回 0(而不是 null),但不会把两种币加成一笔
    assertEquals(BigDecimal.ZERO, slice.amountOf("JPY"))
  }

  @Test
  fun `未估算的行不进金额,单独计数`() {
    val slices = UsageAggregator.slices(
      listOf(
        row("角色A", status = PricingStatus.ESTIMATED, amount = "2"),
        row("角色A", status = PricingStatus.UNESTIMATED_NO_RULE, requests = 3, amount = "0"),
        row("角色A", status = PricingStatus.UNESTIMATED_CONFLICT, requests = 1, amount = "0"),
        row("角色A", status = PricingStatus.UNKNOWN, requests = 2, amount = "0"),
      )
    )
    val slice = slices.first()
    assertEquals(7, slice.requests)
    // 只有已估算的那 1 笔有金额:未估算不是 0 元,也不许当成 0 加进去
    assertEquals("2", com.reimei.intersect.data.pricing.Decimal.plain(slice.amountOf("CNY")))
    assertEquals(4, slice.unestimatedRequests)
    assertEquals(2, slice.unknownPricingRequests)
  }

  @Test
  fun `区间合计 - token 全量,金额按币种,未估算与未计量分开`() {
    val totals = UsageAggregator.totals(
      listOf(
        row("x", currency = "CNY", amount = "1"),
        row("y", currency = "CNY", amount = "2"),
        row("z", currency = "USD", amount = "3"),
        row("w", status = PricingStatus.UNESTIMATED_NO_RULE, amount = "0"),
      ),
      unmeteredEvents = mapOf(MeteringStatus.MISSING_USAGE to 4L, MeteringStatus.REQUEST_FAILED to 2L),
    )
    assertEquals(4, totals.requests)
    // 4 行里 3 行已估算(1 行未估算)
    assertEquals(3, totals.estimatedRequests)
    assertEquals(1, totals.unestimatedRequests)
    assertEquals("3", com.reimei.intersect.data.pricing.Decimal.plain(totals.byCurrency["CNY"]!!))
    assertEquals("3", com.reimei.intersect.data.pricing.Decimal.plain(totals.byCurrency["USD"]!!))
    assertEquals(6, totals.unmeteredCount)
    assertEquals(4L, totals.unmeteredEvents[MeteringStatus.MISSING_USAGE])
  }

  @Test
  fun `完整率 - 没有请求时返回 0 而不是 100 分之 100`() {
    val coverage = UsageCoverage(requests = 0, estimatedRequests = 0, unestimatedByStatus = emptyMap(), unmeteredByStatus = emptyMap())
    assertEquals(0.0, coverage.estimatedRatio, 0.0)
    val half = UsageCoverage(2, 1, mapOf(PricingStatus.UNESTIMATED_NO_RULE to 1), mapOf(MeteringStatus.MISSING_USAGE to 3))
    assertEquals(0.5, half.estimatedRatio, 1e-9)
    assertEquals(3, half.unmeteredTotal)
  }

  @Test
  fun `维度定义 - 七个维度都落在既有列上,日期维度走本地日历日`() {
    val dims = UsageDimensionV3.entries
    assertEquals(7, dims.size)
    assertEquals(
      setOf("character_id", "provider_id", "key_group_id", "model_name", "model_role", "day", "currency"),
      dims.map { it.key }.toSet(),
    )
    // 日期不是列:用 strftime 出来,与阶段 1 的按天口径一致
    assertTrue(UsageDimensionV3.Day.expression.contains("strftime"))
    assertFalse(UsageDimensionV3.Day.skipEmpty)
    // 币种空值没有意义,该排除
    assertTrue(UsageDimensionV3.Currency.skipEmpty)
    assertEquals(UsageDimensionV3.Model, UsageDimensionV3.ofKey("model_name"))
    assertEquals(null, UsageDimensionV3.ofKey("nope"))
  }

  @Test
  fun `计价状态 - 未估算与未知是两种状态,都不算已估算`() {
    assertTrue(PricingStatus.isEstimated(PricingStatus.ESTIMATED))
    assertTrue(PricingStatus.isUnestimated(PricingStatus.UNESTIMATED_NO_RULE))
    assertTrue(PricingStatus.isUnestimated(PricingStatus.UNESTIMATED_CONFLICT))
    assertTrue(PricingStatus.isUnestimated(PricingStatus.UNESTIMATED_INVALID_TIMEZONE))
    assertTrue(PricingStatus.isUnestimated(PricingStatus.UNESTIMATED_ERROR))
    // 历史数据的状态是「未知」:既不该算已估算,也不该算进「未估算占比」
    assertFalse(PricingStatus.isEstimated(PricingStatus.UNKNOWN))
    assertFalse(PricingStatus.isUnestimated(PricingStatus.UNKNOWN))
  }

  @Test
  fun `计量状态 - Token 未计量与费用未估算是两件事`() {
    assertEquals(6, MeteringStatus.ALL.size)
    assertFalse(MeteringStatus.isUnmetered(MeteringStatus.RECORDED))
    assertFalse(MeteringStatus.isUnmetered(MeteringStatus.UNKNOWN))
    assertTrue(MeteringStatus.isUnmetered(MeteringStatus.MISSING_USAGE))
    assertTrue(MeteringStatus.isUnmetered(MeteringStatus.REQUEST_FAILED))
    assertTrue(MeteringStatus.isUnmetered(MeteringStatus.CANCELLED))
    assertTrue(MeteringStatus.isUnmetered(MeteringStatus.UNMEASURABLE))
    // 两套状态只在「历史未知」这一个值上重合:一个 token 都没有时,不可能有「费用已估算」
    assertEquals(
      setOf(MeteringStatus.UNKNOWN),
      MeteringStatus.ALL.toSet() intersect PricingStatus.ALL.toSet(),
    )
  }
}
