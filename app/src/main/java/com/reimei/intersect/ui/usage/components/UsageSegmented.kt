package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 分段控件:一个浅底容器里一排等宽选项,选中项换成卡片底色。
 *
 * 选中项不填充主色:页面已经有图表和进度条在用主色,控件再用会抢视线。
 */
@Composable
internal fun SegmentedControl(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.background)
      .padding(3.dp)
  ) {
    options.forEachIndexed { index, label ->
      val active = index == selectedIndex
      Box(
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(8.dp))
          .background(if (active) AppTheme.colors.listItem else Color.Transparent)
          .clickable { onSelect(index) }
          .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          label,
          fontSize = 13.sp,
          fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
          color = if (active) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
          maxLines = 1,
        )
      }
    }
  }
}

/** 小号分段控件:卡片内的口径切换(Token / 费用)与排序方向。 */
@Composable
internal fun MiniSegmented(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier
      .clip(RoundedCornerShape(8.dp))
      .background(AppTheme.colors.background)
      .padding(2.dp)
  ) {
    options.forEachIndexed { index, label ->
      val active = index == selectedIndex
      Box(
        Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(if (active) AppTheme.colors.listItem else Color.Transparent)
          .clickable { onSelect(index) }
          .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          label,
          fontSize = 11.sp,
          fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
          color = if (active) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
          maxLines = 1,
        )
      }
    }
  }
}

/** 时间档位的一枚 chip。 */
@Composable
internal fun UsageChip(
  text: String,
  active: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Text(
    text,
    modifier
      .clip(RoundedCornerShape(50))
      .background(if (active) AppTheme.colors.iconCurrent else AppTheme.colors.background)
      .clickable(onClick = onClick)
      .padding(horizontal = 11.dp, vertical = 5.dp),
    fontSize = 12.sp,
    color = if (active) AppTheme.colors.listItem else AppTheme.colors.textPrimary,
    maxLines = 1,
  )
}
