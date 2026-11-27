package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.AppLog
import com.reimei.intersect.data.LogPage
import com.reimei.intersect.data.LogSettings
import com.reimei.intersect.data.log.LogRules
import com.reimei.intersect.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 日志设置页(设置 → 开发者 → 日志):两个区块 + 维护动作。
 *
 * 页面上**只有日志通道的开关**,分两块,互不影响:
 * 1. **常规日志**(INFO / WARN / ERROR):默认开,可以看 app.log 预览、选保留期(7 天 / 30 天 / 永不清理);
 * 2. **详细日志**(DEBUG / TRACE):默认关,可以选择级别与自动关闭时长(默认 2 小时),
 *    也可以看 debug.log 预览。
 *
 * 这一页**没有调试总闸的开关**:总闸只有一个,在「设置 → 开发者 → 调试模式」,
 * 它同时管 Inspector 落盘、「调试记录」入口与聊天页的记忆索引。日志通道的开关与
 * 它互不影响 —— 这一页只管「记不记、记多少、留多久」。
 */
@Composable
fun LogSettingsPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  var preview by remember { mutableStateOf<Boolean?>(null) }
  var picker by remember { mutableStateOf<Picker?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  var confirmClear by remember { mutableStateOf(false) }
  var version by remember { mutableStateOf(0) }

  BackHandler {
    when {
      preview != null -> preview = null
      else -> onBack()
    }
  }

  // 每次进页面 / 刷新都按保留期清一次:进程可能几天没重启,不能只在启动时清
  androidx.compose.runtime.LaunchedEffect(version) {
    withContext(Dispatchers.IO) { runCatching { AppLog.applyRetention() } }
  }
  val stats = remember(version) { runCatching { AppLog.stats() }.getOrNull() }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(
      title = "日志",
      onBack = { if (preview != null) preview = null else onBack() }
    )
    Column(
      Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      // —— 常规日志 ——
      SectionLabel("常规日志(INFO / WARN / ERROR)")
      SettingsGroup {
        SettingsSwitchRow(
          title = "常规日志",
          checked = LogSettings.regularEnabled,
          onCheckedChange = { LogSettings.updateRegularEnabled(it) }
        )
        SettingsDivider()
        SettingsRow(
          title = "查看 app.log",
          value = "${stats?.regularLines ?: 0} 行",
          onClick = { preview = false }
        )
        SettingsDivider()
        SettingsRow(
          title = "保留期",
          value = AppLog.retentionLabel(LogSettings.retentionDays),
          onClick = { picker = Picker.RETENTION }
        )
      }

      SettingsGroupGap()

      // —— 详细日志 ——
      SectionLabel("详细日志(DEBUG / TRACE)")
      SettingsGroup {
        SettingsSwitchRow(
          title = "详细日志",
          checked = LogSettings.debugEnabled,
          onCheckedChange = { on -> LogSettings.updateDebugEnabled(on) }
        )
        SettingsDivider()
        SettingsRow(
          title = "级别",
          value = LogSettings.debugLevel,
          onClick = { picker = Picker.LEVEL }
        )
        SettingsDivider()
        SettingsRow(
          title = "自动关闭",
          value = AppLog.autoCloseLabel(LogSettings.debugAutoCloseHours),
          onClick = { picker = Picker.AUTO_CLOSE }
        )
        SettingsDivider()
        SettingsRow(
          title = "查看 debug.log",
          value = "${stats?.debugLines ?: 0} 行",
          onClick = { preview = true }
        )
      }
      if (LogSettings.debugEnabled) {
        // 自动关闭是一句承诺:开着的时候把「什么时候自动关」写清楚
        Hint("本次开启时间: ${LogRules.formatStamp(LogSettings.debugEnabledAt)}")
      }

      SettingsGroupGap()

      // —— 维护 ——
      SectionLabel("维护")
      SettingsGroup {
        SettingsRow(title = "清空日志") { confirmClear = true }
        SettingsDivider()
        SettingsRow(title = "导出诊断包") {
          val file = runCatching { AppLog.exportBundle(context) }.getOrNull()
          notice = if (file == null) "导出失败:没有可写目录" else "已导出:${file.absolutePath}"
        }
        SettingsDivider()
        SettingsRow(title = "刷新统计") {
          AppLog.applyRetention()
          version++
        }
      }
      val n = notice
      if (n != null) Hint(n)
      Hint("日志文件在应用私有目录:${AppLog.paths().firstOrNull() ?: "(未初始化)"}")
      Spacer(Modifier.height(24.dp))
    }
  }

  val current = picker
  if (current != null) {
    ChoiceDialog(
      title = current.title,
      options = current.options(),
      onDismiss = { picker = null },
    )
  }

  if (confirmClear) {
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      title = { Text("清空日志") },
      text = { Text("常规与详细两条通道的内容都会被删除,无法恢复。") },
      confirmButton = {
        TextButton(onClick = {
          AppLog.clear(null)
          confirmClear = false
          version++
          notice = "已清空两条通道"
        }) { Text("清空", color = AppTheme.colors.badge) }
      },
      dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
    )
  }

  // 预览页盖在设置页之上:返回键先收预览,再回开发者页
  SlideOverlay(payload = preview) { debugChannel ->
    LogPreviewPage(
      debugChannel = debugChannel,
      onBack = { preview = null },
    )
  }
}

/** 页内单选项:保留期 / 级别 / 自动关闭。 */
private enum class Picker(val title: String) {
  RETENTION("常规日志保留期"),
  LEVEL("详细日志级别"),
  AUTO_CLOSE("详细日志自动关闭");

  fun options(): List<Pair<String, () -> Unit>> = when (this) {
    RETENTION -> listOf(
      "${LogRules.RETENTION_7D} 天" to { LogSettings.updateRetentionDays(LogRules.RETENTION_7D) },
      "${LogRules.RETENTION_30D} 天" to { LogSettings.updateRetentionDays(LogRules.RETENTION_30D) },
      "永不清理" to { LogSettings.updateRetentionDays(LogRules.RETENTION_NEVER) },
    )

    LEVEL -> listOf(
      LogRules.LEVEL_DEBUG to { LogSettings.updateDebugLevel(LogRules.LEVEL_DEBUG) },
      LogRules.LEVEL_TRACE to { LogSettings.updateDebugLevel(LogRules.LEVEL_TRACE) },
    )

    AUTO_CLOSE -> listOf(
      "${LogRules.AUTO_CLOSE_2H} 小时" to { LogSettings.updateDebugAutoCloseHours(LogRules.AUTO_CLOSE_2H) },
      "${LogRules.AUTO_CLOSE_8H} 小时" to { LogSettings.updateDebugAutoCloseHours(LogRules.AUTO_CLOSE_8H) },
      "不自动关" to { LogSettings.updateDebugAutoCloseHours(LogRules.AUTO_CLOSE_NEVER) },
    )
  }
}

@Composable
private fun ChoiceDialog(
  title: String,
  options: List<Pair<String, () -> Unit>>,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column {
        options.forEach { (label, action) ->
          Text(
            label,
            Modifier
              .fillMaxWidth()
              .clickable {
                action()
                onDismiss()
              }
              .padding(vertical = 12.dp),
            color = AppTheme.colors.textPrimary,
          )
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    dismissButton = null,
  )
}

/** 分区标题:两个区块各一个,一眼看出开关属于哪一块。 */
@Composable
private fun SectionLabel(text: String) {
  Text(
    text,
    Modifier.padding(start = 4.dp, top = 4.dp, bottom = 6.dp),
    fontSize = 13.sp,
    color = AppTheme.colors.textSecondary,
    fontWeight = FontWeight.Medium,
  )
}

/** 一行灰色说明:把「这块会写什么、有没有风险」说清楚。 */
@Composable
private fun Hint(text: String) {
  Text(
    text,
    Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
    fontSize = 12.sp,
    color = AppTheme.colors.textSecondary,
  )
}

/**
 * 日志预览页:只读、分页加载。
 *
 * 一页 [AppLog.PAGE_SIZE] 行,新的在上面;两个按钮翻页,不做无限滚动 ——
 * 日志文件本身有上限(512 KB),分页看完全够,也省得预览页自己撑爆内存。
 */
@Composable
private fun LogPreviewPage(
  debugChannel: Boolean,
  onBack: () -> Unit,
) {
  var page by remember { mutableStateOf(1) }
  var data by remember { mutableStateOf(LogPage(emptyList(), 1, AppLog.PAGE_SIZE, 0)) }
  var loading by remember { mutableStateOf(true) }

  // 读盘放到 IO 线程:文件最多 512 KB,UI 线程读会掉帧
  androidx.compose.runtime.LaunchedEffect(debugChannel, page) {
    loading = true
    data = withContext(Dispatchers.IO) { AppLog.page(debugChannel, page, AppLog.PAGE_SIZE) }
    loading = false
  }

  BackHandler { onBack() }

  Column(
    Modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = if (debugChannel) "debug.log" else "app.log", onBack = onBack)
    Row(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      Text(
        "第 ${data.page} / ${data.pageCount} 页 · 共 ${data.totalLines} 行",
        Modifier.weight(1f),
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary,
      )
      Text(
        "上一页",
        Modifier
          .clickable(enabled = data.hasPrev) { if (data.hasPrev) page = data.page - 1 }
          .padding(horizontal = 8.dp),
        fontSize = 13.sp,
        color = if (data.hasPrev) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
      )
      Text(
        "下一页",
        Modifier
          .clickable(enabled = data.hasNext) { if (data.hasNext) page = data.page + 1 }
          .padding(horizontal = 8.dp),
        fontSize = 13.sp,
        color = if (data.hasNext) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
      )
    }
    Box(Modifier.weight(1f)) {
      when {
        loading -> Text(
          "读取中...",
          Modifier.padding(12.dp),
          fontSize = 13.sp,
          color = AppTheme.colors.textSecondary,
        )

        data.isEmpty -> Text(
          "这一条通道还没有日志。",
          Modifier.padding(12.dp),
          fontSize = 13.sp,
          color = AppTheme.colors.textSecondary,
        )

        else -> LazyColumn(Modifier.fillMaxSize()) {
          items(data.lines) { line ->
            Text(
              line,
              Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp),
              fontSize = 11.sp,
              fontFamily = FontFamily.Monospace,
              color = AppTheme.colors.textPrimary,
            )
          }
        }
      }
    }
  }
}
