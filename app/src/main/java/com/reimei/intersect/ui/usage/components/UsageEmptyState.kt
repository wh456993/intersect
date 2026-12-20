package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 空状态 / 加载中 / 单点摘要,四种状态各自说清楚自己的意思。
 *
 * 「还没有消耗记录」与「正在统计」必须长得不一样 —— 把加载中画成空列表
 * 会让人以为数据丢了。
 */
@Composable
internal fun UsageEmptyState(
  loading: Boolean,
  title: String? = null,
  hint: String? = null,
  actionText: String? = null,
  onAction: (() -> Unit)? = null,
) {
  UsageCard {
    Column(
      Modifier
        .fillMaxWidth()
        .padding(vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        title ?: if (loading) "正在统计..." else "还没有消耗记录",
        fontSize = 14.sp,
        color = AppTheme.colors.textPrimary,
      )
      if (hint != null) {
        Spacer(Modifier.height(6.dp))
        Text(hint, fontSize = 11.sp, color = AppTheme.colors.textSecondary)
      }
      if (actionText != null && onAction != null) {
        Spacer(Modifier.height(10.dp))
        Text(
          actionText,
          Modifier
            .clip(RoundedCornerShape(50))
            .background(AppTheme.colors.background)
            .clickable(onClick = onAction)
            .padding(horizontal = 12.dp, vertical = 5.dp),
          fontSize = 11.sp,
          color = AppTheme.colors.iconCurrent,
        )
      }
    }
  }
}

/**
 * 只有一个数据点时的摘要卡。
 *
 * 单点画「曲线」会得到一条没有任何信息的直线,所以只给数值(规范 9.3)。
 */
@Composable
internal fun UsageSinglePointCard(
  label: String,
  value: String,
  hint: String,
) {
  UsageCard {
    CardTitle("单点数据")
    Spacer(Modifier.height(8.dp))
    Text(label, fontSize = 11.sp, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.height(2.dp))
    Text(value, fontSize = 24.sp, color = AppTheme.colors.textPrimary)
    Spacer(Modifier.height(6.dp))
    Text(hint, fontSize = 10.sp, color = AppTheme.colors.textSecondary)
  }
}
