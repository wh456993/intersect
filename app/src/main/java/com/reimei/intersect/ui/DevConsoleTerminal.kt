package com.reimei.intersect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.DevRedact
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import kotlinx.coroutines.flow.collect

internal val TerminalBackground = Color(0xFF0C120E)
internal val TerminalPanel = Color(0xFF16211A)
internal val TerminalText = Color(0xFFD7E3D6)
internal val TerminalGreen = Color(0xFF8BE07A)
internal val TerminalDim = Color(0xFFA0B5A3)
internal val TerminalAmber = Color(0xFFE3C97A)
internal val TerminalError = Color(0xFFF08A8A)

/**
 * 输出区能写的事件。
 *
 * **没有自由文本**:请求体、响应、端点 URL、模型名、异常原文、用户输入都进不了这个枚举,
 * 所以复制 / 保存出去的日志天然不含敏感内容。[numbers] 只带数字(状态码、耗时、条数、token),
 * 与 [label] 分开渲染,不会把用户数据拼进日志。
 */
internal enum class DevEvent(val label: String, val error: Boolean = false) {
  READY("控制台就绪"),
  RESTORED("恢复聊天 / 条"),
  ITEMS("物品目录 / 件"),
  SPACES("空间拓扑 / 个"),
  CHARACTER_SET("角色设定 / 已设置"),
  CHARACTER_EMPTY("角色设定 / 未设置"),
  DELETE("删除聊天 / 条"),
  ROLLBACK("回滚 / 删除条数"),
  ITEM_ADDED("添加物品"),
  ITEM_DELETED("删除物品"),
  SPACE_ADDED("添加空间"),
  SPACE_DELETED("删除空间"),
  LOCATION_CHANGED("切换地点"),
  CONFIG_SAVED("配置已保存"),
  CONFIG_INVALID("配置无效", true),
  ENDPOINT_INVALID("端点无效", true),
  KEY_MISSING("端点没有唯一可用的凭据", true),
  KEY_AMBIGUOUS("端点匹配多条凭据,已拒绝", true),
  DRAFT_READY("等待确认请求 / 字符"),
  DRAFT_DISCARDED("已放弃待确认请求 / 字符"),
  REQUEST_STARTED("发送中"),
  REQUEST_OK("成功 / HTTP · 毫秒"),
  REQUEST_FAILED("请求失败 / HTTP · 毫秒", true),
  REQUEST_ABORTED("请求未完成 / 毫秒", true),
  REQUEST_CANCELLED("本地已取消 / 毫秒"),
  MEMORY_STARTED("开始总结 / 轮"),
  MEMORY_DONE("总结完成 / token"),
  MEMORY_SKIPPED("跳过总结"),
  MEMORY_FAILED("总结失败", true),
  COPIED("复制到剪贴板 / 条"),
  INSPECTOR_EXPORTED("Inspector 导出完成"),
  INSPECTOR_EXPORT_FAILED("Inspector 导出失败", true),
  INSPECTOR_INJECTED("Inspector 注入完成"),
  INSPECTOR_INJECT_FAILED("Inspector 注入失败", true),
  CLEARED("日志已清空"),
  HELP("可用命令:/help /clear /copy /save /pause /follow /history /raw /cancel"),
  UNKNOWN_COMMAND("未知命令。要发送以 / 开头的正文请写 //", true),
}

internal data class DevLogLine(
  val id: Long,
  val stamp: String,
  val event: DevEvent,
  val numbers: List<Long>,
) {
  /** [label] 由调用方传进来(界面上传翻译后的,[render] 直接给中文原样)。 */
  fun render(label: String = event.label): String =
    "$stamp  $label" + if (numbers.isEmpty()) "" else "  ${numbers.joinToString(" · ")}"
}

internal enum class DevRequestState(val label: String) {
  IDLE("就绪"), SENDING("发送中"), OK("成功"), FAILED("失败"), CANCELLED("已取消"),
}

/**
 * 输入框里的星号遮蔽:只把**已知 KEY 原文**换成 `•`,用于 [BasicTextField] 的 visual transformation。
 *
 * 它**不是**日志脱敏规则(日志 / 错误 / 报文走 [DevRedact] —— 那边连形状像凭据的文本一起挡);
 * 这里也绝不能拿去过滤输出区:输入框里用户手打的其它内容要原样可见。
 * 提交给请求的始终是原文(transformation 只改显示)。
 */
internal class DevSecretMask(keys: Collection<String>) {
  private val pattern = DevRedact.patternFor(keys)

  val visual = VisualTransformation { text ->
    TransformedText(
      AnnotatedString(DevRedact.starText(text.text, pattern)),
      OffsetMapping.Identity,
    )
  }
}

@Composable
internal fun DevTerminalAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
  TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp)) {
    Text(label, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
      color = if (enabled) TerminalGreen else TerminalDim)
  }
}

/**
 * 连续输出区:深色底 + 等宽字体,一行一条事件,默认自动跟随最新一行。
 *
 * - 手动往上滑会关掉跟随(不必先点按钮),点「跟随最新 / 暂停跟随」可以再开关;
 * - 「复制日志 / 保存日志 / 清空日志」针对的是整段已脱敏的事件行;
 * - 提示([notice])单独显示在工具行下面,不混进日志本身。
 */
@Composable
internal fun DevConsoleTerminal(
  modifier: Modifier,
  logs: List<DevLogLine>,
  following: Boolean,
  onFollowChange: (Boolean) -> Unit,
  notice: String?,
  onCopy: () -> Unit,
  onSave: () -> Unit,
  onClear: () -> Unit,
) {
  val listState = rememberLazyListState()
  val changeFollow by rememberUpdatedState(onFollowChange)
  LaunchedEffect(listState) {
    listState.interactionSource.interactions.collect {
      if (it is DragInteraction.Start) changeFollow(false)
    }
  }
  LaunchedEffect(following, logs.lastOrNull()?.id) {
    if (following && logs.isNotEmpty()) listState.scrollToItem(logs.lastIndex)
  }
  Column(modifier.fillMaxWidth().background(TerminalBackground)) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
      DevTerminalAction(if (following) "暂停跟随" else "跟随最新") { onFollowChange(!following) }
      DevTerminalAction("复制日志", enabled = logs.isNotEmpty(), onClick = onCopy)
      DevTerminalAction("保存日志", enabled = logs.isNotEmpty(), onClick = onSave)
      DevTerminalAction("清空日志", enabled = logs.isNotEmpty(), onClick = onClear)
    }
    if (notice != null) {
      Text(notice, Modifier.padding(horizontal = 12.dp),
        fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TerminalGreen,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState,
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
      if (logs.isEmpty()) {
        item { Text("等待请求...输入内容后点「执行」,或输入 /help 看可用命令。",
          fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TerminalDim) }
      }
      items(logs, key = { it.id }) { line ->
        Text(AnnotatedString(line.render(t(line.event.label))),
          Modifier.padding(vertical = 2.dp),
          fontFamily = FontFamily.Monospace, fontSize = 12.sp,
          color = if (line.event.error) TerminalError else TerminalText)
      }
    }
  }
}

/**
 * 输入区:单独的一行(提示符 + 输入框 + 执行 / 取消),与上面的连续输出区分开。
 *
 * - 工具按钮把面板从输入区上方展开([sheet]),面板里是原有入口(请求体 / 角色信息 / 压测 / ...);
 * - 发送中「执行」换成「取消」,点了中止当前请求(不会发出第二笔);
 * - 历史按钮打开历史记录页;
 * - 输入框做了 IME 与导航栏适配:键盘弹出时输入区被顶上去,输出区留在上面。
 */
@Composable
internal fun DevTerminalInput(
  draft: String,
  onDraftChange: (String) -> Unit,
  mask: DevSecretMask,
  enabled: Boolean,
  sending: Boolean,
  historyCount: Int,
  onCancel: () -> Unit,
  onHistory: () -> Unit,
  sheetOpen: Boolean,
  onSheetOpenChange: (Boolean) -> Unit,
  onSubmit: (String) -> Unit,
  sheet: @Composable () -> Unit,
) {
  val focus = LocalFocusManager.current
  Column(Modifier.fillMaxWidth().background(TerminalPanel).navigationBarsPadding().imePadding()) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      DevTerminalAction(if (sheetOpen) "收起" else "工具") {
        if (!sheetOpen) focus.clearFocus()
        onSheetOpenChange(!sheetOpen)
      }
      Text(">", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
      BasicTextField(
        value = draft,
        onValueChange = onDraftChange,
        modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 10.dp),
        visualTransformation = mask.visual,
        textStyle = TextStyle(color = TerminalText, fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        cursorBrush = SolidColor(TerminalGreen),
        maxLines = 4,
        decorationBox = { input ->
          Box {
            if (draft.isEmpty()) Text("输入消息,或 /help 看命令", color = TerminalDim,
              fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            input()
          }
        },
      )
      if (sending) {
        DevTerminalAction("取消", onClick = onCancel)
      } else {
        DevTerminalAction("执行", enabled && draft.isNotBlank()) {
          focus.clearFocus()
          onSubmit(draft)
        }
      }
    }
    Row(
      Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      DevTerminalAction("历史 $historyCount", enabled = historyCount > 0, onClick = onHistory)
      Text(
        if (sending) "请求进行中:可点「取消」中止" else "以 / 开头是命令,// 发送以 / 开头的正文",
        Modifier.weight(1f),
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        color = TerminalDim,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    if (sheetOpen) sheet()
  }
}
