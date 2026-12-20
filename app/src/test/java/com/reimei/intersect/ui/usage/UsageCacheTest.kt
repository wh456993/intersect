package com.reimei.intersect.ui.usage

import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageRecordSort
import com.reimei.intersect.data.UsageSlice
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.UsageTrendGrain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 页面状态 → 查询缓存键,以及缓存本身的语义(P4-A 规范 §10.5)。
 *
 * 这些断言守的是一条**用户看得见**的规则:
 * - 会改变查询结果的东西(区间 / 子筛选 / 排序 / 分段 / 刷新计数)一变,就必须重查;
 * - 只改变显示方式的东西(排序方向 / 排行维度 / 趋势指标 / 一次性提示)一变,不许重查;
 * - 切 Tab 回来、从详情退回列表时命中缓存,不闪一次「正在统计」。
 *
 * 键里漏一个字段的后果不是报错,而是**旧数据被当成新数据**:换个区间还显示上一个区间的钱。
 */
class UsageCacheTest {

  private val month = UsageRange.thisMonth(now = 1_700_000_000_000L)
  private val week = UsageRange.thisWeek(now = 1_700_000_000_000L)

  @Test
  fun `缓存键 - 同一状态稳定且与区间绑定`() {
    val state = UsageUiState(range = month)
    assertEquals(state.queryKey(UsageTab.Overview), state.copy().queryKey(UsageTab.Overview))
    // 换区间就是另一份数据:键必须变,否则新区间会读到上一个区间的结果
    assertNotEquals(state.queryKey(UsageTab.Overview), state.copy(range = week).queryKey(UsageTab.Overview))
  }

  @Test
  fun `缓存键 - 换页签不串数据`() {
    val state = UsageUiState(range = month)
    assertEquals(
      UsageTab.entries.size,
      UsageTab.entries.map { state.queryKey(it) }.toSet().size,
    )
  }

  @Test
  fun `缓存键 - 刷新计数加一必须重查`() {
    val state = UsageUiState(range = month)
    assertNotEquals(
      state.queryKey(UsageTab.Overview),
      state.copy(refresh = state.refresh + 1).queryKey(UsageTab.Overview),
    )
  }

  @Test
  fun `缓存键 - 子筛选都参与`() {
    val base = UsageUiState(range = month, tab = UsageTab.Api)
    val key = base.queryKey(UsageTab.Api)
    val variants = listOf(
      base.copy(characterKey = "char-1"),
      base.copy(providerKey = "api.deepseek.com"),
      base.copy(apiConfigKey = "cfg-1"),
      base.copy(filter = UsageSliceFilter(model = "deepseek-chat")),
      base.copy(filter = UsageSliceFilter(modelRole = "memory")),
      base.copy(sort = UsageRecordSort.Tokens),
      base.copy(segment = UsageDetailSegment.Unmetered),
      base.copy(detailPages = 3),
    )
    variants.forEach { variant ->
      assertNotEquals(variant.toString(), key, variant.queryKey(UsageTab.Api))
    }
  }

  @Test
  fun `缓存键 - 只改显示的字段不重查`() {
    val base = UsageUiState(range = month, tab = UsageTab.Trend)
    val key = base.queryKey(UsageTab.Trend)
    // 换排序方向 / 排行维度 / 趋势指标 / 粒度 / 币种 / 提示条:都只是重绘,数据没变
    assertEquals(key, base.copy(rankMode = UsageRankMode.Cost).queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(rankDimension = UsageRankDimension.Model).queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(valueSort = UsageValueSort.Asc).queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(trendMetric = UsageTrendMetric.Cost).queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(trendGrain = UsageTrendGrain.Week).queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(trendCurrency = "USD").queryKey(UsageTab.Trend))
    assertEquals(key, base.copy(notice = "导出完成").queryKey(UsageTab.Trend))
  }

  @Test
  fun `缓存键 - 同一页签的第二个查询靠 suffix 区分`() {
    val state = UsageUiState(range = month, characterKey = "char-1")
    assertNotEquals(
      state.queryKey(UsageTab.Character),
      state.queryKey(UsageTab.Character, "detail"),
    )
  }

  @Test
  fun `缓存 - 存过就能取到,清空之后取不到`() {
    val cache = UsageCache()
    val key = UsageUiState(range = month).queryKey(UsageTab.Overview)
    assertNull(cache.get<List<String>>(key))
    cache.put(key, listOf("a"))
    assertEquals(listOf("a"), cache.get<List<String>>(key))
    assertEquals(1, cache.size)
    cache.clear()
    assertNull(cache.get<List<String>>(key))
    assertEquals(0, cache.size)
  }

  @Test
  fun `缓存 - 同一个键第二次进入不重查`() {
    val cache = UsageCache()
    var loads = 0

    // 模拟 rememberUsageData 的取数顺序:先看缓存,没有才查库
    fun enter(state: UsageUiState): List<String> {
      val key = state.queryKey(UsageTab.Overview)
      cache.get<List<String>>(key)?.let { return it }
      loads++
      val loaded = listOf("row-$loads")
      cache.put(key, loaded)
      return loaded
    }

    val state = UsageUiState(range = month)
    val first = enter(state)
    // 切到别的 Tab 再切回来:状态里只改了 tab,Overview 的键没变
    enter(state.copy(tab = UsageTab.Trend))
    enter(state)
    assertEquals("切回同一个页签不该再查库", 1, loads)
    assertSame(first, cache.get<List<String>>(state.queryKey(UsageTab.Overview)))
  }

  @Test
  fun `缓存 - 换区间查新的,旧区间结果还在`() {
    val cache = UsageCache()
    var loads = 0
    fun enter(range: UsageRange): String {
      val key = UsageUiState(range = range).queryKey(UsageTab.Overview)
      cache.get<String>(key)?.let { return it }
      loads++
      val loaded = "data-$loads"
      cache.put(key, loaded)
      return loaded
    }
    assertEquals("data-1", enter(month))
    assertEquals("data-2", enter(week))
    // 切回本月:命中缓存,不重查(区间切换是来回用的,不该每次都清)
    assertEquals("data-1", enter(month))
    assertEquals(2, loads)
    assertEquals(2, cache.size)
  }

  @Test
  fun `折线点 - 日期切片转成按天排序的点,解析不出的跳过`() {
    fun slice(day: String, prompt: Long) = UsageSlice(
      key = day,
      requests = 1,
      promptTokens = prompt,
      cachedTokens = 0,
      completionTokens = 0,
      estimatedByCurrency = mapOf("CNY" to BigDecimal("0.01")),
      unestimatedRequests = 0,
      unknownPricingRequests = 0,
    )

    val points = UsagePoints.days(listOf(slice("2024-03-02", 20), slice("不是日期", 99), slice("2024-03-01", 10)))
    assertEquals(listOf("2024-03-01", "2024-03-02"), points.map { it.day })
    assertEquals(listOf(10L, 20L), points.map { it.promptTokens })
    assertTrue("解析不出的日期不该变成 0 号点", points.none { it.dayIndex == 0L })
    assertEquals(setOf("CNY"), points.first().byCurrency.keys)
  }
}
