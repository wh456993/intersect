package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/** 顶部四档:今日 / 本周 / 本月 / 累计。 */
internal enum class UsageTimePreset(val label: String) {
  Today("今日"),
  Week("本周"),
  Month("本月"),
  All("累计"),
}

internal fun UsageTimePreset.range(now: Long = System.currentTimeMillis()): UsageRange = when (this) {
  UsageTimePreset.Today -> UsageRange.today(now)
  UsageTimePreset.Week -> UsageRange.thisWeek(now)
  UsageTimePreset.Month -> UsageRange.thisMonth(now)
  UsageTimePreset.All -> UsageRange.All
}

/** 当前区间命中哪一档(自定义区间四档都不高亮)。 */
internal fun UsageTimePreset.matches(range: UsageRange, now: Long = System.currentTimeMillis()): Boolean =
  when (this) {
    UsageTimePreset.All -> !range.active
    else -> range.presetLabel == label && range.fromMs == range(now).fromMs
  }

/**
 * 时间范围行:四档 chip + 「更多」(近 7/30/90 天、全部时间)。
 *
 * 档位用 chip 而不是分段控件:右边还要放一个「更多」入口,等分按钮会把文字挤没。
 */
@Composable
internal fun UsageTimeFilter(
  range: UsageRange,
  onPick: (UsageRange) -> Unit,
  onMore: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val now = System.currentTimeMillis()
  Column(modifier.fillMaxWidth()) {
    Row(
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      UsageTimePreset.entries.forEach { preset ->
        UsageChip(
          text = preset.label,
          active = preset.matches(range, now),
          onClick = { onPick(preset.range(now)) },
        )
      }
      UsageChip(
        text = "更多",
        active = range.active && !UsageTimePreset.entries.any { it != UsageTimePreset.All && it.matches(range, now) },
        onClick = onMore,
      )
    }
    Spacer(Modifier.height(2.dp))
  }
}

/** 「更多」面板:更长的预设区间 + 当前区间的说明文字。 */
@Composable
internal fun UsageRangeSheet(
  current: UsageRange,
  onPick: (UsageRange) -> Unit,
  onDismiss: () -> Unit,
) {
  val presets = listOf(
    UsageRange.All,
    UsageRange.lastDays(7),
    UsageRange.lastDays(30),
    UsageRange.lastDays(90),
  )
  UsageSheetShell(title = "统计范围", subtitle = "当前:${current.label}", onDismiss = onDismiss) {
    presets.forEach { preset ->
      val active = preset.fromMs == current.fromMs && preset.toMs == current.toMs
      Row(
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .clickable { onPick(preset) }
          .background(if (active) AppTheme.colors.background else Color.Transparent)
          .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          preset.label,
          Modifier.weight(1f),
          fontSize = 14.sp,
          color = if (active) AppTheme.colors.iconCurrent else AppTheme.colors.textPrimary,
        )
        if (active) Text("当前", fontSize = 11.sp, color = AppTheme.colors.iconCurrent)
      }
    }
  }
}
