package com.reimei.intersect.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.SettlementFilter
import com.reimei.intersect.data.SettlementRow
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleSource
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.InfoChip
import com.reimei.intersect.ui.usage.components.MiniSegmented
import com.reimei.intersect.ui.usage.components.SegmentedControl
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageKeyValue
import com.reimei.intersect.ui.usage.components.UsageStatusChip
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.modelRoleLabel
import com.reimei.intersect.ui.usage.components.pricingStatusLabel
import com.reimei.intersect.ui.usage.components.statusKindOf

/** 分段页签(与五个 Tab 同一视觉,只是选项不同)。 */
@Composable
internal fun UsagePriceSectionTabs(
  current: UsagePriceSection,
  onPick: (UsagePriceSection) -> Unit,
) {
  SegmentedControl(
    options = UsagePriceSection.entries.map { it.label },
    selectedIndex = UsagePriceSection.entries.indexOf(current),
    onSelect = { index -> onPick(UsagePriceSection.entries[index]) },
    modifier = Modifier.fillMaxWidth(),
  )
}

/** 小动作按钮(应用 / 复制 / 修改 / 恢复默认)。 */
@Composable
internal fun PriceActionChip(
  text: String,
  primary: Boolean = false,
  onClick: () -> Unit,
) {
  Text(
    text,
    Modifier
      .clip(RoundedCornerShape(50))
      .background(if (primary) AppTheme.colors.iconCurrent else AppTheme.colors.background)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 5.dp),
    fontSize = UsageText.tiny,
    color = if (primary) AppTheme.colors.listItem else AppTheme.colors.textPrimary,
    maxLines = 1,
  )
}

/** 预设状态胶囊:未应用 / 已应用 / 有新版本 / 已被你修改。 */
@Composable
private fun PresetStatusChip(status: UsagePresetStatus) {
  val (bg, fg) = when (status) {
    UsagePresetStatus.Applied -> AppTheme.colors.background to AppTheme.colors.textSecondary
    UsagePresetStatus.NotApplied -> AppTheme.colors.background to AppTheme.colors.textSecondary
    UsagePresetStatus.UpdateAvailable -> AppTheme.colors.systemBubble to AppTheme.colors.systemText
    UsagePresetStatus.UserModified -> AppTheme.colors.systemBubble to AppTheme.colors.badge
  }
  Text(
    status.label,
    Modifier
      .clip(RoundedCornerShape(50))
      .background(bg)
      .padding(horizontal = 7.dp, vertical = 2.dp),
    fontSize = 9.sp,
    color = fg,
    maxLines = 1,
  )
}

/**
 * 官方预设分区。
 *
 * 每份预设都带来源链接、核实日期、生效日期与版本 —— 任务书要求「展示价格来源」,
 * 而价格没有出处就等于编的。操作只有四个:应用 / 复制 / 修改 / 恢复默认,
 * 每个动作的实际语义(尤其「不覆盖用户配置」)由 [com.reimei.intersect.data.pricing.OfficialPresets] 决定。
 */
@Composable
internal fun UsagePresetSection(
  data: UsagePriceData,
  onApply: (UsagePresetItem) -> Unit,
  onCopy: (UsagePresetItem) -> Unit,
  onEdit: (UsagePresetItem) -> Unit,
  onReset: (UsagePresetItem) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    UsageCard {
      CardTitle("官方价格预设") { InfoChip("v${data.bundleVersion}") }
      Spacer(Modifier.height(4.dp))
      Text(
        "预设是只读参考:必须「应用」或「复制」后才会参与计价。官方更新不会覆盖你改过的规则。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      if (data.bundleUpdatedAt.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text("预设包更新日期 ${data.bundleUpdatedAt}", fontSize = UsageText.tiny, color = AppTheme.colors.more)
      }
    }
    if (data.presets.isEmpty()) {
      UsageCard {
        Text("没有可用的官方预设", fontSize = UsageText.body, color = AppTheme.colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
          "本地预设文件为空:不编造价格。你仍然可以在「我的规则」里手写单价。",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
      return@Column
    }
    data.presets.forEach { item -> PresetCard(item, onApply, onCopy, onEdit, onReset) }
  }
}

@Composable
private fun PresetCard(
  item: UsagePresetItem,
  onApply: (UsagePresetItem) -> Unit,
  onCopy: (UsagePresetItem) -> Unit,
  onEdit: (UsagePresetItem) -> Unit,
  onReset: (UsagePresetItem) -> Unit,
) {
  val preset = item.preset
  UsageCard {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(
          preset.displayName.ifBlank { preset.model },
          fontSize = UsageText.title,
          fontWeight = FontWeight.Medium,
          color = AppTheme.colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          "${preset.providerName.ifBlank { preset.providerId }} · ${preset.model}",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
      PresetStatusChip(item.status)
    }
    Spacer(Modifier.height(6.dp))
    UsageKeyValue("来源", preset.sourceUrl.ifBlank { "未提供出处" })
    UsageKeyValue("核实日期", preset.verifiedOn.ifBlank { "未标注" })
    UsageKeyValue("生效日期", preset.effectiveFromDate.ifBlank { "官方未公布" })
    UsageKeyValue("计价", "每 ${preset.unitTokens} token · ${preset.currency}")
    UsageKeyValue("默认档", PriceRateLine(preset.baseRate.input, preset.baseRate.cacheHit, preset.baseRate.output, preset.currency))
    if (preset.periods.isNotEmpty()) {
      UsageKeyValue("时段", item.windowText)
    }
    if (preset.note.isNotBlank()) {
      Spacer(Modifier.height(2.dp))
      Text(preset.note, fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
    }
    if (item.diff.hasChanges && item.status != UsagePresetStatus.NotApplied) {
      Spacer(Modifier.height(4.dp))
      Text("与本地配置的差异:", fontSize = UsageText.tiny, color = AppTheme.colors.textPrimary)
      item.diff.changes.forEach { line ->
        Text("· $line", fontSize = UsageText.tiny, color = AppTheme.colors.systemText)
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      PriceActionChip(
        text = when (item.status) {
          UsagePresetStatus.NotApplied -> "应用"
          UsagePresetStatus.UpdateAvailable -> "更新到 v${item.preset.version}"
          UsagePresetStatus.Applied -> "已是最新"
          UsagePresetStatus.UserModified -> "被改过"
        },
        primary = item.status == UsagePresetStatus.NotApplied || item.status == UsagePresetStatus.UpdateAvailable,
        onClick = { onApply(item) },
      )
      Spacer(Modifier.width(6.dp))
      PriceActionChip("复制为我的规则") { onCopy(item) }
      if (item.appliedRule != null) {
        Spacer(Modifier.width(6.dp))
        PriceActionChip("修改") { onEdit(item) }
        Spacer(Modifier.width(6.dp))
        PriceActionChip("恢复默认") { onReset(item) }
      }
    }
  }
}

/** 「输入 / 命中 / 输出」一行的紧凑文本(不含未命中,那一项在编辑器里才展开)。 */
private fun PriceRateLine(input: java.math.BigDecimal, cacheHit: java.math.BigDecimal, output: java.math.BigDecimal, currency: String): String =
  "输入 ${Decimal.plain(input)} / 命中 ${Decimal.plain(cacheHit)} / 输出 ${Decimal.plain(output)} $currency"

/**
 * 我的规则分区。
 *
 * 启停是独立的开关(不是删除):停用只是不参与匹配,数据留着随时能开回来。
 */
@Composable
internal fun UsageRuleSection(
  data: UsagePriceData,
  onCreate: () -> Unit,
  onEdit: (UsageRuleItem) -> Unit,
  onToggle: (UsageRuleItem, Boolean) -> Unit,
  onDelete: (UsageRuleItem) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    UsageCard {
      CardTitle("我的价格规则") { InfoChip("${data.rules.size} 条") }
      Spacer(Modifier.height(4.dp))
      Text(
        "没有规则 = 没有价格 = 未估算(不是 0 元)。停用的规则不参与匹配,数据会保留。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      Spacer(Modifier.height(8.dp))
      PriceActionChip("新增规则", primary = true, onClick = onCreate)
    }
    if (data.conflicts.isNotEmpty()) {
      UsageCard {
        CardTitle("规则冲突")
        data.conflicts.forEach { Text("· $it", fontSize = UsageText.tiny, color = AppTheme.colors.systemText) }
        Spacer(Modifier.height(4.dp))
        Text(
          "冲突的规则在同一时刻抢同一次请求:这些请求会被标成「规则冲突」而未估算,不会随便挑一条算。",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
    }
    if (data.rules.isEmpty()) {
      UsageCard {
        Text("还没有价格规则", fontSize = UsageText.body, color = AppTheme.colors.textPrimary)
        Spacer(Modifier.height(4.dp))
        Text(
          "可以先在上面「官方预设」里应用一份,也可以新增一条自己的规则。",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
      return@Column
    }
    data.rules.forEach { item -> RuleCard(item, onEdit, onToggle, onDelete) }
  }
}

@Composable
private fun RuleCard(
  item: UsageRuleItem,
  onEdit: (UsageRuleItem) -> Unit,
  onToggle: (UsageRuleItem, Boolean) -> Unit,
  onDelete: (UsageRuleItem) -> Unit,
) {
  val rule = item.rule
  UsageCard {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(
          rule.model.ifBlank { "*" },
          fontSize = UsageText.body,
          fontWeight = FontWeight.Medium,
          color = AppTheme.colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          "${rule.providerName.ifBlank { rule.providerId.ifBlank { "任意服务商" } }} · " +
            "${rule.apiConfigId.ifBlank { "任意配置" }} · ${modelRoleLabel(rule.modelRole)}",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        item.statusText,
        fontSize = UsageText.tiny,
        color = if (rule.enabled) AppTheme.colors.iconCurrent else AppTheme.colors.more,
      )
      Spacer(Modifier.width(6.dp))
      Switch(
        checked = rule.enabled,
        onCheckedChange = { onToggle(item, it) },
        colors = SwitchDefaults.colors(
          checkedThumbColor = AppTheme.colors.onFab,
          checkedTrackColor = AppTheme.colors.iconCurrent,
          uncheckedThumbColor = AppTheme.colors.more,
          uncheckedTrackColor = AppTheme.colors.textFieldBackground,
        ),
        modifier = Modifier.size(width = 40.dp, height = 22.dp),
      )
    }
    Spacer(Modifier.height(6.dp))
    UsageKeyValue("来源", item.sourceText)
    UsageKeyValue("类型", rule.type.label + " · " + rule.timeZoneId)
    UsageKeyValue("单价", item.rateText)
    UsageKeyValue("生效期", item.effectiveText)
    if (rule.periods.isNotEmpty()) {
      rule.periods.forEach { period ->
        UsageKeyValue(
          period.label.ifBlank { "档位" },
          "${com.reimei.intersect.data.pricing.PriceText.window(period)} · " +
            com.reimei.intersect.data.pricing.PriceText.days(period.days),
        )
      }
    }
    if (rule.holidays.isNotEmpty()) {
      rule.holidays.forEach { holiday ->
        UsageKeyValue("节假日", "${holiday.fromDate}~${holiday.toDate} ${holiday.label}".trim())
      }
    }
    if (item.issues.isNotEmpty()) {
      Spacer(Modifier.height(2.dp))
      item.issues.forEach { issue ->
        Text("· $issue", fontSize = UsageText.tiny, color = AppTheme.colors.badge)
      }
    }
    if (rule.userModified && rule.source == PriceRuleSource.OFFICIAL_ADOPTED) {
      Spacer(Modifier.height(2.dp))
      Text(
        "你改过这条规则:官方预设更新不会覆盖它。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      PriceActionChip("编辑", primary = true) { onEdit(item) }
      Spacer(Modifier.width(6.dp))
      PriceActionChip("删除") { onDelete(item) }
    }
  }
}

/** 历史结算的分段筛选。 */
@Composable
internal fun SettlementFilterRow(
  current: SettlementFilter,
  onPick: (SettlementFilter) -> Unit,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    MiniSegmented(
      options = SettlementFilter.entries.map { it.label },
      selectedIndex = SettlementFilter.entries.indexOf(current),
      onSelect = { index -> onPick(SettlementFilter.entries[index]) },
    )
  }
}

/**
 * 一条历史结算记录。
 *
 * 原始结算与现价重算**并排显示**,并且明确写「重算不覆盖原始结算」——
 * 用户看到两套数字时最容易误以为历史被改过。
 */
@Composable
internal fun SettlementRowCard(row: SettlementRow, expanded: Boolean, onToggle: () -> Unit) {
  UsageCard {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(
          row.model.ifBlank { "未知模型" },
          fontSize = UsageText.body,
          fontWeight = FontWeight.Medium,
          color = AppTheme.colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          "${UsageFmtTime.stamp(row.timestamp)} · ${modelRoleLabel(row.modelRole)} · 输入 ${row.promptTokens} / " +
            "缓存 ${row.cachedTokens} / 输出 ${row.completionTokens}",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(6.dp))
      UsageStatusChip(statusKindOf(row.pricingStatus, row.meteringStatus))
    }
    Spacer(Modifier.height(6.dp))
    UsageKeyValue("原始结算", UsagePriceLogic.amount(row.amountText, row.currency))
    if (row.hasRecompute) {
      UsageKeyValue(
        "现价重算",
        if (row.recomputeUnknown) {
          "未估算(重算也算不出来)"
        } else {
          UsagePriceLogic.amount(row.recomputedAmountText, row.recomputedCurrency)
        },
        highlight = true,
      )
      UsageKeyValue("差额", UsagePriceLogic.deltaText(row))
      UsageKeyValue("重算时间", "${UsageFmtTime.stamp(row.recomputedAt)}${if (row.recomputedRuleId.isNotBlank()) " · ${row.recomputedRuleId}" else ""}")
      UsageKeyValue("原始状态", pricingStatusLabel(row.pricingStatus))
      Text(
        "重算只写 recomputed_* 列,原始结算结果不变",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.more,
      )
    } else if (!row.estimated) {
      UsageKeyValue("原因", pricingStatusLabel(row.pricingStatus))
    }
    Spacer(Modifier.height(6.dp))
    Text(
      if (expanded) "收起价格快照" else "查看价格快照",
      Modifier.clickable(onClick = onToggle),
      fontSize = UsageText.tiny,
      color = AppTheme.colors.iconCurrent,
    )
    if (expanded) {
      Spacer(Modifier.height(4.dp))
      UsagePriceLogic.snapshotText(row).forEach { line ->
        Text("· $line", fontSize = UsageText.tiny, color = AppTheme.colors.textPrimary)
      }
    }
  }
}

/** 结算区顶部:按币种分行的合计 + 重算入口。 */
@Composable
internal fun SettlementSummaryCard(
  originalByCurrency: Map<String, java.math.BigDecimal>,
  recomputedByCurrency: Map<String, java.math.BigDecimal>,
  recomputedRows: Int,
  scannedHint: String,
  busy: Boolean,
  onPreview: () -> Unit,
  onClear: () -> Unit,
  sheetButton: @Composable RowScope.() -> Unit = {},
) {
  val currencies = (originalByCurrency.keys + recomputedByCurrency.keys)
    .filter { it.isNotBlank() }
    .distinct()
    .sorted()
  UsageCard {
    CardTitle("历史结算") { if (recomputedRows > 0) InfoChip("已重算 $recomputedRows 条") }
    Spacer(Modifier.height(4.dp))
    Text(
      "金额按原始币种分行,不同币种不相加、不换算。重算只写 recomputed_* 列。",
      fontSize = UsageText.tiny,
      color = AppTheme.colors.textSecondary,
    )
    if (currencies.isEmpty()) {
      Spacer(Modifier.height(6.dp))
      Text("这个范围里没有可显示的结算金额", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
    } else {
      Spacer(Modifier.height(6.dp))
      // 币种取「原始 ∪ 重算」:重算可能用另一条不同币种的规则,只看原始币种会把它整块漏掉。
      // 某一侧没有金额时显示「未估算」,绝不补 0 —— 0 元是个结论,不知道不是结论。
      currencies.forEach { currency ->
        val original = originalByCurrency[currency]
        val recomputed = recomputedByCurrency[currency]
        UsageKeyValue(
          "原始 $currency",
          original?.let { com.reimei.intersect.ui.UsageFmt.money(it, currency) } ?: "未估算",
        )
        if (recomputed != null) {
          UsageKeyValue("重算 $currency", com.reimei.intersect.ui.UsageFmt.money(recomputed, currency), highlight = true)
        }
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(scannedHint, fontSize = UsageText.tiny, color = AppTheme.colors.more)
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      PriceActionChip(if (busy) "重算中..." else "按现价重算", primary = true) {
        if (!busy) onPreview()
      }
      if (recomputedRows > 0) {
        PriceActionChip("清除重算结果", onClick = onClear)
      }
      sheetButton()
    }
  }
}

/** 时间戳 → `MM-dd HH:mm`(列表里不需要年份,但跨年时补年份)。 */
internal object UsageFmtTime {
  fun stamp(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    val calendar = java.util.GregorianCalendar().apply { timeInMillis = epochMs }
    val sameYear = calendar.get(java.util.Calendar.YEAR) == java.util.GregorianCalendar().get(java.util.Calendar.YEAR)
    val month = calendar.get(java.util.Calendar.MONTH) + 1
    val day = calendar.get(java.util.Calendar.DAY_OF_MONTH)
    val hour = calendar.get(java.util.Calendar.HOUR_OF_DAY)
    val minute = calendar.get(java.util.Calendar.MINUTE)
    return if (sameYear) {
      String.format(java.util.Locale.US, "%02d-%02d %02d:%02d", month, day, hour, minute)
    } else {
      String.format(
        java.util.Locale.US,
        "%04d-%02d-%02d %02d:%02d",
        calendar.get(java.util.Calendar.YEAR),
        month,
        day,
        hour,
        minute,
      )
    }
  }
}
