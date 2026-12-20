package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.Decimal
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 折线 / 柱状图上的一个点(阶段 4)。
 *
 * 与 v1 的 [DayUsage] 的区别只有一处,但很关键:金额**按币种分开**
 * ([byCurrency]),而不是一个折算后的 `cost: Double`。
 * 两个币种的图不能相加,所以类型上就不给单一总数。
 */
data class UsageDayPoint(
  /** 本地日历日 `yyyy-MM-dd`(与 SQL 里的 `strftime` 同口径)。 */
  val day: String,
  val dayIndex: Long,
  val promptTokens: Long,
  val cachedTokens: Long,
  val completionTokens: Long,
  val requests: Long,
  /** 币种 → 金额。只含**已估算**的流水;未估算的行没有金额,不在这里。 */
  val byCurrency: Map<String, BigDecimal> = emptyMap(),
) {
  val totalTokens: Long get() = promptTokens + completionTokens
}

/** 图表粒度。项目里原有 [UsagePeriod] 还带「累计」,阶段 4 的图只有日 / 周两种。 */
internal fun groupModelDays(rows: List<Pair<String, UsageDayPoint>>): Map<String, List<UsageDayPoint>> =
  rows.groupBy({ if (it.first.isBlank()) "" else it.first }, { it.second })
    .mapValues { (_, points) ->
      points.groupBy { it.dayIndex }.toSortedMap().values.map { sameDay ->
        val first = sameDay.first()
        first.copy(promptTokens = sameDay.sumOf { it.promptTokens }, cachedTokens = sameDay.sumOf { it.cachedTokens },
          completionTokens = sameDay.sumOf { it.completionTokens }, requests = sameDay.sumOf { it.requests })
      }
    }

enum class UsageTrendGrain(val label: String) {
  Day("每日"),
  Week("每周"),
}

/** 一个图表桶:一天或一周。[byCurrency] 同样分币种存放,桶之间可以相加但币种之间不行。 */
data class UsageTrendBucket(
  /** 横轴标签(MM-dd)。 */
  val label: String,
  /** 完整日期(日粒度是当天,周粒度是周一),详情面板里显示用。 */
  val fullLabel: String,
  val startDay: Long,
  val endDay: Long,
  val promptTokens: Long,
  val cachedTokens: Long,
  val completionTokens: Long,
  val requests: Long,
  val byCurrency: Map<String, BigDecimal> = emptyMap(),
) {
  val totalTokens: Long get() = promptTokens + completionTokens

  fun amountOf(currency: String): BigDecimal =
    byCurrency.entries.firstOrNull { it.key.equals(currency, ignoreCase = true) }?.value ?: Decimal.ZERO
}

/**
 * 把按天的聚合结果折成图表序列。
 *
 * 纯计算(不碰数据库),所以「币种不许混加」「周从周一起算」这类规则能在 JVM 单测里钉住 ——
 * SQL 只能在真机 / instrumented 测试里跑。
 */
object UsageTrend {

  /** 超过这个点数就不再逐日画:竖屏下十几个点之后曲线会挤成一片。 */
  const val WEEKLY_THRESHOLD = 10

  fun of(days: List<UsageDayPoint>, grain: UsageTrendGrain): List<UsageTrendBucket> =
    when (grain) {
      UsageTrendGrain.Day -> days.sortedBy { it.dayIndex }.map { day ->
        UsageTrendBucket(
          label = shortLabel(day.day),
          fullLabel = day.day,
          startDay = day.dayIndex,
          endDay = day.dayIndex,
          promptTokens = day.promptTokens,
          cachedTokens = day.cachedTokens,
          completionTokens = day.completionTokens,
          requests = day.requests,
          byCurrency = day.byCurrency,
        )
      }

      UsageTrendGrain.Week -> days
        .groupBy { UsageBuckets.weekStart(it.dayIndex) }
        .toSortedMap()
        .map { (weekStart, bucketDays) ->
          val sorted = bucketDays.sortedBy { it.dayIndex }
          val monday = civilDate(weekStart)
          UsageTrendBucket(
            label = shortLabel(monday),
            fullLabel = monday,
            startDay = weekStart,
            endDay = weekStart + 6,
            promptTokens = sorted.sumOf { it.promptTokens },
            cachedTokens = sorted.sumOf { it.cachedTokens },
            completionTokens = sorted.sumOf { it.completionTokens },
            requests = sorted.sumOf { it.requests },
            // 同一币种跨天相加;不同币种各留一行,绝不折算合并
            byCurrency = merge(sorted.map { it.byCurrency }),
          )
        }
    }

  /**
   * 是否该退化成周粒度。
   *
   * 用户显式选了「每周」就不用问;选「每日」但点数超过 [WEEKLY_THRESHOLD] 时自动按周聚合,
   * 理由是竖屏没有横向滚动的余地(规范 10.7)。
   */
  fun shouldUpsample(days: Int, grain: UsageTrendGrain): Boolean =
    grain == UsageTrendGrain.Day && days > WEEKLY_THRESHOLD

  /** 单点:只画摘要卡,不画曲线(规范 9.3)。 */
  fun isSinglePoint(buckets: List<UsageTrendBucket>): Boolean =
    buckets.size == 1 && buckets.first().totalTokens >= 0

  /** 可选币种(按出现顺序,稳定排序供下拉/分段用)。 */
  fun currencies(buckets: List<UsageTrendBucket>): List<String> =
    buckets.flatMap { it.byCurrency.keys }.distinct().sorted()

  private fun merge(maps: List<Map<String, BigDecimal>>): Map<String, BigDecimal> {
    val result = LinkedHashMap<String, BigDecimal>()
    maps.forEach { map ->
      map.forEach { (currency, amount) ->
        val key = currency.uppercase(java.util.Locale.US)
        result[key] = Decimal.add(result[key] ?: Decimal.ZERO, amount)
      }
    }
    return result
  }

  private fun civilDate(dayIndex: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
    timeZone = TimeZone.getTimeZone("UTC")
  }.format(Date(dayIndex * UsageDays.MILLIS_PER_DAY))

  private fun shortLabel(day: String): String = day.takeLast(5)
}
