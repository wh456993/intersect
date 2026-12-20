package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.UsageAggregator
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageDayPoint
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageSlice
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.UsageTotals
import com.reimei.intersect.data.UsageTrend
import com.reimei.intersect.data.UsageTrendGrain
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.MiniSegmented
import com.reimei.intersect.ui.usage.components.SegmentedControl
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageEmptyState
import com.reimei.intersect.ui.usage.components.UsageKeyValue
import com.reimei.intersect.ui.usage.components.UsageLegendRow
import com.reimei.intersect.ui.usage.components.UsageLineChart
import com.reimei.intersect.ui.usage.components.UsageRankEmpty
import com.reimei.intersect.ui.usage.components.UsageRankList
import com.reimei.intersect.ui.usage.components.UsageRankRow
import com.reimei.intersect.ui.usage.components.UsageSeries
import com.reimei.intersect.ui.usage.components.UsageSheetShell
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.modelRoleLabel
import com.reimei.intersect.ui.usage.components.rememberUsageData
import com.reimei.intersect.ui.usage.components.usageCategoryColors
import java.math.BigDecimal

/** 角色卡详情:同区间、同角色 id 的四个切片 + 合计 + 未计量条数。 */
internal data class UsageCharacterDetail(
  val totals: UsageTotals,
  val unmetered: Long,
  val models: List<UsageSlice>,
  val configs: List<UsageSlice>,
  val modelRoles: List<UsageSlice>,
  val days: List<UsageDayPoint>,
)

internal fun loadCharacterDetail(context: Context, range: UsageRange, characterId: String): UsageCharacterDetail {
  val filter = UsageSliceFilter(characterId = characterId)
  // 合计也需要「带过滤」的版本:阶段 3 的 totals() 不收过滤条件,这里复用它的聚合函数
  val rows = UsageAnalytics.aggregate(
    context,
    UsageDimensionV3.Currency,
    range,
    mergeKey = true,
    filter = filter,
  )
  return UsageCharacterDetail(
    totals = UsageAggregator.totals(rows),
    unmetered = UsageAnalytics.unmeteredByDimension(context, UsageDimensionV3.Character, range)[characterId] ?: 0L,
    models = UsageAnalytics.slices(context, UsageDimensionV3.Model, range, filter),
    configs = UsageAnalytics.slices(context, UsageDimensionV3.ApiConfig, range, filter),
    modelRoles = UsageAnalytics.slices(context, UsageDimensionV3.ModelRole, range, filter),
    days = UsagePoints.days(UsageAnalytics.slices(context, UsageDimensionV3.Day, range, filter)),
  )
}

/**
 * 角色卡 Tab:按角色 id 切片,点一行开详情面板。
 *
 * 空 id 单独一行「未知角色(历史数据)」:阶段 1/2 的流水没有角色维度,
 * 把它们归到某个角色名下就是编造数据。
 */
@Composable
internal fun UsageCharacterTab(
  state: UsageUiState,
  cache: UsageCache,
  characterName: (String) -> String,
  onRankMode: (UsageRankMode) -> Unit,
  onValueSort: (UsageValueSort) -> Unit,
  apiConfigName: (String) -> String,
  onOpen: (String) -> Unit,
  onCloseDetail: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Character), cache) {
    UsageAnalytics.slices(context, UsageDimensionV3.Character, range)
  }

  Column(modifier.fillMaxWidth()) {
    Row2 {
      SegmentedControl(
        options = UsageRankMode.entries.map { it.label },
        selectedIndex = state.rankMode.ordinal,
        onSelect = { onRankMode(UsageRankMode.entries[it]) },
        modifier = Modifier.weight(1f),
      )
      MiniSegmented(
        options = UsageValueSort.entries.map { it.label },
        selectedIndex = state.valueSort.ordinal,
        onSelect = { onValueSort(UsageValueSort.entries[it]) },
      )
    }
    if (data.loading) {
      UsageEmptyState(loading = true)
      return@Column
    }
    if (data.error != null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@Column
    }
    val slices = data.value.orEmpty()
    if (slices.isEmpty()) {
      UsageEmptyState(loading = false, title = "这段时间没有角色卡用量")
      return@Column
    }
    // 明确固定一个币种作为排序口径,不比较不同币种的数值。
    val currency = widestCurrency(slices)
    val sorted = sortSlices(slices, state.rankMode, state.valueSort, currency)
    val maxCost = currency?.let { c -> slices.mapNotNull { it.estimatedByCurrency[c] }.maxOrNull() }
    UsageCard {
      CardTitle("角色卡用量")
      Text(
        "共 ${sorted.size} 个角色 · 点一行看详情",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      Spacer(Modifier.height(4.dp))
      UsageRankList(
        rows = sorted.map { slice ->
          UsageRankRow(
            key = slice.key,
            name = characterDisplayName(slice.key, characterName),
            tokens = slice.totalTokens,
            amountLines = amountsOf(slice.estimatedByCurrency) +
              if (state.rankMode == UsageRankMode.Cost && (currency == null || currency !in slice.estimatedByCurrency)) listOf("该币种金额未知") else emptyList(),
            barFraction = if (state.rankMode == UsageRankMode.Cost) costBarFraction(currency?.let { slice.estimatedByCurrency[it] }, maxCost) else null,
            unestimated = slice.unestimatedRequests,
            unknownPricing = slice.unknownPricingRequests,
          )
        },
        maxValue = sorted.maxOf { it.totalTokens },
        onClick = { key -> onOpen(key) },
      )
      if (currency != null) {
        Text(
          // 逐个片段先翻再拼:整串是运行时拼出来的,规则表认不出来
          t(
            "排序按 {0},不跨币种相加",
            if (state.rankMode == UsageRankMode.Cost) t("单币种金额({0})", currency) else "Token",
          ),
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      } else if (state.rankMode == UsageRankMode.Cost) {
        Text("没有已估算金额,费用排行未知", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      }
    }
  }

  if (state.characterKey != null) {
    UsageCharacterDetailSheet(
      state = state,
      cache = cache,
      characterName = characterName,
      apiConfigName = apiConfigName,
      onDismiss = onCloseDetail,
    )
  }
}

/** 角色卡详情面板(底部)。 */
@Composable
internal fun UsageCharacterDetailSheet(
  state: UsageUiState,
  cache: UsageCache,
  characterName: (String) -> String,
  apiConfigName: (String) -> String,
  onDismiss: () -> Unit,
) {
  val key = state.characterKey ?: return
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Character, "detail"), cache) {
    loadCharacterDetail(context, range, key)
  }
  val colors = usageCategoryColors()
  UsageSheetShell(
    title = characterDisplayName(key, characterName),
    subtitle = "${range.label} · 与列表同一范围",
    onDismiss = onDismiss,
  ) {
    if (data.loading) {
      UsageEmptyState(loading = true)
      return@UsageSheetShell
    }
    if (data.error != null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@UsageSheetShell
    }
    val detail = data.value ?: return@UsageSheetShell
    Column(Modifier.fillMaxWidth()) {
      UsageKeyValue("总 Token", UsageFmt.tokens(detail.totals.totalTokens), highlight = true)
      UsageKeyValue("请求数", detail.totals.requests.toString())
      val amounts = amountsOf(detail.totals.byCurrency)
      UsageKeyValue("估算费用", if (amounts.isEmpty()) "未估算" else amounts.joinToString(" · "))
      if (detail.totals.unestimatedRequests > 0L) {
        UsageKeyValue("未估算", "${detail.totals.unestimatedRequests} 条")
      }
      if (detail.unmetered > 0L) {
        UsageKeyValue("未计量", "${detail.unmetered} 条")
      }
      Spacer(Modifier.height(6.dp))
      Text("输入 / 输出构成", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
      val (cached, uncached, output) = UsageFmt.tokenComposition(detail.totals.promptTokens, detail.totals.cachedTokens, detail.totals.completionTokens)
      UsageLegendRow(colors.cached, "缓存命中", UsageFmt.tokens(cached))
      UsageLegendRow(colors.uncached, "输入(未缓存)", UsageFmt.tokens(uncached))
      UsageLegendRow(colors.output, "输出", UsageFmt.tokens(output))

      if (detail.days.size >= 2) {
        Spacer(Modifier.height(8.dp))
        Text("使用趋势", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
        val grain = if (UsageTrend.shouldUpsample(detail.days.size, UsageTrendGrain.Day)) {
          UsageTrendGrain.Week
        } else {
          UsageTrendGrain.Day
        }
        val buckets = remember(detail.days, grain) { UsageTrend.of(detail.days, grain) }
        UsageLineChart(
          series = listOf(
            UsageSeries("输入", buckets.map { it.promptTokens.toFloat() }, colors.uncached),
            UsageSeries("输出", buckets.map { it.completionTokens.toFloat() }, colors.output),
          ),
          yLabels = UsageFmt.axis(buckets.maxOf { maxOf(it.promptTokens, it.completionTokens) }),
          xLabels = buckets.map { it.label },
          height = 96.dp,
        )
      }

      Spacer(Modifier.height(8.dp))
      Text("模型排行", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
      if (detail.models.isEmpty()) {
        UsageRankEmpty()
      } else {
        UsageRankList(
          rows = detail.models.map { slice ->
            UsageRankRow(
              key = slice.key,
              name = ModelNames.display(slice.key),
              tokens = slice.totalTokens,
              amountLines = amountsOf(slice.estimatedByCurrency),
              unestimated = slice.unestimatedRequests,
            )
          },
          maxValue = detail.models.maxOf { it.totalTokens },
        )
      }

      Spacer(Modifier.height(8.dp))
      Text("API 配置分布", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
      if (detail.configs.isEmpty()) {
        UsageRankEmpty()
      } else {
        UsageRankList(
          rows = detail.configs.map { slice ->
            UsageRankRow(
              key = slice.key,
              name = apiConfigName(slice.key),
              tokens = slice.totalTokens,
              amountLines = amountsOf(slice.estimatedByCurrency),
            )
          },
          maxValue = detail.configs.maxOf { it.totalTokens },
        )
      }

      if (detail.modelRoles.size > 1) {
        Spacer(Modifier.height(8.dp))
        Text("模型角色分布", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
        UsageRankList(
          rows = detail.modelRoles.map { slice ->
            UsageRankRow(
              key = slice.key,
              name = modelRoleLabel(slice.key),
              tokens = slice.totalTokens,
            )
          },
          maxValue = detail.modelRoles.maxOf { it.totalTokens },
        )
      }
    }
  }
}

/* ------------------------------ 排序公用 ------------------------------ */

internal fun costBarFraction(amount: BigDecimal?, max: BigDecimal?): Float =
  if (amount == null || max == null || max.signum() <= 0) 0f
  else amount.divide(max, java.math.MathContext.DECIMAL64).toFloat().coerceIn(0f, 1f)

internal fun sortSlices(
  slices: List<UsageSlice>,
  mode: UsageRankMode,
  order: UsageValueSort,
  currency: String? = widestCurrency(slices),
): List<UsageSlice> = slices.sortedWith { a, b ->
  val av = if (mode == UsageRankMode.Cost) currency?.let { a.estimatedByCurrency[it] } else BigDecimal.valueOf(a.totalTokens)
  val bv = if (mode == UsageRankMode.Cost) currency?.let { b.estimatedByCurrency[it] } else BigDecimal.valueOf(b.totalTokens)
  // 缺失不是零,无论方向始终放在已知金额之后。
  when {
    av == null && bv != null -> 1
    av != null && bv == null -> -1
    else -> {
      val comparison = if (av != null && bv != null) av.compareTo(bv) else 0
      (if (order == UsageValueSort.Desc) -comparison else comparison).takeIf { it != 0 } ?: a.key.compareTo(b.key)
    }
  }
}

/** 默认按币种代码排序选第一个,并在 UI 标明。 */
internal fun widestCurrency(slices: List<UsageSlice>): String? =
  slices.flatMap { it.estimatedByCurrency.keys }.distinct().sorted().firstOrNull()

/** 两列并排的小行:口径切换 + 排序方向。 */
@Composable
private fun Row2(content: @Composable RowScope.() -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(bottom = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
  )
}
