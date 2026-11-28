package com.reimei.intersect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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

/**
 * 页面底部一对等宽按钮:左边次要(灰底),右边主要(主色底)。
 *
 * 只负责布局与配色 —— 校验、禁用条件都留在调用点,由 [onCancel] / [onConfirm] 带进来。
 */
@Composable
internal fun DialogActions(
  cancelText: String,
  confirmText: String,
  onCancel: () -> Unit,
  onConfirm: () -> Unit,
  confirmEnabled: Boolean = true,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = 12.dp, vertical = 10.dp)
  ) {
    Box(
      Modifier
        .weight(1f)
        .clip(RoundedCornerShape(10.dp))
        .background(AppTheme.colors.listItem)
        .clickable(onClick = onCancel)
        .padding(vertical = 13.dp),
      contentAlignment = Alignment.Center
    ) {
      Text(cancelText, fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    }
    Spacer(Modifier.width(12.dp))
    Box(
      Modifier
        .weight(1f)
        .clip(RoundedCornerShape(10.dp))
        .background(AppTheme.colors.iconCurrent)
        .clickable(enabled = confirmEnabled, onClick = onConfirm)
        .padding(vertical = 13.dp),
      contentAlignment = Alignment.Center
    ) {
      Text(
        confirmText,
        fontSize = 16.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.listItem
      )
    }
  }
}
