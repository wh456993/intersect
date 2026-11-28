package com.reimei.intersect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 管理器页的列表骨架:标题栏 + 可选的顶部行 + 清单 + 底部固定按钮。
 *
 * 三个管理器(物品 / 空间 / API KEY)原本各写了一遍这段骨架,只有文案与列表内容不同,
 * 这里把骨架抽出来,列表内容由 [content] 填。空状态由 [emptyHint] 决定,
 * 底部那颗主按钮由 [footer] 决定(空间管理器还要在标题下方多一行「当前地点」,走 [header])。
 */
@Composable
internal fun ManagerListScaffold(
  title: String,
  onBack: () -> Unit,
  isEmpty: Boolean,
  emptyHint: @Composable () -> Unit,
  footer: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  header: @Composable () -> Unit = {},
  content: LazyListScope.() -> Unit,
) {
  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = title, onBack = onBack)
    header()
    Box(
      Modifier
        .weight(1f)
        .fillMaxWidth()
    ) {
      if (isEmpty) {
        emptyHint()
      } else {
        LazyColumn(
          Modifier.fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
        ) {
          content()
        }
      }
    }
    footer()
  }
}

/**
 * 管理器页的表单骨架:标题栏(右侧「完成」)+ 可滚动的表单区。
 *
 * 键盘弹起时表单跟着让位(imePadding);标题栏不动。
 */
@Composable
internal fun ManagerFormScaffold(
  title: String,
  actionText: String,
  actionEnabled: Boolean,
  onBack: () -> Unit,
  onAction: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = title,
      actionText = actionText,
      actionEnabled = actionEnabled,
      onBack = onBack,
      onAction = onAction
    )
    Column(
      Modifier
        .fillMaxSize()
        .imePadding()
        .verticalScroll(rememberScrollState())
    ) {
      content()
    }
  }
}
