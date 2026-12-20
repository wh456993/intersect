package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.Decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 图表分桶([UsageTrend])的单元测试。
 *
 * 重点不是「能不能画」,而是两条口径:
 * - 币种跨天合并时**只加同币种**,不同币种各留一行(不换算);
 * - 周粒度从周一起算,与 `UsageBuckets` 的既有周口径一致。
 */
class UsageTrendTest {

  private fun day(
    day: String,
    prompt: Long = 1_000,
    cached: Long = 200,
    completion: Long = 500,
    requests: Long = 1,
    cny: String? = null,
    usd: String? = null,
  ): UsageDayPoint {
    val amounts = LinkedHashMap<String, BigDecimal>()
    cny?.let { amounts["CNY"] = BigDecimal(it) }
    usd?.let { amounts["USD"] = BigDecimal(it) }
    return UsageDayPoint(
      day = day,
      dayIndex = UsageDays.civilDayIndex(day)!!,
      promptTokens = prompt,
      cachedTokens = cached,
      completionTokens = completion,
      requests = requests,
      byCurrency = amounts,
    )
  }

  @Test
  fun `空白模型合并且日期排序`() {
    val grouped = groupModelDays(listOf(" " to day("2026-11-29"), "" to day("2026-11-29"), "m" to day("2026-11-28")))
    assertEquals(3000L, grouped.getValue("").single().totalTokens)
    assertEquals(1500L, grouped.getValue("m").single().totalTokens)
  }

  @Test
  fun `日粒度 - 一天一个桶,标签是 MM-dd`() {
    val buckets = UsageTrend.of(listOf(day("2026-11-28"), day("2026-11-29")), UsageTrendGrain.Day)
    assertEquals(2, buckets.size)
    assertEquals("11-28", buckets[0].label)
    assertEquals("11-29", buckets[1].label)
    assertEquals("2026-11-29", buckets[1].fullLabel)
    assertEquals(1_500, buckets[0].totalTokens)
  }

  @Test
  fun `日粒度 - 输入顺序打乱也按日期升序`() {
    val buckets = UsageTrend.of(listOf(day("2026-11-29"), day("2026-11-27")), UsageTrendGrain.Day)
    assertEquals(listOf("11-27", "11-29"), buckets.map { it.label })
  }

  @Test
  fun `周粒度 - 同周合并,跨周拆开,周从周一起算`() {
    // 2026-11-23 是周一;11-29 是周日;11-30 属于下一周
    val buckets = UsageTrend.of(
      listOf(day("2026-11-23"), day("2026-11-25"), day("2026-11-30")),
      UsageTrendGrain.Week
    )
    assertEquals(2, buckets.size)
    assertEquals(2_000, buckets[0].promptTokens)
    assertEquals(1_000, buckets[1].promptTokens)
    assertEquals(UsageBuckets.weekStart(UsageDays.civilDayIndex("2026-11-23")!!), buckets[0].startDay)
    assertEquals(buckets[0].startDay + 6, buckets[0].endDay)
  }

  @Test
  fun `周标签使用周一即使范围内没有周一并跨年`() {
    val buckets = UsageTrend.of(listOf(day("2024-01-07"), day("2024-01-02"), day("2023-12-31")), UsageTrendGrain.Week)
    assertEquals(listOf("2023-12-25", "2024-01-01"), buckets.map { it.fullLabel })
    assertEquals(listOf("12-25", "01-01"), buckets.map { it.label })
    assertEquals(buckets.map { it.startDay }, buckets.map { UsageDays.civilDayIndex(it.fullLabel) })
    assertEquals(listOf(1L, 2L), buckets.map { it.requests })
  }

  @Test
  fun `币种 - 跨天只加同币种,不同币种各留一行`() {
    val buckets = UsageTrend.of(
      listOf(
        day("2026-11-23", cny = "1.20", usd = "0.30"),
        day("2026-11-24", cny = "0.80", usd = "0.20"),
      ),
      UsageTrendGrain.Week
    )
    val bucket = buckets.single()
    assertEquals("2", Decimal.plain(bucket.amountOf("CNY")))
    assertEquals("0.5", Decimal.plain(bucket.amountOf("USD")))
    // 没有任何一个字段是「两种币相加」的结果
    assertEquals(2, bucket.byCurrency.size)
  }

  @Test
  fun `空与单点 - 空输入没有桶,单点可判定`() {
    assertTrue(UsageTrend.of(emptyList(), UsageTrendGrain.Day).isEmpty())
    assertTrue(UsageTrend.isSinglePoint(UsageTrend.of(listOf(day("2026-11-29")), UsageTrendGrain.Day)))
    assertFalse(UsageTrend.isSinglePoint(UsageTrend.of(listOf(day("2026-11-28"), day("2026-11-29")), UsageTrendGrain.Day)))
  }

  @Test
  fun `点数过多 - 日粒度超过阈值时建议按周聚合`() {
    assertFalse(UsageTrend.shouldUpsample(UsageTrend.WEEKLY_THRESHOLD, UsageTrendGrain.Day))
    assertTrue(UsageTrend.shouldUpsample(UsageTrend.WEEKLY_THRESHOLD + 1, UsageTrendGrain.Day))
    // 用户已经选了周粒度就没什么可升的
    assertFalse(UsageTrend.shouldUpsample(100, UsageTrendGrain.Week))
  }

  @Test
  fun `币种列表 - 去重后稳定排序`() {
    val buckets = UsageTrend.of(
      listOf(day("2026-11-28", usd = "0.1", cny = "1"), day("2026-11-29", usd = "0.2")),
      UsageTrendGrain.Day
    )
    assertEquals(listOf("CNY", "USD"), UsageTrend.currencies(buckets))
  }
}
