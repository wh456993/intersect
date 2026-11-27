package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.DevMode
import com.reimei.intersect.data.LogPolicy
import com.reimei.intersect.data.LogSettings
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 「开发者」页:设置页里 [SettingsPage] 的第二级入口。
 *
 * - 调试模式:真开关([DevMode]),**唯一的调试总闸** —— 聊天页的记忆索引气泡、附件面板与
 *   角色信息页的「调试记录」入口、Inspector 落盘全看它;
 * - 控制台:开发者控制台([DevConsole])是 ShellPage 上的独立覆盖层,这里只交回调出去打开
 *   —— 压测面板要操作主聊天的活会话,只有外层(ViewModel)拿得到;
 * - 日志:日志通道的设置都在这一页后面([LogSettingsPage]):常规日志 / 详细日志 /
 *   清空 / 导出诊断包。这里只显示一个状态,不再另设开关(日志页里也不放调试模式开关);
 * - 反馈:黑匣子日志报告([FeedbackPage]),盖在本页之上,返回键先收它再回这里。
 */
@Composable
fun DeveloperSettingsPage(
  modifier: Modifier = Modifier,
  onOpenConsole: () -> Unit,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  var showFeedback by remember { mutableStateOf(false) }
  var showLog by remember { mutableStateOf(false) }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "开发者", onBack = onBack)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      SettingsGroup {
        SettingsSwitchRow(
          title = "调试模式",
          checked = DevMode.enabled,
          onCheckedChange = { DevMode.setEnabled(context, it) }
        )
        SettingsDivider()
        SettingsRow(title = "控制台", onClick = onOpenConsole)
        SettingsDivider()
        // 日志相关的一切都在这一页后面:常规 / 详细两个通道 + 清空 / 导出诊断包
        SettingsRow(title = "日志", value = logSummary(), onClick = { showLog = true })
        SettingsDivider()
        SettingsRow(title = "反馈", value = "日志报告", onClick = { showFeedback = true })
      }
    }
  }

  // 日志设置页盖在开发者页之上:返回键先收它,再回开发者页
  SlideOverlay(payload = Unit.takeIf { showLog }) {
    LogSettingsPage(onBack = { showLog = false })
  }

  // 反馈页盖在开发者页之上:返回键先收掉它,再回到开发者页
  SlideOverlay(payload = Unit.takeIf { showFeedback }) {
    FeedbackPage(onBack = { showFeedback = false })
  }
}

/** 右侧那行状态:两个日志通道各一个字,一眼看出哪一项开着。 */
@Composable
private fun logSummary(): String {
  val regular = if (LogSettings.regularEnabled) "常规开" else "常规关"
  val debug = if (LogPolicy.debugActive()) "详细开" else "详细关"
  return "$regular · $debug"
}
