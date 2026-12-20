package com.reimei.intersect.ui.usage

import com.reimei.intersect.data.UsageDays
import com.reimei.intersect.data.UsageDayPoint
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageRecordSort
import com.reimei.intersect.data.UsageSlice
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.UsageTrendGrain

/** 五个页签(决策 1:总览 / 角色卡 / API / 趋势 / 明细)。 */
internal enum class UsageTab(val label: String) {
  Overview("总览"),
  Character("角色卡"),
  Api("API"),
  Trend("趋势"),
  Detail("明细"),
}

/**
 * 页面内的路由。P4-B 只加实现、不改容器。
 *
 * [Price] 在 P4-A 就是一个空壳(见 `UsagePriceHost`),入口参数为 null 时连按钮都不渲染。
 */
internal enum class UsageRoute { Tabs, Settings, Price }

/** 排行 / 列表按什么排序。 */
internal enum class UsageRankMode(val label: String) {
  Tokens("Token"),
  Cost("费用"),
}

/** 排行的维度(总览的「消耗排行」用)。 */
internal enum class UsageRankDimension(val label: String) {
  Character("角色卡"),
  Model("模型"),
}

/** 排序方向:默认高→低。 */
internal enum class UsageValueSort(val label: String) {
  Desc("高→低"),
  Asc("低→高"),
}

/**
 * 明细页的两个分段(决策 4)。
 *
 * 两个分段**不是同一张表的两种排序**:已计量读流水表(有 token、有钱),
 * 未计量读未计量事件表(没有 token、没有钱)。合成一个列表就等于把
 * 「没测到」伪装成「测得 0」。
 */
internal enum class UsageDetailSegment(val label: String) {
  Metered("已计量"),
  Unmetered("未计量"),
}

/** 趋势 / 折线图看哪个指标。费用永远只按单一币种看(决策 2:不换算)。 */
internal enum class UsageTrendMetric(val label: String) {
  Tokens("Token"),
  Cost("费用"),
}

/**
 * 容器的全部页面状态。5 个 Tab 只读它、通过回调改它。
 *
 * 筛选(时间范围、明细过滤、各 Tab 的选中项)都放在这里,所以切 Tab / 开详情
 * 再返回时筛选不会丢(规范 10.6)。
 */
internal data class UsageUiState(
  val tab: UsageTab = UsageTab.Overview,
  val range: UsageRange = UsageRange.thisMonth(),
  val rankMode: UsageRankMode = UsageRankMode.Tokens,
  val rankDimension: UsageRankDimension = UsageRankDimension.Character,
  val valueSort: UsageValueSort = UsageValueSort.Desc,
  val segment: UsageDetailSegment = UsageDetailSegment.Metered,
  val filter: UsageSliceFilter = UsageSliceFilter(),
  /** 设置面板 / 价格面板写过数据后 +1,用来让所有 Tab 重查。 */
  val refresh: Int = 0,
  /* ---- 各 Tab 的子选择(切 Tab 不丢)---- */
  /** 角色卡 Tab 选中的角色 id(空串 = 「未知角色(历史数据)」那一行)。 */
  val characterKey: String? = null,
  /** API Tab 一层选中的服务商 id(库里存的是 host)。 */
  val providerKey: String? = null,
  /** API Tab 二层选中的 API 配置 id。 */
  val apiConfigKey: String? = null,
  /** 趋势 Tab 的横轴粒度。 */
  val trendGrain: UsageTrendGrain = UsageTrendGrain.Day,
  /** 趋势 Tab / 折线看的指标。 */
  val trendMetric: UsageTrendMetric = UsageTrendMetric.Tokens,
  /** 费用折线选中的币种;null = 取数据里出现的第一种。 */
  val trendCurrency: String? = null,
  /** 明细排序。 */
  val sort: UsageRecordSort = UsageRecordSort.Time,
  /** 明细已加载的页数(切 Tab 回来不回到第一页)。 */
  val detailPages: Int = 1,
  /** 顶部一次性提示(导出完成 / 价格已保存 / 重算了多少条)。 */
  val notice: String? = null,
) {
  /**
   * 全部会改变查询结果的输入折成一个字符串,既是缓存键也是 `LaunchedEffect` 的 key。
   *
   * 刻意把「只看显示方式」的字段(rankMode / valueSort / trendMetric / notice)排除在外:
   * 换个排序方向不该让整页重新查库。
   */
  fun queryKey(tab: UsageTab, suffix: String = ""): String = buildString {
    append(tab.name).append('|')
    append(range.fromMs).append('-').append(range.toMs).append('|')
    append(characterKey).append('|').append(providerKey).append('|').append(apiConfigKey).append('|')
    append(filter.characterId).append(',').append(filter.providerId).append(',')
    append(filter.apiConfigId).append(',').append(filter.model).append(',').append(filter.modelRole).append('|')
    append(sort.name).append('|').append(segment.name).append('|')
    append(detailPages).append('|').append(refresh)
    if (suffix.isNotEmpty()) append('|').append(suffix)
  }
}

/**
 * 已加载结果的内存缓存(纯 Kotlin,不碰 Compose,可在 JVM 单测里钉住键规则)。
 *
 * 键 = 页签 + 区间 + 子筛选 + 刷新计数。区间或刷新计数一变,键就不一样了,
 * 旧值自然取不到;`clear()` 只是把内存早一点还回去,不是正确性的依赖。
 */
internal class UsageCache {

  private val entries = mutableMapOf<String, Any>()

  fun key(tab: UsageTab, range: UsageRange, suffix: String = "", refresh: Int = 0): String =
    "${tab.name}|${range.fromMs}:${range.toMs}|$suffix|$refresh"

  @Suppress("UNCHECKED_CAST")
  fun <T> get(key: String): T? = entries[key] as T?

  fun put(key: String, value: Any) {
    entries[key] = value
  }

  fun clear() = entries.clear()

  val size: Int get() = entries.size
}

/** 图表数据与切片之间的换算(纯函数)。 */
internal object UsagePoints {

  /** 日期维度的切片 → 折线 / 柱状图的点。解析不出日期的行直接跳过(理论上不会出现)。 */
  fun days(slices: List<UsageSlice>): List<UsageDayPoint> = slices.mapNotNull { slice ->
    val dayIndex = UsageDays.civilDayIndex(slice.key) ?: return@mapNotNull null
    UsageDayPoint(
      day = slice.key,
      dayIndex = dayIndex,
      promptTokens = slice.promptTokens,
      cachedTokens = slice.cachedTokens,
      completionTokens = slice.completionTokens,
      requests = slice.requests,
      byCurrency = slice.estimatedByCurrency,
    )
  }.sortedBy { it.dayIndex }
}
