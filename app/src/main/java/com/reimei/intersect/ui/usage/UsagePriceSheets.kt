package com.reimei.intersect.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.RecomputeRun
import com.reimei.intersect.data.RecomputeSummary
import com.reimei.intersect.data.pricing.DEFAULT_ZONE_ID
import com.reimei.intersect.data.pricing.HolidayDraft
import com.reimei.intersect.data.pricing.PeriodDraft
import com.reimei.intersect.data.pricing.PricePeriod
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleType
import com.reimei.intersect.data.pricing.PriceText
import com.reimei.intersect.data.pricing.RateDraft
import com.reimei.intersect.data.pricing.RuleBuild
import com.reimei.intersect.data.pricing.RuleDraft
import com.reimei.intersect.data.pricing.RuleDraftCodec
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.SheetButtonRow
import com.reimei.intersect.ui.usage.components.UsageChip
import com.reimei.intersect.ui.usage.components.UsageSheetShell
import com.reimei.intersect.ui.usage.components.UsageText
import java.util.Locale

/* ------------------------------------------------------------------ */
/* 表单基础件                                                          */
/* ------------------------------------------------------------------ */

/** 表单里的一行文本输入。空值时显示占位提示(占位文本**不进值**)。 */
@Composable
private fun PriceField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String = "",
  numeric: Boolean = false,
  modifier: Modifier = Modifier,
) {
  Column(modifier) {
    Text(label, fontSize = 10.sp, color = AppTheme.colors.textSecondary, maxLines = 1)
    Spacer(Modifier.height(3.dp))
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = true,
      textStyle = TextStyle(fontSize = 13.sp, color = AppTheme.colors.textPrimary),
      cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
      keyboardOptions = KeyboardOptions(
        keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text
      ),
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(AppTheme.colors.background)
        .padding(horizontal = 10.dp, vertical = 9.dp),
      decorationBox = { inner ->
        Box {
          if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(placeholder, fontSize = 13.sp, color = AppTheme.colors.more, maxLines = 1)
          }
          inner()
        }
      },
    )
  }
}

/** 面板里的小节标题。 */
@Composable
private fun SheetSection(text: String, note: String? = null) {
  Spacer(Modifier.height(14.dp))
  Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppTheme.colors.textPrimary)
  if (note != null) {
    Spacer(Modifier.height(2.dp))
    Text(note, fontSize = 10.sp, color = AppTheme.colors.textSecondary)
  }
  Spacer(Modifier.height(6.dp))
}

/** 一排 chip。 */
@Composable
private fun ChipRow(options: List<Pair<String, Boolean>>, onPick: (Int) -> Unit) {
  Row(Modifier.fillMaxWidth()) {
    options.forEachIndexed { index, (label, active) ->
      UsageChip(label, active = active, onClick = { onPick(index) })
      if (index != options.lastIndex) Spacer(Modifier.width(6.dp))
    }
  }
}

/**
 * 四项单价的输入区。
 *
 * 四项**互相独立**:缓存命中/未命中留空时按 [RuleDraftCodec.parseRate] 的约定沿用输入价,
 * 这一条在提示里写清楚,免得用户以为留空就是 0 元。
 */
@Composable
private fun AmountFields(
  rate: RateDraft,
  onValueChange: (RateDraft) -> Unit,
  inputLabel: String = "输入价",
  cacheHitLabel: String = "缓存命中价",
  cacheMissLabel: String = "缓存未命中价",
  outputLabel: String = "输出价",
) {
  Column {
    Row(Modifier.fillMaxWidth()) {
      PriceField(inputLabel, rate.input, { onValueChange(rate.copy(input = it)) }, "如 2", numeric = true, modifier = Modifier.weight(1f))
      Spacer(Modifier.width(8.dp))
      PriceField(cacheHitLabel, rate.cacheHit, { onValueChange(rate.copy(cacheHit = it)) }, "空=输入价", numeric = true, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth()) {
      PriceField(cacheMissLabel, rate.cacheMiss, { onValueChange(rate.copy(cacheMiss = it)) }, "空=输入价", numeric = true, modifier = Modifier.weight(1f))
      Spacer(Modifier.width(8.dp))
      PriceField(outputLabel, rate.output, { onValueChange(rate.copy(output = it)) }, "如 8", numeric = true, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(4.dp))
    Text(
      "金额按 BigDecimal 保存,不做浮点四舍五入;四项都按「每 ${rate.unitTokens.ifBlank { "?" }} token」计。",
      fontSize = UsageText.tiny,
      color = AppTheme.colors.more,
    )
  }
}

/** 计价币种与计价单位改动时,同步到每条时段与节假日的单价(它们的币种/单位必须与规则一致)。 */
private fun RuleDraft.withUnit(currency: String, unit: String): RuleDraft = copy(
  baseRate = baseRate.copy(currency = currency, unitTokens = unit),
  periods = periods.map { it.copy(rate = it.rate.copy(currency = currency, unitTokens = unit)) },
  holidays = holidays.map { it.copy(rate = it.rate.copy(currency = currency, unitTokens = unit)) },
)

private fun RateDraft.summaryText(currency: String, unit: String): String {
  fun amount(text: String, fallback: String): String =
    text.trim().ifEmpty { fallback.trim() }.ifEmpty { "?" }
  return "输入 ${amount(input, "?")} / 命中 ${amount(cacheHit, input)} / 未命中 ${amount(cacheMiss, input)} / " +
    "输出 ${amount(output, "?")} $currency 每 ${unit.ifBlank { "?" }} token"
}

/** 模型角色可选项(留空 = 任意角色)。 */
private val ROLE_OPTIONS = listOf(
  "" to "任意角色",
  com.reimei.intersect.data.UsageModelRole.CHAT to "主模型",
  com.reimei.intersect.data.UsageModelRole.MEMORY to "记忆",
  com.reimei.intersect.data.UsageModelRole.MEMORY_REPAIR to "修复",
  com.reimei.intersect.data.UsageModelRole.PRE_MODEL to "前置模型",
  com.reimei.intersect.data.UsageModelRole.DEV_CONSOLE to "控制台",
  com.reimei.intersect.data.UsageModelRole.DIAGNOSTIC to "诊断",
)

private val ZONE_PRESETS = listOf("Asia/Shanghai", "UTC", "America/New_York", "Europe/London")

// 与 [com.reimei.intersect.data.pricing.PriceText.days] 用同一套名字:中文原文就是文案 key,
// 写成「一」/「二」单字会既查不到对照表,也和规则行里的「周一」不是同一种写法
private val DAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/* ------------------------------------------------------------------ */
/* 规则编辑器                                                          */
/* ------------------------------------------------------------------ */

/**
 * 规则编辑器(新增 / 编辑)。
 *
 * 它**不做校验**:校验一律走 [RuleDraftCodec.build] → [com.reimei.intersect.data.pricing.PriceRuleValidator],
 * 界面只负责把问题原样显示出来。这样「负价能不能存」「跨午夜算不算重叠」只有一个答案。
 */
@Composable
internal fun RuleEditorSheet(
  initial: RuleDraft,
  existing: PriceRule?,
  onDismiss: () -> Unit,
  onSubmit: (PriceRule) -> Unit,
) {
  var draft by remember(initial.id, initial.version) { mutableStateOf(initial) }
  var problems by remember { mutableStateOf(emptyList<String>()) }
  var openPeriod by remember { mutableStateOf(-1) }
  var openHoliday by remember { mutableStateOf(-1) }

  fun updatePeriod(index: Int, transform: (PeriodDraft) -> PeriodDraft) {
    draft = draft.copy(
      periods = draft.periods.mapIndexed { i, period -> if (i == index) transform(period) else period }
    )
  }

  fun updateHoliday(index: Int, transform: (HolidayDraft) -> HolidayDraft) {
    draft = draft.copy(
      holidays = draft.holidays.mapIndexed { i, holiday -> if (i == index) transform(holiday) else holiday }
    )
  }

  UsageSheetShell(
    title = if (existing == null) "新增价格规则" else "编辑价格规则",
    subtitle = if (existing == null) {
      "没有匹配到任何规则的请求会显示「未估算」,不会按 0 元记账。"
    } else {
      "保存前会先给你看改了什么;历史结算按当时的快照保留,不会被改动。"
    },
    onDismiss = onDismiss,
  ) {
    Column(
      Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .verticalScroll(rememberScrollState())
    ) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("启用这条规则", fontSize = 13.sp, color = AppTheme.colors.textPrimary)
          Text(
            if (draft.enabled) "正在参与计价" else "停用后不参与匹配,数据保留",
            fontSize = UsageText.tiny,
            color = AppTheme.colors.textSecondary,
          )
        }
        Switch(
          checked = draft.enabled,
          onCheckedChange = { draft = draft.copy(enabled = it) },
          colors = SwitchDefaults.colors(
            checkedThumbColor = AppTheme.colors.onFab,
            checkedTrackColor = AppTheme.colors.iconCurrent,
            uncheckedThumbColor = AppTheme.colors.more,
            uncheckedTrackColor = AppTheme.colors.textFieldBackground,
          ),
        )
      }

      SheetSection("匹配范围", "留空 = 不限定;三者都留空且模型为 * 就是兜底规则。")
      PriceField("服务商 id", draft.providerId, { draft = draft.copy(providerId = it) }, "留空 = 任意服务商")
      Spacer(Modifier.height(6.dp))
      PriceField("API 配置 id", draft.apiConfigId, { draft = draft.copy(apiConfigId = it) }, "留空 = 任意配置")
      Spacer(Modifier.height(6.dp))
      PriceField("模型", draft.model, { draft = draft.copy(model = it) }, "如 deepseek-chat 或 *")
      Spacer(Modifier.height(8.dp))
      Text("模型角色", fontSize = 10.sp, color = AppTheme.colors.textSecondary)
      Spacer(Modifier.height(4.dp))
      ChipRow(ROLE_OPTIONS.map { it.second to (it.first == draft.modelRole) }) { index ->
        draft = draft.copy(modelRole = ROLE_OPTIONS[index].first)
      }

      SheetSection("计价单位", "金额一律按原币种保存,不做隐式换汇。")
      Row(Modifier.fillMaxWidth()) {
        PriceField("币种", draft.baseRate.currency, {
          draft = draft.withUnit(it.trim().uppercase(Locale.US), draft.baseRate.unitTokens)
        }, "CNY", modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        PriceField("计价单位 token", draft.baseRate.unitTokens, {
          draft = draft.withUnit(draft.baseRate.currency, it)
        }, "1000000", numeric = true, modifier = Modifier.weight(1f))
      }
      Spacer(Modifier.height(8.dp))
      Text("默认档单价(没被任何时段 / 节假日命中时用它)", fontSize = 10.sp, color = AppTheme.colors.textSecondary)
      Spacer(Modifier.height(4.dp))
      AmountFields(draft.baseRate, { draft = draft.copy(baseRate = it) })

      SheetSection("规则类型", "只影响展示与默认档位的含义,计价引擎按档位实际覆盖时刻判断。")
      ChipRow(PriceRuleType.entries.map { it.label to (it == draft.type) }) { index ->
        draft = draft.copy(type = PriceRuleType.entries[index])
      }

      SheetSection("时区", "时区非法时这笔不会估算(不退回 GMT 编一个时间)。")
      PriceField("IANA 时区", draft.timeZoneId, { draft = draft.copy(timeZoneId = it) }, DEFAULT_ZONE_ID)
      Spacer(Modifier.height(6.dp))
      Row(Modifier.fillMaxWidth()) {
        ZONE_PRESETS.forEachIndexed { index, zone ->
          UsageChip(zone, active = zone == draft.timeZoneId, onClick = { draft = draft.copy(timeZoneId = zone) })
          if (index != ZONE_PRESETS.lastIndex) Spacer(Modifier.width(6.dp))
        }
      }

      SheetSection(
        "峰谷 / 高级时段",
        "按星期 + 起止时间切档;结束时刻早于开始时刻即为跨午夜(显示为「次日」)。空集 = 每天。",
      )
      if (draft.periods.isEmpty()) {
        Text("还没有时段:全天用默认档单价。", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      }
      draft.periods.forEachIndexed { index, period ->
        Box(
          Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AppTheme.colors.background)
            .padding(10.dp)
        ) {
          Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(
                  period.label.trim().ifEmpty { "第 ${index + 1} 档" },
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  color = AppTheme.colors.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                  "${windowText(period.start, period.end)} · ${daysText(period.days)}",
                  fontSize = UsageText.tiny,
                  color = AppTheme.colors.textSecondary,
                )
                Text(
                  period.rate.summaryText(draft.baseRate.currency, draft.baseRate.unitTokens),
                  fontSize = UsageText.tiny,
                  color = AppTheme.colors.textSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              PriceActionChip(if (openPeriod == index) "收起" else "编辑") {
                openPeriod = if (openPeriod == index) -1 else index
              }
              Spacer(Modifier.width(6.dp))
              PriceActionChip("删除") {
                draft = draft.copy(periods = draft.periods.filterIndexed { i, _ -> i != index })
                openPeriod = -1
              }
            }
            if (openPeriod == index) {
              Spacer(Modifier.height(8.dp))
              PriceField("档位名称", period.label, { updatePeriod(index) { p -> p.copy(label = it) } }, "如 高峰")
              Spacer(Modifier.height(6.dp))
              Text("适用星期(不选 = 每天)", fontSize = 10.sp, color = AppTheme.colors.textSecondary)
              Spacer(Modifier.height(4.dp))
              Row(Modifier.fillMaxWidth()) {
                DAY_LABELS.forEachIndexed { dayIndex, label ->
                  val day = dayIndex + 1
                  UsageChip(label, active = period.days.contains(day), onClick = {
                    updatePeriod(index) { p ->
                      p.copy(days = if (p.days.contains(day)) p.days - day else p.days + day)
                    }
                  })
                  if (dayIndex != DAY_LABELS.lastIndex) Spacer(Modifier.width(4.dp))
                }
              }
              Spacer(Modifier.height(6.dp))
              Row(Modifier.fillMaxWidth()) {
                PriceField("开始 HH:mm", period.start, { updatePeriod(index) { p -> p.copy(start = it) } }, "09:00", modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                PriceField("结束 HH:mm", period.end, { updatePeriod(index) { p -> p.copy(end = it) } }, "18:00 / 24:00", modifier = Modifier.weight(1f))
              }
              Spacer(Modifier.height(4.dp))
              Text(
                if (wrapsMidnight(period.start, period.end)) {
                  "结束时刻早于开始:这段按「次日 ${period.end.trim()}」算。"
                } else {
                  "结束时刻必须晚于开始;跨午夜请让结束时刻小于开始时刻。"
                },
                fontSize = UsageText.tiny,
                color = AppTheme.colors.more,
              )
              Spacer(Modifier.height(6.dp))
              AmountFields(period.rate, { updatePeriod(index) { p -> p.copy(rate = it) } })
              val periodProblems = RuleDraftCodec.periodProblems(period, index)
              if (periodProblems.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                periodProblems.forEach { Text("· $it", fontSize = UsageText.tiny, color = AppTheme.colors.badge) }
              }
            }
          }
        }
      }
      PriceActionChip("新增时段") {
        val base = draft.baseRate
        draft = draft.copy(
          periods = draft.periods + PeriodDraft(
            id = "",
            label = "",
            days = emptySet(),
            start = "09:00",
            end = "18:00",
            rate = RateDraft(
              input = base.input,
              cacheHit = base.cacheHit,
              cacheMiss = base.cacheMiss,
              output = base.output,
              currency = base.currency,
              unitTokens = base.unitTokens,
            ),
          )
        )
        openPeriod = draft.periods.lastIndex
      }

      SheetSection("节假日窗口", "日期为闭区间,必须真实存在(yyyy-MM-dd);区间内全天用这段单价。")
      if (draft.holidays.isEmpty()) {
        Text("没有节假日窗口。", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      }
      draft.holidays.forEachIndexed { index, holiday ->
        Box(
          Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AppTheme.colors.background)
            .padding(10.dp)
        ) {
          Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(
                  holiday.label.trim().ifEmpty { "第 ${index + 1} 段" },
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  color = AppTheme.colors.textPrimary,
                )
                Text(
                  "${holiday.from.trim().ifEmpty { "?" }} ~ ${holiday.to.trim().ifEmpty { "?" }}",
                  fontSize = UsageText.tiny,
                  color = AppTheme.colors.textSecondary,
                )
                Text(
                  holiday.rate.summaryText(draft.baseRate.currency, draft.baseRate.unitTokens),
                  fontSize = UsageText.tiny,
                  color = AppTheme.colors.textSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              PriceActionChip(if (openHoliday == index) "收起" else "编辑") {
                openHoliday = if (openHoliday == index) -1 else index
              }
              Spacer(Modifier.width(6.dp))
              PriceActionChip("删除") {
                draft = draft.copy(holidays = draft.holidays.filterIndexed { i, _ -> i != index })
                openHoliday = -1
              }
            }
            if (openHoliday == index) {
              Spacer(Modifier.height(8.dp))
              PriceField("名称", holiday.label, { updateHoliday(index) { h -> h.copy(label = it) } }, "如 春节")
              Spacer(Modifier.height(6.dp))
              Row(Modifier.fillMaxWidth()) {
                PriceField("开始日期", holiday.from, { updateHoliday(index) { h -> h.copy(from = it) } }, "2026-02-17", modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                PriceField("结束日期(含)", holiday.to, { updateHoliday(index) { h -> h.copy(to = it) } }, "2026-02-23", modifier = Modifier.weight(1f))
              }
              Spacer(Modifier.height(6.dp))
              AmountFields(holiday.rate, { updateHoliday(index) { h -> h.copy(rate = it) } })
              val holidayProblems = RuleDraftCodec.holidayProblems(holiday, index)
              if (holidayProblems.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                holidayProblems.forEach { Text("· $it", fontSize = UsageText.tiny, color = AppTheme.colors.badge) }
              }
            }
          }
        }
      }
      PriceActionChip("新增节假日窗口") {
        draft = draft.copy(
          holidays = draft.holidays + HolidayDraft(
            from = "",
            to = "",
            label = "",
            rate = draft.baseRate,
          )
        )
        openHoliday = draft.holidays.lastIndex
      }

      SheetSection("生效期", "两侧留空 = 一直有效;日期含当天,按规则的时区换算。")
      Row(Modifier.fillMaxWidth()) {
        PriceField("生效日期", draft.effectiveFrom, { draft = draft.copy(effectiveFrom = it) }, "留空 = 最早", modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        PriceField("失效日期", draft.effectiveTo, { draft = draft.copy(effectiveTo = it) }, "留空 = 长期", modifier = Modifier.weight(1f))
      }

      SheetSection("备注")
      PriceField("备注", draft.note, { draft = draft.copy(note = it) }, "给未来的自己一句话")

      if (existing != null) {
        Spacer(Modifier.height(10.dp))
        Text(
          "规则 id ${existing.id} · v${existing.version} · 来源 ${existing.source.label}",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.more,
        )
      }

      if (problems.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        problems.forEach { problem ->
          Text("· $problem", fontSize = UsageText.tiny, color = AppTheme.colors.badge)
        }
      }
    }
    // 按钮**在滚动区之外**:表单很长时「下一步」不该被滚出屏幕,否则用户以为保存不了
    Spacer(Modifier.height(12.dp))
    SheetButtonRow(
      confirmText = "下一步",
      onCancel = onDismiss,
      onConfirm = {
        when (val built = RuleDraftCodec.build(draft)) {
          is RuleBuild.Invalid -> problems = built.problems
          is RuleBuild.Ok -> {
            problems = emptyList()
            onSubmit(built.rule)
          }
        }
      },
    )
  }
}

/** `09:00-18:00`,跨午夜写「次日」。 */
private fun windowText(start: String, end: String): String {
  val startMinute = PricePeriod.parseMinute(start, allowEndOfDay = false)
  val endMinute = PricePeriod.parseMinute(end, allowEndOfDay = true)
  return if (startMinute != null && endMinute != null) {
    PriceText.window(startMinute, endMinute)
  } else {
    "${start.trim()}-${end.trim()}"
  }
}

private fun wrapsMidnight(start: String, end: String): Boolean {
  val startMinute = PricePeriod.parseMinute(start, allowEndOfDay = false) ?: return false
  val endMinute = PricePeriod.parseMinute(end, allowEndOfDay = true) ?: return false
  return endMinute <= startMinute
}

private fun daysText(days: Set<Int>): String =
  if (days.isEmpty()) "每天" else days.sorted().joinToString(",") { DAY_LABELS.getOrElse(it - 1) { "$it" } }

/* ------------------------------------------------------------------ */
/* 差异确认 / 重算 / 清除 / 记录                                       */
/* ------------------------------------------------------------------ */

/** 保存前的新旧价格差异确认。 */
@Composable
internal fun PriceDiffSheet(
  changes: List<String>,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  UsageSheetShell(
    title = "确认价格变更",
    subtitle = "这些改动会立刻影响之后的新请求;历史结算按原快照保留,需要重算才会变。",
    onDismiss = onDismiss,
  ) {
    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
      changes.forEach { line ->
        Text("· $line", fontSize = 12.sp, color = AppTheme.colors.textPrimary)
        Spacer(Modifier.height(4.dp))
      }
    }
    Spacer(Modifier.height(12.dp))
    SheetButtonRow(confirmText = "确认保存", onCancel = onDismiss, onConfirm = onConfirm)
  }
}

/** 重算面板的两步:先看预览(只算不写),再决定要不要落库。 */
internal sealed interface RecomputeStep {
  data class Preview(val summary: RecomputeSummary) : RecomputeStep
  data class Done(val summary: RecomputeSummary?) : RecomputeStep
}

/** 重算面板(预览 / 结果)。[busy] 为真时执行按钮禁用(重算可能跑几十秒,连点会启动两批)。 */
@Composable
internal fun RecomputeSheet(
  step: RecomputeStep,
  runs: List<RecomputeRun>,
  onDismiss: () -> Unit,
  onRun: (() -> Unit)?,
  busy: Boolean = false,
) {
  val summary = when (step) {
    is RecomputeStep.Preview -> step.summary
    is RecomputeStep.Done -> step.summary
  }
  UsageSheetShell(
    title = when (step) {
      is RecomputeStep.Preview -> "重算预览"
      is RecomputeStep.Done -> "重算结果"
    },
    subtitle = "只写 recomputed_* 五列:原始金额、cost、价格快照都不会被改动。",
    onDismiss = onDismiss,
  ) {
    Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
      if (summary == null) {
        Text("重算没有跑完(数据库读写失败)。原始数据未改动。", fontSize = 12.sp, color = AppTheme.colors.badge)
      } else {
        SheetKeyValue("扫描", "${summary.scanned} 条")
        SheetKeyValue("可估算", "${summary.estimated} 条")
        SheetKeyValue("未估算", "${summary.unknown} 条")
        if (step is RecomputeStep.Done) {
          SheetKeyValue("实际写入", "${summary.written} 条")
          if (summary.auditRecorded == false) {
            Text("重算已提交,但审计日志写入失败;请勿因日志失败重复重算。", fontSize = UsageText.tiny, color = AppTheme.colors.badge)
          }
        }
        if (summary.unknownByStatus.isNotEmpty()) {
          Spacer(Modifier.height(6.dp))
          Text("未估算原因", fontSize = 10.sp, color = AppTheme.colors.textSecondary)
          summary.unknownByStatus.forEach { (status, count) ->
            Text(
              "· ${com.reimei.intersect.ui.usage.components.pricingStatusLabel(status)}:$count 条",
              fontSize = UsageText.tiny,
              color = AppTheme.colors.textPrimary,
            )
          }
        }
        if (summary.scanned == 0) {
          Spacer(Modifier.height(6.dp))
          Text("这个区间没有可重算的流水。", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
        }
        if (step is RecomputeStep.Done) {
          Spacer(Modifier.height(6.dp))
          Text(
            "重算结果已在「历史结算」里与原结算并排显示;不想要可以随时清除。",
            fontSize = UsageText.tiny,
            color = AppTheme.colors.textSecondary,
          )
        } else {
          Text(
            "预览只计算、不写库:这一步之后数据没有任何变化。",
            fontSize = UsageText.tiny,
            color = AppTheme.colors.textSecondary,
          )
        }
        if (runs.isNotEmpty()) {
          Spacer(Modifier.height(10.dp))
          Text("最近的重算记录", fontSize = 10.sp, color = AppTheme.colors.textSecondary)
          runs.take(3).forEach { run -> RunLine(run) }
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    if (onRun != null && summary != null && summary.scanned > 0) {
      SheetButtonRow(
        confirmText = if (busy) "重算中..." else "执行重算",
        onCancel = onDismiss,
        onConfirm = onRun,
        confirmEnabled = !busy,
      )
    } else {
      SheetButtonRow(cancelText = "关闭", confirmText = "知道了", onCancel = onDismiss, onConfirm = onDismiss)
    }
  }
}

/** 清除重算结果的确认(不可逆,但**只**动 recomputed_* 五列)。 */
@Composable
internal fun RecomputeClearSheet(
  count: Int,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
  rangeLabel: String = "",
) {
  UsageSheetShell(
    title = "清除重算结果",
    // 两种写法各自是一句完整的话:拼接出来的半句在英文模式下查不到模板,只能原样显示中文
    subtitle = if (rangeLabel.isNotBlank()) {
      "只清「$rangeLabel」里 $count 条记录上的 recomputed_* 五列;原始结算一分不动。"
    } else {
      "只清 $count 条记录上的 recomputed_* 五列;原始结算一分不动。"
    },
    onDismiss = onDismiss,
  ) {
    Text(
      "清除后这些记录只显示原始结算金额,想再看得重新重算一次。" +
        if (rangeLabel.isNotBlank()) "其它时间区间的重算结果不受影响。" else "",
      fontSize = 12.sp,
      color = AppTheme.colors.textPrimary,
    )
    Spacer(Modifier.height(12.dp))
    SheetButtonRow(cancelText = "取消", confirmText = "确认清除", onCancel = onDismiss, onConfirm = onConfirm)
  }
}

/** 重算执行记录列表。 */
@Composable
internal fun RecomputeRunSheet(runs: List<RecomputeRun>, onDismiss: () -> Unit) {
  UsageSheetShell(
    title = "重算记录",
    subtitle = "只保存在本机(最近 20 次),不建表、不加迁移。",
    onDismiss = onDismiss,
  ) {
    Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
      if (runs.isEmpty()) {
        Text("还没有重算过。", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
      }
      runs.forEach { run -> RunLine(run) }
    }
    Spacer(Modifier.height(12.dp))
    SheetButtonRow(cancelText = "关闭", confirmText = "知道了", onCancel = onDismiss, onConfirm = onDismiss)
  }
}

@Composable
private fun RunLine(run: RecomputeRun) {
  Spacer(Modifier.height(4.dp))
  Text(
    "${UsageFmtTime.stamp(run.at)} · ${run.rangeLabel} · 扫描 ${run.scanned} / 估算 ${run.estimated} / 未估算 ${run.unknown} / 写入 ${run.written}",
    fontSize = UsageText.tiny,
    color = AppTheme.colors.textPrimary,
  )
  if (run.ruleCounts.isNotEmpty()) {
    Text(
      "规则分布:" + run.ruleCounts.entries.take(4).joinToString(",") { "${it.key}=${it.value}" },
      fontSize = UsageText.tiny,
      color = AppTheme.colors.textSecondary,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun SheetKeyValue(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(label, Modifier.width(70.dp), fontSize = 11.sp, color = AppTheme.colors.textSecondary)
    Text(value, Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.colors.textPrimary)
  }
}
