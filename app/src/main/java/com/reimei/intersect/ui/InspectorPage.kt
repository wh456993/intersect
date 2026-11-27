package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.BugReport
import com.reimei.intersect.data.inspect.InspectClearScope
import com.reimei.intersect.data.inspect.InspectCounts
import com.reimei.intersect.data.inspect.InspectDetail
import com.reimei.intersect.data.inspect.InspectRequest
import com.reimei.intersect.data.inspect.InspectSource
import com.reimei.intersect.data.inspect.Inspector
import com.reimei.intersect.ui.theme.AppTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 调试记录(Inspector)列表页:只显示**一个角色**的数据。
 *
 * 入口只有两个,且都只看开发者页的「调试模式」总闸([Inspector.visible]):
 * - 主聊天输入框的附件面板里那一项;
 * - 角色信息页里那一行。
 *
 * [friendId] 是唯一的数据维度:列表、清空、导出全部带着它走。切换角色时这一页会被
 * 按新 id 重新打开(`key`/`remember(friendId)`),不存在两个角色的数据混在同一屏。
 */
@Composable
fun InspectorListPage(
  modifier: Modifier = Modifier,
  friendId: String,
  friendName: String,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  var version by remember(friendId) { mutableStateOf(0) }
  var requests by remember(friendId) { mutableStateOf<List<InspectRequest>>(emptyList()) }
  var counts by remember(friendId) { mutableStateOf(InspectCounts()) }
  var detailId by remember(friendId) { mutableStateOf<String?>(null) }
  var confirmFriend by remember(friendId) { mutableStateOf(false) }
  var confirmAll by remember(friendId) { mutableStateOf(false) }
  var notice by remember(friendId) { mutableStateOf<String?>(null) }

  // 读盘走 IO:列表与计数都是文件操作,不能占着主线程
  LaunchedEffect(friendId, version) {
    val repo = Inspector.repository()
    val loaded = withContext(Dispatchers.IO) {
      if (repo == null) {
        emptyList<InspectRequest>() to InspectCounts()
      } else {
        runCatching { repo.requests(friendId) }.getOrDefault(emptyList()) to
          runCatching { repo.counts(friendId) }.getOrDefault(InspectCounts())
      }
    }
    requests = loaded.first
    counts = loaded.second
  }

  BackHandler { onBack() }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "调试记录", onBack = onBack)

    Column(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
    ) {
      Text(
        friendName,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary,
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
      )
      Text(
        "请求 ${counts.requests} · 事件 ${counts.events} · 记忆写入 ${counts.memoryWrites}",
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary,
      )
      Row(Modifier.padding(vertical = 8.dp)) {
        ActionChip("导出本角色") { notice = exportFriend(context, friendId) }
        Spacer(Modifier.width(8.dp))
        ActionChip("清空本角色") { confirmFriend = true }
        Spacer(Modifier.width(8.dp))
        ActionChip("清空全部") { confirmAll = true }
      }
      val n = notice
      if (n != null) {
        Text(n, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
        Spacer(Modifier.height(6.dp))
      }
    }

    if (requests.isEmpty()) {
      Text(
        "这个角色还没有调试记录。把「调试模式」打开后再发一轮对话就会出现。",
        Modifier.padding(16.dp),
        fontSize = 13.sp,
        color = AppTheme.colors.textSecondary,
      )
    } else {
      LazyColumn(Modifier.fillMaxSize()) {
        items(requests) { request ->
          RequestRow(request) { detailId = request.requestId }
        }
      }
    }
  }

  if (confirmFriend) {
    AlertDialog(
      onDismissRequest = { confirmFriend = false },
      title = { Text("清空本角色的调试记录") },
      text = { Text("只会删掉「$friendName」这个角色的数据,其它角色不受影响。无法恢复。") },
      confirmButton = {
        TextButton(onClick = {
          Inspector.repository()?.let { repo ->
            counts = InspectCounts()
            requests = emptyList()
            runCatching { repo.clear(InspectClearScope.FRIEND, friendId = friendId) }
          }
          confirmFriend = false
          version++
        }) { Text("清空", color = AppTheme.colors.badge) }
      },
      dismissButton = { TextButton(onClick = { confirmFriend = false }) { Text("取消") } },
    )
  }

  if (confirmAll) {
    AlertDialog(
      onDismissRequest = { confirmAll = false },
      title = { Text("清空全部角色的调试记录") },
      // 全量清空必须把影响面说清楚:这不是「本角色」的清理
      text = { Text("会清掉所有角色的请求 / 事件 / 记忆写入记录,无法恢复。确定继续吗?") },
      confirmButton = {
        TextButton(onClick = {
          Inspector.repository()?.let { repo ->
            counts = InspectCounts()
            requests = emptyList()
            runCatching { repo.clear(InspectClearScope.ALL) }
          }
          confirmAll = false
          version++
        }) { Text("清空全部", color = AppTheme.colors.badge) }
      },
      dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("取消") } },
    )
  }

  // 详情页盖在列表之上:返回键先收详情
  SlideOverlay(payload = detailId) { id ->
    InspectorDetailPage(
      friendId = friendId,
      friendName = friendName,
      requestId = id,
      onBack = {
        detailId = null
        version++
      },
    )
  }
}

/** 列表里的一行:时间 + 来源 + 状态 + 耗时。 */
@Composable
private fun RequestRow(request: InspectRequest, onClick: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.listItem)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 10.dp)
  ) {
    Row {
      Text(
        stamp(request.createdAt),
        Modifier.weight(1f),
        fontSize = 13.sp,
        color = AppTheme.colors.textPrimary,
      )
      Text(
        InspectSource.label(request.source),
        fontSize = 12.sp,
        color = if (request.source == InspectSource.MANUAL_INJECT) {
          AppTheme.colors.badge
        } else {
          AppTheme.colors.textSecondary
        },
      )
    }
    Spacer(Modifier.height(2.dp))
    Text(
      "${request.model.ifEmpty { "(未知模型)" }} · ${if (request.errorText.isBlank()) "成功" else "失败"} · " +
        "${request.elapsedMs}ms · 请求 ${request.requestPayload.length} 字",
      fontSize = 12.sp,
      color = AppTheme.colors.textSecondary,
    )
  }
}

/** 详情页:一轮请求的全部内容 + 它的事件与记忆写入。 */
@Composable
private fun InspectorDetailPage(
  friendId: String,
  friendName: String,
  requestId: String,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  var detail by remember(friendId, requestId) { mutableStateOf<InspectDetail?>(null) }
  var notice by remember(friendId, requestId) { mutableStateOf<String?>(null) }

  LaunchedEffect(friendId, requestId) {
    val repo = Inspector.repository()
    detail = withContext(Dispatchers.IO) {
      if (repo == null) null else runCatching { repo.detail(friendId, requestId) }.getOrNull()
    }
  }

  BackHandler { onBack() }

  Column(
    Modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "调试记录详情", onBack = onBack)
    val current = detail
    if (current == null) {
      Text(
        "这条记录不属于「$friendName」,或者已经被清空。",
        Modifier.padding(16.dp),
        fontSize = 13.sp,
        color = AppTheme.colors.textSecondary,
      )
    } else {
      Column(
        Modifier
          .fillMaxWidth()
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 8.dp)
      ) {
        val request = current.request
        InfoLine("角色", friendName)
        InfoLine("时间", stamp(request.createdAt))
        InfoLine("模型", request.model.ifEmpty { "(未知)" })
        InfoLine("来源", InspectSource.label(request.source))
        InfoLine("状态", if (request.errorText.isBlank()) "成功" else "失败:${request.errorText}")
        InfoLine("耗时", "${request.elapsedMs} ms")
        // 思考链有没有回来、多长:一行就能看出「没开思考」还是「开了但服务商没给」
        InfoLine(
          "思考链",
          if (request.thinkingText.isBlank()) "无" else "${request.thinkingText.length} 字",
        )
        InfoLine("request_id", request.requestId)
        Spacer(Modifier.height(8.dp))
        Row {
          ActionChip("导出本轮") { notice = exportRound(context, friendId, requestId) }
          Spacer(Modifier.width(8.dp))
          ActionChip("清空本轮") {
            Inspector.repository()?.let { repo ->
              runCatching { repo.clear(InspectClearScope.ROUND, friendId = friendId, requestId = requestId) }
            }
            notice = "已清空这一轮,返回后列表已刷新"
          }
        }
        val n = notice
        if (n != null) {
          Spacer(Modifier.height(6.dp))
          Text(n, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
        }
        Spacer(Modifier.height(10.dp))
        CodeSection("请求体", request.requestPayload.ifEmpty { "(空)" })
        // 思考链夹在输入与输出之间:看调试记录就是「发了什么 → 想了什么 → 说了什么」
        CodeSection(
          "思考链",
          request.thinkingText.ifEmpty {
            "(这一轮没有思考内容:请求体没开深度思考,或服务商不返回 reasoning_content)"
          },
        )
        CodeSection("响应", request.responseText.ifEmpty { "(空)" })
        SectionTitle("管理事件 (${current.events.size})")
        if (current.events.isEmpty()) {
          HintLine("(没有)")
        } else {
          current.events.forEach { event ->
            HintLine("${stamp(event.createdAt)} ${event.kind} · ${event.detail}")
          }
        }
        SectionTitle("记忆写入 (${current.memoryWrites.size})")
        if (current.memoryWrites.isEmpty()) {
          HintLine("(没有)")
        } else {
          current.memoryWrites.forEach { write ->
            HintLine(
              "${stamp(write.createdAt)} 角色 UID ${write.characterUid} / 用户 UID ${write.userUid} · ${write.text}"
            )
          }
        }
        Spacer(Modifier.height(24.dp))
      }
    }
  }
}

@Composable
private fun InfoLine(label: String, value: String) {
  Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(label, fontSize = 12.sp, color = AppTheme.colors.textSecondary, modifier = Modifier.padding(end = 8.dp))
    SelectionContainer {
      Text(value, fontSize = 12.sp, color = AppTheme.colors.textPrimary)
    }
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(
    text,
    Modifier.padding(top = 12.dp, bottom = 4.dp),
    fontSize = 13.sp,
    fontWeight = FontWeight.Medium,
    color = AppTheme.colors.textPrimary,
  )
}

@Composable
private fun HintLine(text: String) {
  Text(text, fontSize = 12.sp, color = AppTheme.colors.textSecondary, modifier = Modifier.padding(vertical = 2.dp))
}

/** 只读代码块:等宽字体 + 可选中复制;标题右边一个按钮把这一块整段拷走。 */
@Composable
private fun CodeSection(title: String, code: String) {
  val clipboard = LocalClipboardManager.current
  Row(
    Modifier
      .fillMaxWidth()
      .padding(top = 12.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
    )
    // 只拷这一块:输入 / 思考链 / 输出各自一个按钮,想只要其中一份时不用手抹
    Text(
      "复制",
      Modifier
        .clip(RoundedCornerShape(6.dp))
        .clickable { clipboard.setText(AnnotatedString(code)) }
        .padding(horizontal = 8.dp, vertical = 2.dp),
      fontSize = 12.sp,
      color = AppTheme.colors.textSecondary,
    )
  }
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(AppTheme.colors.textFieldBackground)
      .padding(8.dp)
  ) {
    SelectionContainer {
      Text(code, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = AppTheme.colors.textPrimary)
    }
  }
}

@Composable
private fun ActionChip(text: String, onClick: () -> Unit) {
  Text(
    text,
    Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(AppTheme.colors.textFieldBackground)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 6.dp),
    fontSize = 12.sp,
    color = AppTheme.colors.textPrimary,
  )
}

// —— 导出 ——

private fun exportFriend(context: android.content.Context, friendId: String): String {
  val repo = Inspector.repository() ?: return "导出失败:调试记录还没初始化"
  return runCatching {
    val jsonl = repo.exportFriend(friendId)
    val file = writeExport(context, "inspect_friend_${fileSafe(friendId)}", jsonl)
    "已导出 ${jsonl.lines().size} 行:${file.absolutePath}"
  }.getOrElse { "导出失败:${it.message ?: "未知原因"}" }
}

private fun exportRound(context: android.content.Context, friendId: String, requestId: String): String {
  val repo = Inspector.repository() ?: return "导出失败:调试记录还没初始化"
  return runCatching {
    // 跨角色导出在这里被拒:exportRequest 校验 request_id 属于 friendId,不属于就抛
    val jsonl = repo.exportRequest(friendId, requestId)
    val file = writeExport(context, "inspect_${fileSafe(requestId)}", jsonl)
    "已导出:${file.absolutePath}"
  }.getOrElse { "导出失败:${it.message ?: "这条记录不属于当前角色"}" }
}

private fun writeExport(context: android.content.Context, name: String, content: String): File {
  val file = File(BugReport.resolveDir(context), "$name.jsonl")
  file.parentFile?.mkdirs()
  file.writeText(content, Charsets.UTF_8)
  return file
}

private fun fileSafe(text: String): String =
  text.map { c -> if (c.isLetterOrDigit() || c == '-' || c == '_') c else '_' }.joinToString("").take(48)

private val inspectorStamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

private fun stamp(millis: Long): String = synchronized(inspectorStamp) {
  inspectorStamp.format(Date(if (millis > 0) millis else System.currentTimeMillis()))
}
