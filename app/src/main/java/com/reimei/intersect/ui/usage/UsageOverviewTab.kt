package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.UsageActivity
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageDayPoint
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageSlice
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.UsageBuckets
import com.reimei.intersect.data.UsageDays
import com.reimei.intersect.data.UsageTotals
import com.reimei.intersect.data.UsageTrend
import com.reimei.intersect.data.UsageTrendGrain
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.InfoChip
import com.reimei.intersect.ui.usage.components.MiniSegmented
import com.reimei.intersect.ui.usage.components.RowDivider
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageCategoryColors
import com.reimei.intersect.ui.usage.components.UsageEmptyState
import com.reimei.intersect.ui.usage.components.UsageLegendRow
import com.reimei.intersect.ui.usage.components.UsageLineChart
import com.reimei.intersect.ui.usage.components.UsagePieChart
import com.reimei.intersect.ui.usage.components.UsagePieSlice
import com.reimei.intersect.ui.usage.components.UsageRankEmpty
import com.reimei.intersect.ui.usage.components.UsageRankList
import com.reimei.intersect.ui.usage.components.UsageRankRow
import com.reimei.intersect.ui.usage.components.UsageSeries
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.rememberUsageData
import com.reimei.intersect.ui.usage.components.usageCategoryColors
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 总览一次要的全部数据:合计 / 每日 / 角色卡 / 模型 / 页尾三卡。 */
internal data class UsageOverviewData(
  val totals: UsageTotals,
  val days: List<UsageDayPoint>,
  val characters: List<UsageSlice>,
  val models: List<UsageSlice>,
  val modelDays: Map<String, List<UsageDayPoint>>,
  val activity: UsageActivity,
)

internal fun loadOverview(context: Context, range: UsageRange): UsageOverviewData = UsageOverviewData(
  totals = UsageAnalytics.totals(context, range),
  days = UsagePoints.days(UsageAnalytics.slices(context, UsageDimensionV3.Day, range)),
  characters = UsageAnalytics.slices(context, UsageDimensionV3.Character, range),
  models = UsageAnalytics.slices(context, UsageDimensionV3.Model, range),
  modelDays = UsageAnalytics.modelDays(context, range),
  // 页尾三张卡只要「连续天数 / 采样 / 活跃天」,不值得为它跑整份 UsageSnapshot
  activity = UsageActivity.load(context, range),
)

/**
 * 总览 Tab。
 *
 * 顺序按「先看总量、再看构成、再看排行、最后看辅助信息」排:页尾那三张旧卡片
 * (连续天数 / 活跃记录 / 前台采样)按决策 3 保留,但视觉权重压到最低。
 */
@Composable
internal fun UsageOverviewTab(
  state: UsageUiState,
  cache: UsageCache,
  characterName: (String) -> String,
  onRankDimension: (UsageRankDimension) -> Unit,
  onDrill: (UsageDimensionV3, String) -> Unit,
  onResetRange: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Overview), cache) { loadOverview(context, range) }
  val colors = usageCategoryColors()

  Column(modifier.fillMaxWidth()) {
    if (data.loading) {
      UsageEmptyState(loading = true)
      return@Column
    }
    if (data.error != null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@Column
    }
    val value = data.value
    if (value == null) {
      UsageEmptyState(loading = false, title = "读取失败")
      return@Column
    }
    val totals = value.totals
    // 页面标题已在顶部栏(「消费统计」),这里只留一行弱化的副标题
    Text(
      "全部用量概览",
      modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
      fontSize = UsageText.body,
      color = AppTheme.colors.textSecondary,
    )
    FeeCard(totals)
    RequestCards(totals)
    // 区块标题画在卡片外面(样板稿的写法):卡片里再放标题会多一层边框
    val grain = trendGrain(value.days)
    SectionHeader("Token 消耗趋势") {
      if (value.days.isNotEmpty()) InfoChip(if (grain == UsageTrendGrain.Week) "按周" else "按日")
    }
    TrendCard(days = value.days, modelDays = value.modelDays, colors = colors, grain = grain)
    SectionHeader("消耗构成")
    DonutCard(totals, colors)
    RankCard(
      dimension = state.rankDimension,
      onDimension = onRankDimension,
      characters = value.characters,
      models = value.models,
      characterName = characterName,
      onDrill = onDrill,
    )
    ActivityFooterCard(activity = value.activity)
  }
}

/* ------------------------------ 核心区 ------------------------------ */

/** 卡片外的小节标题:样板稿用弱化的大写小字分组,卡片里不再重复一层标题。 */
@Composable
private fun SectionHeader(title: String, trailing: @Composable () -> Unit = {}) {
  Row(
    Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = UsageText.meta,
      fontWeight = FontWeight.Medium,
      letterSpacing = 0.5.sp,
      color = AppTheme.colors.textSecondary,
    )
    trailing()
  }
}

/** 第一视觉焦点:分币种金额 + 一行「为什么不是每笔都有钱」的说明。 */
@Composable
private fun FeeCard(totals: UsageTotals) {
  UsageCard {
    Text("预估费用", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.height(3.dp))
    if (totals.byCurrency.isEmpty()) {
      // 一条金额都没有时不能写 0.00:那是「没算出来」,不是「花了 0 元」
      Text("未估算", fontSize = UsageText.body, color = AppTheme.colors.textSecondary)
    } else {
      totals.byCurrency.entries.sortedBy { it.key }.forEach { (currency, amount) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            UsageFmt.money(amount, currency),
            fontSize = UsageText.hero,
            fontWeight = FontWeight.Medium,
            color = AppTheme.colors.textPrimary,
          )
          Spacer(Modifier.width(6.dp))
          Text(currency, fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
        }
      }
      Text(
        "按原币种分开展示,不做汇率换算",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
    Spacer(Modifier.height(8.dp))
    RowDivider()
    Spacer(Modifier.height(6.dp))
    Text(overviewStatusLine(totals), fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
  }
}

/**
 * 「总 Token / 请求次数」两张独立小卡(样板稿把这两项从费用卡里拆了出来)。
 *
 * 没有已计量记录时写 `—` 而不是 `0`:零 Token 和「没有可统计的记录」是两件事,
 * 缺记录时给出说明行,不把未知当成实测零。
 */
@Composable
private fun RequestCards(totals: UsageTotals) {
  Row(
    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    StatCard(
      label = "总 Token",
      value = if (totals.requests <= 0L) "—" else UsageFmt.tokens(totals.totalTokens),
      hint = if (totals.requests <= 0L) "无可统计的 Token" else null,
      modifier = Modifier.weight(1f).fillMaxHeight(),
    )
    StatCard(
      label = "请求次数",
      value = totals.requests.toString(),
      hint = when {
        totals.unmeteredCount > 0L -> "另有 ${totals.unmeteredCount} 条未计量"
        totals.requests <= 0L -> "本区间无调用记录"
        else -> null
      },
      modifier = Modifier.weight(1f).fillMaxHeight(),
    )
  }
}

@Composable
private fun StatCard(label: String, value: String, hint: String?, modifier: Modifier = Modifier) {
  UsageCard(modifier) {
    Text(label, fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.height(4.dp))
    Text(
      value,
      fontSize = UsageText.big,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
      maxLines = 1,
    )
    if (hint != null) {
      Spacer(Modifier.height(2.dp))
      Text(hint, fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary, maxLines = 2)
    }
  }
}

/**
 * 费用卡下面那一行:区分「完全没有记录」「只有未计量请求」「有记录但都没估算出钱」
 * 三种情况,空数据时也占一行,卡片高度不会跳。
 */
internal fun overviewStatusLine(totals: UsageTotals): String {
  val weak = buildList {
    if (totals.unestimatedRequests > 0L) add("未估算 ${totals.unestimatedRequests} 条")
    if (totals.unknownPricingRequests > 0L) add("历史数据无价格 ${totals.unknownPricingRequests} 条")
    if (totals.unmeteredCount > 0L) add("未计量 ${totals.unmeteredCount} 条")
  }
  return weak.joinToString(" · ").ifEmpty {
    if (totals.requests <= 0L) "本区间没有调用记录" else "这些记录都已估算"
  }
}

/** 日/周粒度只看跨了多少天,与图表共用同一个判定。 */
internal fun trendGrain(days: List<UsageDayPoint>): UsageTrendGrain {
  val span = if (days.isEmpty()) 0L else days.maxOf { it.dayIndex } - days.minOf { it.dayIndex } + 1
  return if (span > UsageTrend.WEEKLY_THRESHOLD) UsageTrendGrain.Week else UsageTrendGrain.Day
}

/* ------------------------------ 趋势折线 ------------------------------ */

/** 各模型已记录 Token 趋势;所有序列共享连续的日或周横轴。 */
@Composable
private fun TrendCard(
  days: List<UsageDayPoint>,
  modelDays: Map<String, List<UsageDayPoint>>,
  colors: UsageCategoryColors,
  grain: UsageTrendGrain,
) {
  UsageCard {
    if (days.isEmpty() || modelDays.isEmpty()) {
      UsageLineChart(series = emptyList(), yLabels = listOf("0", "0", "0"))
      Spacer(Modifier.height(6.dp))
      Text("暂无趋势数据", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      return@UsageCard
    }
    val first = days.minOf { it.dayIndex }.let { if (grain == UsageTrendGrain.Week) UsageBuckets.weekStart(it) else it }
    val last = days.maxOf { it.dayIndex }.let { if (grain == UsageTrendGrain.Week) UsageBuckets.weekStart(it) else it }
    val step = if (grain == UsageTrendGrain.Week) 7L else 1L
    val axis = remember(first, last, step) { generateSequence(first) { (it + step).takeIf { next -> next <= last } }.toList() }
    val models = remember(modelDays, axis, grain) {
      modelDays.toSortedMap().map { (key, points) ->
        val byBucket = UsageTrend.of(points, grain).associateBy { it.startDay }
        key to axis.map { byBucket[it]?.totalTokens ?: 0L }
      }
    }
    val palette = listOf(colors.cached, colors.uncached, colors.output, AppTheme.colors.textPrimary, AppTheme.colors.textSecondary)
    var selected by remember(axis, modelDays) { mutableStateOf<Int?>(null) }
    val max = models.flatMap { it.second }.maxOrNull() ?: 0L
    UsageLineChart(
      series = models.mapIndexed { index, (key, values) -> UsageSeries(key, values.map { it.toFloat() }, palette[index % palette.size], index / palette.size) },
      yLabels = UsageFmt.axis(max),
      xLabels = axis.map { trendDate(it).takeLast(5) },
      selectedIndex = selected,
      onSelect = { selected = if (selected == it) null else it },
    )
    Spacer(Modifier.height(6.dp))
    selected?.let { index ->
      val start = axis[index]
      Text(if (grain == UsageTrendGrain.Week) "${trendDate(start)} – ${trendDate(start + 6)}" else trendDate(start), fontSize = UsageText.meta, color = AppTheme.colors.textPrimary)
    }
    models.forEachIndexed { index, (key, values) ->
      UsageLegendRow(palette[index % palette.size], if (key.isBlank()) "未知模型" else ModelNames.display(key), selected?.let { values[it].toString() } ?: UsageFmt.tokens(values.sum()), lineStyle = index / palette.size)
    }
    if (grain == UsageTrendGrain.Week) Text("周数据仅包含选中范围内的日期", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
    Text("仅显示已记录的模型 Token;未计量请求不计入", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
    Text("点一下图上的点可以看那一格的数值", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
  }
}

private fun trendDate(day: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
  timeZone = TimeZone.getTimeZone("UTC")
}.format(Date(day * UsageDays.MILLIS_PER_DAY))

/* ------------------------------ 环形图 ------------------------------ */

@Composable
private fun DonutCard(totals: UsageTotals, colors: UsageCategoryColors) {
  val (cached, uncached, output) = UsageFmt.tokenComposition(totals.promptTokens, totals.cachedTokens, totals.completionTokens)
  val total = cached + uncached + output
  var selected by remember(total) { mutableStateOf<Int?>(null) }
  val slices = listOf(
    UsagePieSlice("缓存命中", cached, colors.cached),
    UsagePieSlice("输入(未缓存)", uncached, colors.uncached),
    UsagePieSlice("输出", output, colors.output),
  )
  UsageCard {
    CardTitle("构成占比")
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      UsagePieChart(
        slices = slices,
        selectedIndex = selected,
        onSelect = { selected = if (selected == it) null else it },
        centerTitle = "总 Token",
        centerValue = UsageFmt.tokens(total),
      )
      Spacer(Modifier.width(14.dp))
      Column(Modifier.weight(1f)) {
        slices.forEachIndexed { index, slice ->
          UsageLegendRow(
            color = slice.color,
            label = slice.label + if (selected == index) " 已选" else "",
            value = UsageFmt.tokens(slice.value) + " · " + UsageFmt.percent(slice.value, total),
          )
        }
      }
    }
  }
}

/* ------------------------------ 排行 ------------------------------ */

@Composable
private fun RankCard(
  dimension: UsageRankDimension,
  onDimension: (UsageRankDimension) -> Unit,
  characters: List<UsageSlice>,
  models: List<UsageSlice>,
  characterName: (String) -> String,
  onDrill: (UsageDimensionV3, String) -> Unit,
) {
  val byCharacter = dimension == UsageRankDimension.Character
  val slices = if (byCharacter) characters else models
  UsageCard {
    CardTitle("消耗排行") {
      MiniSegmented(
        options = UsageRankDimension.entries.map { it.label },
        selectedIndex = dimension.ordinal,
        onSelect = { onDimension(UsageRankDimension.entries[it]) },
      )
    }
    Spacer(Modifier.height(4.dp))
    if (slices.isEmpty()) {
      UsageRankEmpty()
      return@UsageCard
    }
    val rows = slices.take(RANK_LIMIT).map { slice ->
      UsageRankRow(
        key = slice.key,
        name = if (byCharacter) {
          characterDisplayName(slice.key, characterName)
        } else {
          ModelNames.display(slice.key)
        },
        tokens = slice.totalTokens,
        amountLines = amountsOf(slice.estimatedByCurrency),
        unestimated = slice.unestimatedRequests,
        unknownPricing = slice.unknownPricingRequests,
      )
    }
    UsageRankList(
      rows = rows,
      maxValue = rows.maxOf { it.tokens },
      onClick = { key ->
        onDrill(if (byCharacter) UsageDimensionV3.Character else UsageDimensionV3.Model, key)
      },
    )
    if (slices.size > rows.size) {
      Text(
        "另有 ${slices.size - rows.size} 项未显示",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
  }
}

/* ------------------------------ 页尾旧卡片 ------------------------------ */

/**
 * 页尾三张卡:连续天数 / 活跃记录 / 前台采样时长。
 *
 * 决策 3 要求保留但降低视觉权重:小字、灰色、放在主体内容之后。
 * 这三张卡不含任何金额,也就不参与多币种口径。
 */
@Composable
private fun ActivityFooterCard(activity: UsageActivity) {
  UsageCard {
    CardTitle("使用习惯")
    Spacer(Modifier.height(8.dp))
    FooterRow("连续天数", "${activity.streak.current} 天") {
      if (activity.streak.longest > activity.streak.current) InfoChip("最长 ${activity.streak.longest} 天")
    }
    FooterRow("活跃天数", "${activity.activeDays} 天")
    FooterRow("前台采样时长", UsageFmt.duration(activity.foregroundDurationMs))
    if (activity.activeDayIndexes.size >= 2) {
      Spacer(Modifier.height(8.dp))
      RowDivider()
      Spacer(Modifier.height(8.dp))
      Text("活跃记录(累计活跃天数)", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      val days = activity.activeDayIndexes
      val series = remember(days) { days.mapIndexed { index, _ -> (index + 1).toFloat() } }
      val labels = remember(days) { days.map { dayIndexLabel(it) } }
      UsageLineChart(
        series = listOf(UsageSeries("累计活跃天数", series, AppTheme.colors.textSecondary)),
        yLabels = UsageFmt.axis(days.size.toLong()),
        xLabels = labels,
        height = 72.dp,
      )
    }
  }
}

@Composable
private fun FooterRow(label: String, value: String, trailing: @Composable () -> Unit = {}) {
  Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
    trailing()
    Text(value, fontSize = UsageText.meta, color = AppTheme.colors.textPrimary)
  }
}

/* ------------------------------ 公用 ------------------------------ */

/** 角色卡 id → 名字;空 id 归入「未知角色(历史数据)」,不假装它属于谁。 */
internal fun characterDisplayName(key: String, characterName: (String) -> String): String =
  if (key.isBlank()) "未知角色(历史数据)" else characterName(key).ifBlank { key }

/** 分币种金额行:一个币种一行,不加合计。 */
internal fun amountsOf(byCurrency: Map<String, BigDecimal>): List<String> =
  byCurrency.entries.sortedBy { it.key }.map { (currency, amount) -> UsageFmt.money(amount, currency) }

/** 金额说明(多币种时用 ` · ` 连起来,仍然不相加)。 */
internal fun moneyLine(byCurrency: Map<String, BigDecimal>): String =
  if (byCurrency.isEmpty()) "该区间没有金额(未估算)" else amountsOf(byCurrency).joinToString(" · ")

/** 天序号 → `MM-dd`(图表横轴用)。 */
internal fun dayIndexLabel(dayIndex: Long): String =
  SimpleDateFormat("MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    .format(Date(dayIndex * 86_400_000L))

private const val RANK_LIMIT = 8
