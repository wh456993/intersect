package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.UsageTab

/**
 * 五个页签的切换行:选中项主色 + 一条 20dp 短底线,和记忆库页的分段选择同一套视觉。
 *
 * 做成横向可滚动的 Row 而不是等分:页签文案以后可能变长(比如加「价格」),
 * 等分会被挤成两行;滚动只在放不下时才生效,放得下时与等分看起来一样。
 */
@Composable
internal fun UsageTabBar(
  current: UsageTab,
  onPick: (UsageTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 10.dp, vertical = 2.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    UsageTab.entries.forEach { tab ->
      val selected = tab == current
      Column(
        Modifier
          .clip(RoundedCornerShape(8.dp))
          .clickable { onPick(tab) }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          tab.label,
          fontSize = 14.sp,
          fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
          color = if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
          maxLines = 1,
        )
        Spacer(Modifier.height(5.dp))
        Box(
          Modifier
            .width(20.dp)
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.background)
        )
      }
    }
  }
}
