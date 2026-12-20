package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.UnmeteredEvent
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageRecord
import com.reimei.intersect.data.UsageRecordSort
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.UsageUnmetered
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.MiniSegmented
import com.reimei.intersect.ui.usage.components.RowDivider
import com.reimei.intersect.ui.usage.components.SegmentedControl
import com.reimei.intersect.ui.usage.components.SheetButtonRow
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageChip
import com.reimei.intersect.ui.usage.components.UsageEmptyState
import com.reimei.intersect.ui.usage.components.UsageKeyValue
import com.reimei.intersect.ui.usage.components.UsageMeteredRecordItem
import com.reimei.intersect.ui.usage.components.UsageSheetShell
import com.reimei.intersect.ui.usage.components.UsageStatusChip
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.UsageUnmeteredRecordItem
import com.reimei.intersect.ui.usage.components.amountTextOf
import com.reimei.intersect.ui.usage.components.meteringStatusLabel
import com.reimei.intersect.ui.usage.components.modelRoleLabel
import com.reimei.intersect.ui.usage.components.pricingStatusLabel
import com.reimei.intersect.ui.usage.components.rememberUsageData
import com.reimei.intersect.ui.usage.components.requestStatusLabel
import com.reimei.intersect.ui.usage.components.statusKindOf
import com.reimei.intersect.ui.usage.components.unmeteredKindOf
import com.reimei.intersect.ui.usage.components.usageTimeText
import java.math.BigDecimal

/** 明细一页多少条。滚到底再翻一页,不做一次性全表加载。 */
internal const val DETAIL_PAGE_SIZE = 100

/** 已计量 / 未计量两个分段各自的数据。两者不是同一张表,所以分成两个字段。 */
internal data class UsageDetailData(
  val records: List<UsageRecord>,
  val unmetered: List<UnmeteredEvent>,
  val unmeteredCounts: Map<String, Long>,
)

internal fun loadDetailData(
  context: Context,
  range: UsageRange,
  segment: UsageDetailSegment,
  pages: Int,
  filter: UsageSliceFilter,
  sort: UsageRecordSort,
): UsageDetailData {
  val limit = pages.coerceAtLeast(1) * DETAIL_PAGE_SIZE
  return when (segment) {
    UsageDetailSegment.Metered -> UsageDetailData(
      records = UsageAnalytics.records(context, range, limit, 0, filter, sort),
      unmetered = emptyList(),
      unmeteredCounts = emptyMap(),
    )

    UsageDetailSegment.Unmetered -> UsageDetailData(
      records = emptyList(),
      unmetered = UsageUnmetered.page(context, range, limit, 0),
      unmeteredCounts = UsageUnmetered.counts(context, range),
    )
  }
}

/**
 * 明细 Tab:两个独立分段(已计量 / 未计量)。
 *
 * 「未计量」不是「费用为 0 的流水」,而是连 token 都没记下来的请求。合成一个列表
 * 就等于把「没测到」伪装成「测得 0」,所以它是独立分段、独立计数、不参与 Token 排序
 * 与 Token 汇总(决策 4)。
 */
@Composable
internal fun UsageDetailTab(
  state: UsageUiState,
  cache: UsageCache,
  characterName: (String) -> String,
  apiConfigName: (String) -> String,
  onSegment: (UsageDetailSegment) -> Unit,
  onSort: (UsageRecordSort) -> Unit,
  onFilter: (UsageSliceFilter) -> Unit,
  onMorePages: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Detail), cache) {
    loadDetailData(context, range, state.segment, state.detailPages, state.filter, state.sort)
  }
  var showFilter by remember { mutableStateOf(false) }
  var openRecord by remember { mutableStateOf<UsageRecord?>(null) }

  Column(modifier.fillMaxWidth()) {
    SegmentedControl(
      options = UsageDetailSegment.entries.map { it.label },
      selectedIndex = state.segment.ordinal,
      onSelect = { onSegment(UsageDetailSegment.entries[it]) },
    )
    Spacer(Modifier.height(6.dp))

    if (state.segment == UsageDetailSegment.Metered) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MiniSegmented(
          options = UsageRecordSort.entries.map { it.label },
          selectedIndex = state.sort.ordinal,
          onSelect = { onSort(UsageRecordSort.entries[it]) },
        )
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
          UsageChip(
            text = if (state.filter.isEmpty()) "筛选" else "筛选 ${state.filter.pairs().size}",
            active = !state.filter.isEmpty(),
            onClick = { showFilter = true },
          )
        }
      }
    } else {
      Text(
        "未计量 = 服务商没回 usage / 请求失败 / 已取消。它们没有 Token,不参与 Token 排序与合计",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
    Spacer(Modifier.height(6.dp))

    if (data.loading) {
      UsageEmptyState(loading = true)
      return@Column
    }
    val value = data.value
    if (value == null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@Column
    }

    when (state.segment) {
      UsageDetailSegment.Metered -> {
        if (value.records.isEmpty()) {
          UsageEmptyState(
            loading = false,
            title = if (state.filter.isEmpty()) "这段时间没有流水" else "没有符合筛选的流水",
            actionText = if (state.filter.isEmpty()) null else "清除筛选",
            onAction = { onFilter(UsageSliceFilter()) },
          )
        } else {
          UsageCard {
            CardTitle("请求明细") { Text("${value.records.size} 条", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary) }
            Spacer(Modifier.height(2.dp))
            value.records.forEachIndexed { index, record ->
              if (index > 0) RowDivider()
              UsageMeteredRecordItem(record = record, onClick = { openRecord = record })
            }
            if (value.records.size >= state.detailPages * DETAIL_PAGE_SIZE) {
              MoreRow(onClick = onMorePages)
            }
          }
        }
      }

      UsageDetailSegment.Unmetered -> {
        if (value.unmetered.isEmpty()) {
          UsageEmptyState(loading = false, title = "这段时间没有未计量事件")
        } else {
          UsageCard {
            CardTitle("未计量事件") {
              Text("${value.unmetered.size} 条", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
            }
            val summary = value.unmeteredCounts.entries.joinToString(" · ") { "${unmeteredKindOf(it.key).label} ${it.value}" }
            if (summary.isNotBlank()) {
              Text(summary, fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
            }
            Spacer(Modifier.height(2.dp))
            value.unmetered.forEachIndexed { index, event ->
              if (index > 0) RowDivider()
              UsageUnmeteredRecordItem(event)
            }
            if (value.unmetered.size >= state.detailPages * DETAIL_PAGE_SIZE) {
              MoreRow(onClick = onMorePages)
            }
          }
        }
      }
    }
  }

  if (showFilter) {
    UsageFilterSheet(
      current = state.filter,
      range = range,
      characterName = characterName,
      onDismiss = { showFilter = false },
      onApply = {
        showFilter = false
        onFilter(it)
      },
    )
  }

  openRecord?.let { record ->
    UsageRequestDetailSheet(
      record = record,
      characterName = characterName,
      apiConfigName = apiConfigName,
      onDismiss = { openRecord = null },
    )
  }
}

@Composable
private fun MoreRow(onClick: () -> Unit) {
  Text(
    "加载更多",
    Modifier
      .fillMaxWidth()
      .padding(top = 8.dp, bottom = 4.dp)
      .clickable(onClick = onClick),
    fontSize = UsageText.meta,
    color = AppTheme.colors.iconCurrent,
  )
}

/**
 * 筛选面板:服务商 / 模型 / 角色卡 / 模型角色。
 *
 * 可选项从当前区间的切片里现取(而不是「库里出现过的所有值」),这样不会给出一堆
 * 选了必然是空列表的选项。
 */
@Composable
private fun UsageFilterSheet(
  current: UsageSliceFilter,
  range: UsageRange,
  characterName: (String) -> String,
  onDismiss: () -> Unit,
  onApply: (UsageSliceFilter) -> Unit,
) {
  val context = LocalContext.current
  var draft by remember(current) { mutableStateOf(current) }
  val options = remember(range) {
    runCatching {
      mapOf(
        "provider" to UsageAnalytics.slices(context, UsageDimensionV3.Provider, range).map { it.key },
        "model" to UsageAnalytics.slices(context, UsageDimensionV3.Model, range).map { it.key },
        "character" to UsageAnalytics.slices(context, UsageDimensionV3.Character, range).map { it.key },
        "role" to UsageAnalytics.slices(context, UsageDimensionV3.ModelRole, range).map { it.key },
      )
    }.getOrDefault(emptyMap())
  }
  UsageSheetShell(title = "筛选明细", subtitle = range.label, onDismiss = onDismiss) {
    LazyColumn(Modifier.height(360.dp)) {
      item(key = "provider") {
        FilterSection(
          title = "服务商",
          values = options["provider"].orEmpty(),
          selected = draft.providerId,
          labelOf = { it },
          onPick = { draft = draft.copy(providerId = it) },
        )
      }
      item(key = "model") {
        FilterSection(
          title = "模型",
          values = options["model"].orEmpty(),
          selected = draft.model,
          labelOf = { ModelNames.display(it) },
          onPick = { draft = draft.copy(model = it) },
        )
      }
      item(key = "character") {
        FilterSection(
          title = "角色卡",
          values = options["character"].orEmpty(),
          selected = draft.characterId,
          labelOf = { characterDisplayName(it, characterName) },
          onPick = { draft = draft.copy(characterId = it) },
        )
      }
      item(key = "role") {
        FilterSection(
          title = "模型角色",
          values = options["role"].orEmpty(),
          selected = draft.modelRole,
          labelOf = { modelRoleLabel(it) },
          onPick = { draft = draft.copy(modelRole = it) },
        )
      }
    }
    Spacer(Modifier.height(10.dp))
    SheetButtonRow(
      cancelText = "清除",
      confirmText = "应用",
      onCancel = { onApply(UsageSliceFilter()) },
      onConfirm = { onApply(draft) },
    )
  }
}

@Composable
private fun FilterSection(
  title: String,
  values: List<String>,
  selected: String?,
  labelOf: (String) -> String,
  onPick: (String?) -> Unit,
) {
  Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
    Text(title, fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      UsageChip(text = "全部", active = selected == null, onClick = { onPick(null) })
      values.take(4).forEach { value ->
        UsageChip(
          text = labelOf(value).ifBlank { value },
          active = selected == value,
          onClick = { onPick(if (selected == value) null else value) },
        )
      }
    }
    if (values.isEmpty()) {
      Text(
        "这段时间没有可选项",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
  }
}

/**
 * 请求详情面板:原始结算 vs 现价重算并排。
 *
 * 原始结算永远是统计口径;重算只是「按现在的价格会是多少」的对照,
 * 没有重算过就整块不渲染(决策 2:保留两者的区分)。
 */
@Composable
private fun UsageRequestDetailSheet(
  record: UsageRecord,
  characterName: (String) -> String,
  apiConfigName: (String) -> String,
  onDismiss: () -> Unit,
) {
  val kind = statusKindOf(record.pricingStatus, record.meteringStatus)
  UsageSheetShell(
    title = ModelNames.display(record.model),
    subtitle = usageTimeText(record.timestamp),
    onDismiss = onDismiss,
  ) {
    Column(Modifier.fillMaxWidth()) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        UsageStatusChip(kind)
      }
      Spacer(Modifier.height(6.dp))
      UsageKeyValue("原始结算", amountTextOf(record), highlight = true)
      UsageKeyValue("币种", UsageFmt.currencyLabel(record.currency))
      if (record.recomputedAt > 0L) {
        UsageKeyValue(
          "现价重算",
          if (record.recomputedAmountText.isBlank()) {
            "重算也算不出来"
          } else {
            UsageFmt.money(Decimal.parse(record.recomputedAmountText) ?: BigDecimal.ZERO, record.recomputedCurrency)
          },
        )
        UsageKeyValue("重算时间", usageTimeText(record.recomputedAt))
        Text(
          "重算不修改原始结算结果",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
      Spacer(Modifier.height(6.dp))
      UsageKeyValue("输入", UsageFmt.tokens(record.promptTokens.toLong()))
      UsageKeyValue("缓存命中", UsageFmt.tokens(record.cachedTokens.toLong()))
      UsageKeyValue("缓存写入", UsageFmt.tokens(record.cacheWriteTokens.toLong()))
      UsageKeyValue("输出", UsageFmt.tokens(record.completionTokens.toLong()))
      UsageKeyValue("推理", UsageFmt.tokens(record.reasoningTokens.toLong()))
      UsageKeyValue("延迟", record.latencyMs?.let { "${it}ms" } ?: "未记录")
      UsageKeyValue("流式", if (record.isStream) "是" else "否")
      UsageKeyValue("请求结果", requestStatusLabel(record.status))
      UsageKeyValue("计量状态", meteringStatusLabel(record.meteringStatus))
      UsageKeyValue("计价状态", pricingStatusLabel(record.pricingStatus))
      UsageKeyValue("模型角色", modelRoleLabel(record.modelRole))
      UsageKeyValue("角色卡", characterDisplayName(record.characterId, characterName))
      UsageKeyValue("API 配置", apiConfigName(record.apiConfigId))
      if (record.priceRuleId.isNotBlank()) UsageKeyValue("价格规则", record.priceRuleId)
      if (record.pricePeriodLabel.isNotBlank()) UsageKeyValue("计费时段", record.pricePeriodLabel)
      if (record.pricingLocalTime.isNotBlank()) UsageKeyValue("计费本地时间", record.pricingLocalTime)
      if (record.pricePresetId.isNotBlank()) UsageKeyValue("官方预设", record.pricePresetId)
    }
  }
}
