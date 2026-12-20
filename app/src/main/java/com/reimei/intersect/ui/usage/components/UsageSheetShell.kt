package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 底部弹出面板的外壳:半透明遮罩 + 圆角白底 + 标题。
 *
 * 所有选择面板 / 详情面板共用它,保证「点遮罩关闭」「返回键先关面板」的行为一致
 * (返回键的处理在页面容器里统一做,面板自己不拦)。
 */
@Composable
internal fun UsageSheetShell(
  title: String,
  onDismiss: () -> Unit,
  subtitle: String? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(
      Modifier
        .fillMaxSize()
        .background(Color(0x66000000))
        .clickable(onClick = onDismiss),
      contentAlignment = Alignment.BottomCenter,
    ) {
      Column(
        Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
          .background(AppTheme.colors.listItem)
          .clickable(enabled = false) {}
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 16.dp, vertical = 16.dp)
      ) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = AppTheme.colors.textPrimary)
        if (subtitle != null) {
          Spacer(Modifier.height(4.dp))
          Text(subtitle, fontSize = 11.sp, color = AppTheme.colors.textSecondary)
        }
        Spacer(Modifier.height(12.dp))
        content()
      }
    }
  }
}

/** 面板底部的主按钮 / 取消按钮行。[confirmEnabled] 为 false 时主按钮不响应(执行中防重入)。 */
@Composable
internal fun SheetButtonRow(
  cancelText: String = "取消",
  confirmText: String,
  onCancel: () -> Unit,
  onConfirm: () -> Unit,
  confirmEnabled: Boolean = true,
) {
  androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
    Box(
      Modifier
        .weight(1f)
        .clip(RoundedCornerShape(10.dp))
        .background(AppTheme.colors.background)
        .clickable(onClick = onCancel)
        .padding(vertical = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(cancelText, fontSize = 14.sp, color = AppTheme.colors.textPrimary)
    }
    Spacer(Modifier.width(10.dp))
    Box(
      Modifier
        .weight(1f)
        .clip(RoundedCornerShape(10.dp))
        .background(if (confirmEnabled) AppTheme.colors.iconCurrent else AppTheme.colors.more)
        .clickable(enabled = confirmEnabled, onClick = onConfirm)
        .padding(vertical = 12.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(confirmText, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AppTheme.colors.listItem)
    }
  }
}
