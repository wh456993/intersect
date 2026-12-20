package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageDayPoint
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageTotals
import com.reimei.intersect.data.UsageTrend
import com.reimei.intersect.data.UsageTrendBucket
import com.reimei.intersect.data.UsageTrendGrain
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.InfoChip
import com.reimei.intersect.ui.usage.components.MiniSegmented
import com.reimei.intersect.ui.usage.components.SegmentedControl
import com.reimei.intersect.ui.usage.components.UsageBarChart
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageCategoryColors
import com.reimei.intersect.ui.usage.components.UsageChip
import com.reimei.intersect.ui.usage.components.UsageEmptyState
import com.reimei.intersect.ui.usage.components.UsageLegendRow
import com.reimei.intersect.ui.usage.components.UsageLineChart
import com.reimei.intersect.ui.usage.components.UsagePieChart
import com.reimei.intersect.ui.usage.components.UsagePieSlice
import com.reimei.intersect.ui.usage.components.UsageSeries
import com.reimei.intersect.ui.usage.components.UsageSinglePointCard
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.rememberUsageData
import com.reimei.intersect.ui.usage.components.usageCategoryColors
import java.math.BigDecimal

internal data class UsageTrendData(
  val totals: UsageTotals,
  val days: List<UsageDayPoint>,
)

internal fun loadTrendData(context: Context, range: UsageRange): UsageTrendData = UsageTrendData(
  totals = UsageAnalytics.totals(context, range),
  days = UsagePoints.days(UsageAnalytics.slices(context, UsageDimensionV3.Day, range)),
)

/**
 * 趋势 Tab:同一份按天切片,换粒度 / 换指标都只是内存重算,不重查库。
 *
 * 费用永远只画**一个币种**:一条线上混两种货币等于画了一条没有意义的线
 * (决策 2:不同币种不相加)。
 */
@Composable
internal fun UsageTrendTab(
  state: UsageUiState,
  cache: UsageCache,
  onGrain: (UsageTrendGrain) -> Unit,
  onMetric: (UsageTrendMetric) -> Unit,
  onCurrency: (String?) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Trend), cache) { loadTrendData(context, range) }
  val colors = usageCategoryColors()

  Column(modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SegmentedControl(
        options = UsageTrendMetric.entries.map { it.label },
        selectedIndex = state.trendMetric.ordinal,
        onSelect = { onMetric(UsageTrendMetric.entries[it]) },
        modifier = Modifier.weight(1f),
      )
      MiniSegmented(
        options = UsageTrendGrain.entries.map { it.label },
        selectedIndex = state.trendGrain.ordinal,
        onSelect = { onGrain(UsageTrendGrain.entries[it]) },
      )
    }
    Spacer(Modifier.height(2.dp))

    if (data.loading) {
      UsageEmptyState(loading = true)
      return@Column
    }
    if (data.error != null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@Column
    }
    val value = data.value
    if (value == null || value.days.isEmpty()) {
      UsageEmptyState(loading = false, title = "这段时间没有按天的记录")
      return@Column
    }

    // 用户选「每日」但点数太多时自动按周聚合:竖屏下几十个点会挤成一片(规范 10.7)
    val grain = if (UsageTrend.shouldUpsample(value.days.size, state.trendGrain)) {
      UsageTrendGrain.Week
    } else {
      state.trendGrain
    }
    val buckets = remember(value.days, grain) { UsageTrend.of(value.days, grain) }
    val currencies = remember(buckets) { UsageTrend.currencies(buckets) }
    val currency = state.trendCurrency?.takeIf { it in currencies } ?: currencies.firstOrNull()

    var selected by remember(buckets) { mutableStateOf<Int?>(null) }

    if (UsageTrend.isSinglePoint(buckets)) {
      val only = buckets.first()
      UsageSinglePointCard(
        label = only.fullLabel,
        value = when (state.trendMetric) {
          UsageTrendMetric.Tokens -> UsageFmt.tokens(only.totalTokens) + " Token"
          UsageTrendMetric.Cost -> moneyLine(only.byCurrency)
        },
        hint = "只有一格数据,不画曲线",
      )
    } else {
      UsageCard {
        CardTitle(if (state.trendMetric == UsageTrendMetric.Tokens) "Token 趋势" else "费用趋势") {
          if (grain != state.trendGrain) InfoChip("已按周聚合")
        }
        Spacer(Modifier.height(8.dp))
        if (state.trendMetric == UsageTrendMetric.Cost && currencies.isEmpty()) {
          Text("这段区间没有已估算的金额", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
        } else {
          if (state.trendMetric == UsageTrendMetric.Cost) {
            // 币种切换:一次只看一种,不做汇率折算
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              currencies.forEach { item ->
                UsageChip(text = item, active = item == currency, onClick = { onCurrency(item) })
              }
            }
            Spacer(Modifier.height(8.dp))
          }
          val series = chartSeries(state.trendMetric, buckets, currency, colors)
          UsageLineChart(
            series = series,
            yLabels = if (state.trendMetric == UsageTrendMetric.Tokens) {
              UsageFmt.axis(buckets.maxOf { maxOf(it.promptTokens, it.completionTokens) })
            } else {
              costAxis(buckets, currency)
            },
            xLabels = buckets.map { it.label },
            selectedIndex = selected,
            onSelect = { selected = if (selected == it) null else it },
          )
          Spacer(Modifier.height(6.dp))
          selected?.let { index ->
            buckets.getOrNull(index)?.let { bucket ->
              Text(bucket.fullLabel, fontSize = UsageText.meta, color = AppTheme.colors.textPrimary)
              Text(
                "输入 ${bucket.promptTokens} · 输出 ${bucket.completionTokens}",
                fontSize = UsageText.tiny,
                color = AppTheme.colors.textSecondary,
              )
              Text(moneyLine(bucket.byCurrency), fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
            }
          } ?: run {
            if (state.trendMetric == UsageTrendMetric.Cost && currency != null) {
              UsageLegendRow(
                colors.cached,
                "费用($currency)",
                UsageFmt.money(buckets.fold(BigDecimal.ZERO) { acc, b -> acc.add(b.amountOf(currency)) }, currency),
              )
            } else {
              UsageLegendRow(colors.uncached, "输入", UsageFmt.tokens(buckets.sumOf { it.promptTokens }))
              UsageLegendRow(colors.output, "输出", UsageFmt.tokens(buckets.sumOf { it.completionTokens }))
            }
            Text("点一下图上的点可以看那一格的数值", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
          }
        }
      }

      UsageCard {
        CardTitle(if (grain == UsageTrendGrain.Week) "每周柱状" else "每日柱状")
        Spacer(Modifier.height(8.dp))
        val barValues = buckets.map { valueOf(it, state.trendMetric, currency) }
        UsageBarChart(
          values = barValues,
          yLabels = if (state.trendMetric == UsageTrendMetric.Tokens) {
            UsageFmt.axis(buckets.maxOf { it.totalTokens }.toLong())
          } else {
            costAxis(buckets, currency)
          },
          labels = buckets.map { it.label },
          accent = colors.cached,
          selectedIndex = selected,
          onSelect = { selected = if (selected == it) null else it },
        )
        val picked = selected?.let { buckets.getOrNull(it) }
        Text(
          picked?.let { "${it.fullLabel}:${if (state.trendMetric == UsageTrendMetric.Tokens) "${it.totalTokens} Token" else valueTextOf(it, state.trendMetric, currency)}" }
            ?: "最高:${valueTextOf(buckets.maxByOrNull { exactValueOf(it, state.trendMetric, currency) } ?: buckets.first(), state.trendMetric, currency)}",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
    }

    TrendCompositionCard(value.totals, colors)
  }
}

/** 折线序列:Token 指标画输入 / 输出;费用指标只画一个币种。 */
@Composable
private fun chartSeries(
  metric: UsageTrendMetric,
  buckets: List<UsageTrendBucket>,
  currency: String?,
  colors: UsageCategoryColors,
): List<UsageSeries> = when (metric) {
  UsageTrendMetric.Tokens -> listOf(
    UsageSeries("输入", buckets.map { it.promptTokens.toFloat() }, colors.uncached),
    UsageSeries("输出", buckets.map { it.completionTokens.toFloat() }, colors.output),
  )

  UsageTrendMetric.Cost -> listOf(
    UsageSeries(
      "费用(${currency ?: "—"})",
      buckets.map { it.amountOf(currency ?: "").toFloat() },
      colors.cached,
    ),
  )
}

/** 费用纵轴:按当前币种的最大值取三档。 */
@Composable
private fun costAxis(buckets: List<UsageTrendBucket>, currency: String?): List<String> {
  if (currency == null) return listOf("", "", "0")
  val max = buckets.fold(BigDecimal.ZERO) { acc, bucket -> acc.max(bucket.amountOf(currency)) }
  return listOf(
    UsageFmt.moneyAxis(max, currency),
    UsageFmt.moneyAxis(max.divide(BigDecimal(2)), currency),
    UsageFmt.moneyAxis(BigDecimal.ZERO, currency),
  )
}

private fun valueOf(bucket: UsageTrendBucket, metric: UsageTrendMetric, currency: String?): Float =
  when (metric) {
    UsageTrendMetric.Tokens -> bucket.totalTokens.toFloat()
    UsageTrendMetric.Cost -> currency?.let { bucket.amountOf(it).toFloat() } ?: 0f
  }

private fun exactValueOf(bucket: UsageTrendBucket, metric: UsageTrendMetric, currency: String?): BigDecimal =
  when (metric) {
    UsageTrendMetric.Tokens -> BigDecimal.valueOf(bucket.totalTokens)
    UsageTrendMetric.Cost -> currency?.let { bucket.amountOf(it) } ?: BigDecimal.ZERO
  }

private fun valueTextOf(bucket: UsageTrendBucket, metric: UsageTrendMetric, currency: String?): String =
  when (metric) {
    UsageTrendMetric.Tokens -> UsageFmt.tokens(bucket.totalTokens) + " Token"
    UsageTrendMetric.Cost -> currency?.let { UsageFmt.money(bucket.amountOf(it), it) } ?: "未估算"
  }

@Composable
private fun TrendCompositionCard(totals: UsageTotals, colors: UsageCategoryColors) {
  val (cached, uncached, output) = UsageFmt.tokenComposition(totals.promptTokens, totals.cachedTokens, totals.completionTokens)
  val total = cached + uncached + output
  if (total <= 0L) return
  val slices = listOf(
    UsagePieSlice("缓存命中", cached, colors.cached),
    UsagePieSlice("输入(未缓存)", uncached, colors.uncached),
    UsagePieSlice("输出", output, colors.output),
  )
  UsageCard {
    CardTitle("区间构成")
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      UsagePieChart(
        slices = slices,
        centerTitle = "总 Token",
        centerValue = UsageFmt.tokens(total),
      )
      Spacer(Modifier.width(14.dp))
      Column(Modifier.weight(1f)) {
        slices.forEach { slice ->
          UsageLegendRow(
            color = slice.color,
            label = slice.label,
            value = UsageFmt.tokens(slice.value) + " · " + UsageFmt.percent(slice.value, total),
          )
        }
      }
    }
    val amounts = amountsOf(totals.byCurrency)
    Text(
      // 金额串是运行时拼出来的,模板走 {0};「 · 」分隔由各币种金额自己拼
      if (amounts.isEmpty()) {
        "估算费用:未估算"
      } else {
        t("估算费用:{0}", amounts.joinToString(" · "))
      },
      fontSize = UsageText.tiny,
      color = AppTheme.colors.textSecondary,
    )
  }
}
