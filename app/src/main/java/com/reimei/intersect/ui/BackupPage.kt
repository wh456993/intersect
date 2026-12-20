package com.reimei.intersect.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import com.reimei.intersect.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.PREFS_NAME
import com.reimei.intersect.R
import com.reimei.intersect.data.BackupDocument
import com.reimei.intersect.data.BackupDrafts
import com.reimei.intersect.data.BackupFiles
import com.reimei.intersect.data.BackupFormatException
import com.reimei.intersect.data.BackupPickItem
import com.reimei.intersect.data.BackupPreview
import com.reimei.intersect.data.BackupSection
import com.reimei.intersect.data.BackupService
import com.reimei.intersect.data.BackupStats
import com.reimei.intersect.data.ExportAccess
import com.reimei.intersect.data.OutputPath
import com.reimei.intersect.data.OutputPathSetting
import com.reimei.intersect.data.RestoreMode
import com.reimei.intersect.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「数据备份」页。
 *
 * 三张卡片:聊天记录、角色卡、模型配置,再加一份「软件备份」整包。每一类都独立导出 / 导入,
 * 一份文件只装一类内容,互不影响 —— 只想带走角色设定就不会顺带把 API KEY 也发出去。
 * 记忆没有单独的卡片:它跟着会话走,导出聊天记录时一起带走。
 *
 * 备份文件是**明文 `.json`**:没有口令、没有加密,用文本编辑器打开就能读。
 * 换机、排障都简单,代价是任何拿到文件的人也能读,所以页面上明确写着这一点。
 *
 * 落到哪里:导出直接写进当前保存目录 —— 在「设置 → 文件默认路径」里设过就是那个目录,
 * 没设就是共享存储下的 Download,两种情况都不再弹选择器;只有默认位置此刻写不进去
 * (空间不够 / 目录被删)才退回系统选择器 —— 都不能写进应用私有目录,
 * 否则卸载应用就把备份一起删了(见 [BackupDrafts] 与 [BackupFiles] 的说明)。
 */
@Composable
fun BackupPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
  onRestored: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

  var stats by remember { mutableStateOf(BackupStats()) }
  var busy by remember { mutableStateOf<BackupSection?>(null) }
  var message by remember { mutableStateOf<BackupMessage?>(null) }
  var pending by remember { mutableStateOf<PendingRestore?>(null) }
  // 导出选择器:null 表示没开着;放着「导出哪一类」与它可选的条目
  var picker by remember { mutableStateOf<PickRequest?>(null) }
  // 设了默认路径却写不进去(目录被删 / 权限被撤)时,本次退回选择器:标记一下,完成后如实说明
  var fellBack by remember { mutableStateOf(false) }

  // 待写入的备份刻意不放 remember:选择器盖住应用期间组合可能被销毁重建,
  // 放 remember 里那份内容会消失,回调就只能默默什么都不写(见 BackupDrafts 的说明)。

  // 上次导出到一半进程被杀时,暂存目录里可能还留着一份明文:进页面先清掉
  LaunchedEffect(Unit) { BackupDrafts.clear(context) }

  // 读盘要跑在 IO 上,而调用点既在协程里(页面首帧)也在回调里(导入完成),所以内部自己开协程
  fun refreshStats() {
    scope.launch { stats = withContext(Dispatchers.IO) { BackupService.stats(context) } }
  }

  LaunchedEffect(Unit) { refreshStats() }

  // 导出:系统的「保存到」选择器拿到 Uri 后再写进去。
  //
  // 待写入的内容存在缓存目录的暂存文件里,不存在任何界面/进程状态里 ——
  // 真机上 MIUI 会在选择器占着前台的时候把我们的进程杀掉,回传时进程已经是新的。
  val exportLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument(BackupFiles.MIME_TYPE)
  ) { uri ->
    if (uri == null) {
      // 用户取消了保存,什么都没建
      BackupDrafts.clear(context)
      busy = null
      return@rememberLauncherForActivityResult
    }
    scope.launch {
      val outcome = withContext(Dispatchers.IO) {
        val staged = BackupDrafts.take(context)
        if (staged == null) {
          // 选择器已经建好了空文件,而我们没有内容可写:删掉那个空文件并告知用户
          BackupFiles.deleteIfEmpty(context, uri)
          null
        } else {
          runCatching { BackupService.export(context, uri, staged.readText(Charsets.UTF_8)) }
            .also { staged.delete() }
        }
      }
      // 写盘结束才放开按钮:中途放开再点一次会把这份暂存文件删掉
      busy = null
      if (outcome == null) {
        message = BackupMessage(
          "导出未完成",
          "已经选好位置,但待写入的备份找不到了。\n\n请重新点一次「导出」。"
        )
        return@launch
      }
      outcome.fold(
        onSuccess = { result ->
          // 回退过一次就得说清楚:用户以为自己设的路径生效了,结果文件落在他当场选的地方
          val where = if (fellBack) {
            "默认位置写不进去,这次改由你选择位置:\n${result.name}"
          } else {
            "已保存到你选择的位置:\n${result.name}"
          }
          fellBack = false
          message = BackupMessage(
            title = "导出完成",
            body = result.counts.summary(),
            warning = if (result.usageMissing) "用量记录读取失败,此备份不包含用量记录" else null,
            // 拆成独立行而不是拼成一整串:整串查不到翻译表,i18n 会静默失效
            detail = where
          )
        },
        onFailure = { e ->
          message = BackupMessage("导出失败", e.message ?: "未知错误")
        }
      )
    }
  }

  /**
   * 真正开始导出:[selectedIds] 为 null 表示整类导出(模型配置 / 软件备份),
   * 否则只打包选中的那个角色卡 / 会话。
   *
   * 设了默认路径([OutputPathSetting])就直接写进那个目录,不弹选择器;
   * 没设过则写进默认的 Download;只有两个都写不进去,才走系统的「保存到」选择器。
   */
  fun startExport(section: BackupSection, selectedIds: Set<String>? = null) {
    if (busy != null) return
    // 附录 B —— 用默认保存位置(没自定义过导引路径)导出时,先引导授权再写入:
    // 没拿到「所有文件访问权限」就不先打包、也不静默写失败,直接开授权页。
    // 这道门在 [ExportAccess] 里,用量导出与开发者日志导出走的是同一份。
    if (!ExportAccess.requireAllFiles(context, prefs)) {
      message = BackupMessage(title = ExportAccess.DENY_TITLE, body = ExportAccess.DENY_BODY)
      return
    }
    busy = section
    scope.launch {
      // 先打包:它的内容两种落地方式都要用(直写 / 暂存给选择器)
      val prepared = runCatching {
        withContext(Dispatchers.IO) {
          BackupService.prepare(context, section, selectedIds = selectedIds)
        }
      }
      val archive = prepared.getOrElse { e ->
        busy = null
        message = BackupMessage("导出失败", e.message ?: "未知错误")
        return@launch
      }

      val target = withContext(Dispatchers.IO) { OutputPathSetting.current(context) }
      if (target != null) {
        val written = withContext(Dispatchers.IO) {
          runCatching { OutputPath.write(target, archive.fileName, archive.content) }
        }
        if (written.isSuccess) {
          // 写盘结束才放开按钮:中途放开再点一次会多写出一份
          busy = null
          message = BackupMessage(
            title = "导出完成",
            body = archive.counts.summary(),
            warning = if (archive.usageMissing) "用量记录读取失败,此备份不包含用量记录" else null,
            detail = "已保存到默认路径:\n${written.getOrThrow().absolutePath}"
          )
          return@launch
        }
        // 目录在设定之后被删了 / 权限被撤 / 空间不够:退回选择器,别让这次导出白点
        fellBack = true
      }

      // 暂存到磁盘再交给选择器:选择器占前台时进程可能被杀(见 [BackupDrafts])
      val staged = runCatching {
        withContext(Dispatchers.IO) { BackupDrafts.stage(context, archive) }
      }
      staged.fold(
        onSuccess = { file ->
          runCatching { exportLauncher.launch(file.name) }.onFailure { e ->
            BackupDrafts.clear(context)
            fellBack = false
            busy = null
            message = BackupMessage("导出失败", e.message ?: "打不开文件选择器")
          }
        },
        onFailure = { e ->
          BackupDrafts.clear(context)
          fellBack = false
          busy = null
          message = BackupMessage("导出失败", e.message ?: "未知错误")
        }
      )
    }
  }

  /**
   * 点「导出」:聊天记录与角色卡先弹选择面板选一个角色,其它两类整类带走。
   *
   * 候选列表要读盘,所以这里先亮「忙碌」再读,读完才弹面板 ——
   * 否则从点击到面板出现的那一瞬什么都没有发生,用户会以为没点上。
   */
  fun requestExport(section: BackupSection) {
    if (busy != null) return
    if (section != BackupSection.Chats && section != BackupSection.Characters) {
      startExport(section)
      return
    }
    busy = section
    scope.launch {
      val outcome = runCatching {
        withContext(Dispatchers.IO) { BackupService.pickList(context, section) }
      }
      busy = null
      outcome.fold(
        onSuccess = { items -> picker = PickRequest(section, items) },
        onFailure = { e -> message = BackupMessage("无法读取列表", e.message ?: "未知错误") }
      )
    }
  }

  // 导入:系统的「打开文件」选择器挑一份备份(可以是别的设备 / 别的位置上的)
  val importLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    busy = null
    scope.launch {
      val outcome = runCatching {
        withContext(Dispatchers.IO) {
          val document = BackupFiles.document(context, uri)
          PendingRestore(document, BackupService.preview(document))
        }
      }
      outcome.fold(
        onSuccess = { pending = it },
        onFailure = { e ->
          message = BackupMessage(
            "无法打开该文件",
            when (e) {
              is BackupFormatException -> e.message ?: "它可能不是本应用的备份文件"
              else -> e.message ?: "它可能不是本应用的备份文件"
            }
          )
        }
      )
    }
  }

  fun startImport() {
    if (busy != null) return
    runCatching { importLauncher.launch(BackupFiles.PICKER_TYPES) }.onFailure { e ->
      message = BackupMessage("无法打开文件选择器", e.message ?: "未知错误")
    }
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "数据备份", onBack = onBack)
    Column(
      Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      // 说明行:导出直接写进当前保存目录(设定过的 / 默认的 Download),不再弹选择器
      Text(
        "备份文件是明文 .json,不加密。",
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary
      )
      Spacer(Modifier.height(2.dp))
      Text(
        "保存位置:",
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary
      )
      // 路径是数据不翻译,单独一行给出来,用户一眼能看出会不会存到别处
      OutputPathSetting.current(context)?.let { dir ->
        Text(
          dir.absolutePath,
          Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
          fontSize = 11.sp,
          color = AppTheme.colors.more
        )
      }
      Spacer(Modifier.height(10.dp))

      SectionCard(
        title = BackupSection.Chats.label,
        subtitle = "按角色导出,记忆随聊天记录一起带走",
        icon = R.drawable.ui_backup_history,
        summary = "当前共有 ${stats.chats} 条聊天记录(共 ${stats.messages} 条消息)。",
        // 记忆没有单独的卡片了:把它有多少条写在这里,用户才知道跟着走的是什么
        note = "当前共有 ${stats.memories} 条记忆(${stats.memoryOwners} 个角色)。",
        busy = busy == BackupSection.Chats,
        onExport = { requestExport(BackupSection.Chats) },
        onImport = { startImport() },
      )

      Spacer(Modifier.height(12.dp))

      SectionCard(
        title = BackupSection.Characters.label,
        subtitle = "备份与恢复角色卡配置",
        icon = R.drawable.ui_dev_character,
        summary = "当前共有 ${stats.characters} 个角色卡。",
        busy = busy == BackupSection.Characters,
        onExport = { requestExport(BackupSection.Characters) },
        onImport = { startImport() },
      )

      Spacer(Modifier.height(12.dp))

      SectionCard(
        title = BackupSection.ApiKeys.label,
        subtitle = "备份与恢复所有模型设置,包括 API 密钥和参数",
        icon = R.drawable.ui_backup_model,
        summary = "当前共有 ${stats.apiKeys} 个模型配置。",
        busy = busy == BackupSection.ApiKeys,
        onExport = { startExport(BackupSection.ApiKeys) },
        onImport = { startImport() },
      )

      Spacer(Modifier.height(12.dp))

      // 整包:不分类,把本机所有数据一起打走 —— 换机搬数据用,平时导一类就够
      SectionCard(
        title = BackupSection.Full.label,
        subtitle = "把本机全部数据打成一份,换机时用",
        icon = R.drawable.ui_backup_memory,
        summary = "会把 ${stats.characters} 个角色、${stats.chats} 个会话" +
          "(${stats.messages} 条消息)与 ${stats.apiKeys} 个模型配置一起打包。",
        // 自己的名片不属于任何角色卡,单独说一句,否则用户不知道昵称与头像也在这份文件里
        note = "还会带上你自己的头像、昵称、签名与在线状态。",
        busy = busy == BackupSection.Full,
        onExport = { startExport(BackupSection.Full) },
        onImport = { startImport() },
      )
    }
  }

  message?.let { current ->
    AlertDialog(
      onDismissRequest = { message = null },
      confirmButton = {
        Text(
          "好",
          Modifier
            .clickable { message = null }
            .padding(horizontal = 12.dp, vertical = 8.dp),
          fontSize = 15.sp,
          color = AppTheme.colors.iconCurrent
        )
      },
      title = { Text(current.title, fontSize = 16.sp, color = AppTheme.colors.textPrimary) },
      text = {
        Column {
          Text(current.body, fontSize = 13.sp, color = AppTheme.colors.textSecondary)
          current.warning?.let { warning ->
            Text(warning, fontSize = 13.sp, color = AppTheme.colors.textSecondary)
          }
          current.detail?.let { detail ->
            Spacer(Modifier.height(8.dp))
            Text(detail, fontSize = 13.sp, color = AppTheme.colors.textSecondary)
          }
        }
      }
    )
  }

  // 导出选择面板:选好之后只导出那一个角色 / 会话
  val request = picker
  if (request != null) {
    ExportPickerDialog(
      title = "导出${request.section.label}",
      items = request.items,
      // 会话每行要一句副标题(最后一条消息);角色卡只看名字与头像
      previewFallback = if (request.section == BackupSection.Chats) "还没有聊天记录" else "",
      busy = busy == request.section,
      onDismiss = { if (busy == null) picker = null },
      onConfirm = { item ->
        picker = null
        startExport(request.section, setOf(item.id))
      }
    )
  }

  val target = pending
  if (target != null) {
    RestoreDialog(
      item = target,
      onDismiss = { pending = null },
      onDone = { title, body ->
        pending = null
        message = BackupMessage(title, body)
        refreshStats()
        // 磁盘上的数据已经变了,让 ViewModel 重新读一遍
        onRestored()
      }
    )
  }
}

private class BackupMessage(
  val title: String,
  val body: String,
  /** 次一级的说明(如保存到了哪里),正常颜色。 */
  val detail: String? = null,
  val warning: String? = null,
)

/** 已经读好候选、正等用户勾选的一份导出请求。 */
private class PickRequest(
  val section: BackupSection,
  val items: List<BackupPickItem>,
)

/** 已经读出来、等用户确认要不要恢复的一份文件。 */
private class PendingRestore(
  val document: BackupDocument,
  val preview: BackupPreview,
)

/** 一张卡片:图标 + 标题 + 副标题 + 现在有多少条 + 导出/导入按钮。 */
@Composable
private fun SectionCard(
  title: String,
  subtitle: String,
  @DrawableRes icon: Int,
  summary: String,
  /** 主数字下面的一句补充(如记忆条数),没有就不显示。 */
  note: String? = null,
  busy: Boolean,
  onExport: () -> Unit,
  onImport: () -> Unit,
) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AppTheme.colors.listItem)
      .border(1.dp, AppTheme.colors.chatListDivider, RoundedCornerShape(16.dp))
      .padding(16.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier
          .size(44.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.iconCurrent.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          painterResource(icon),
          contentDescription = null,
          Modifier.size(24.dp),
          tint = AppTheme.colors.iconCurrent
        )
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = AppTheme.colors.textPrimary)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
      }
    }
    Spacer(Modifier.height(16.dp))
    Text(summary, fontSize = 15.sp, color = AppTheme.colors.textPrimary)
    note?.let {
      Spacer(Modifier.height(4.dp))
      Text(it, fontSize = 13.sp, color = AppTheme.colors.textSecondary)
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth()) {
      // 「导出 / 导入」各自占一半:两个按钮一样大,手指不用瞄准
      PillButton(
        text = if (busy) "正在导出..." else "导出",
        icon = R.drawable.ui_download_tray,
        modifier = Modifier.weight(1f),
        enabled = !busy,
        onClick = onExport
      )
      Spacer(Modifier.width(12.dp))
      PillButton(
        text = "导入",
        icon = R.drawable.ui_backup_upload,
        modifier = Modifier.weight(1f),
        enabled = !busy,
        onClick = onImport
      )
    }
  }
}

/** 卡片里的按钮:浅色底 + 同色图标与文字,危险操作用红色传 [tint]。 */
@Composable
private fun PillButton(
  text: String,
  @DrawableRes icon: Int,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tint: Color = AppTheme.colors.iconCurrent,
  onClick: () -> Unit
) {
  val content = if (enabled) tint else AppTheme.colors.textSecondary
  Box(
    modifier
      .clip(RoundedCornerShape(12.dp))
      .background(if (enabled) tint.copy(alpha = 0.12f) else AppTheme.colors.chatListDivider)
      .clickable(enabled = enabled, onClick = onClick)
      .padding(vertical = 12.dp),
    contentAlignment = Alignment.Center
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        painterResource(icon),
        contentDescription = null,
        Modifier.size(18.dp),
        tint = content
      )
      Spacer(Modifier.width(8.dp))
      Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = content)
    }
  }
}

/**
 * 恢复确认框:选合并 / 覆盖 → 执行。
 *
 * 备份是明文,没有口令要输;但「合并」会改动本机数据,所以仍要用户看一眼内容再点确认。
 */
@Composable
private fun RestoreDialog(
  item: PendingRestore,
  onDismiss: () -> Unit,
  onDone: (title: String, body: String) -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var mode by remember { mutableStateOf(RestoreMode.Merge) }
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  val preview = item.preview

  fun startRestore() {
    if (busy) return
    busy = true
    error = null
    scope.launch {
      val outcome = runCatching {
        withContext(Dispatchers.IO) { BackupService.restore(context, item.document, mode) }
      }
      busy = false
      outcome.fold(
        onSuccess = { result -> onDone("${mode.label}完成", result.summary()) },
        onFailure = { e ->
          error = when (e) {
            is BackupFormatException -> e.message ?: "备份文件不合法"
            else -> e.message ?: "恢复失败"
          }
        }
      )
    }
  }

  AlertDialog(
    onDismissRequest = { if (!busy) onDismiss() },
    title = { Text("导入${preview.section.label}", fontSize = 16.sp, color = AppTheme.colors.textPrimary) },
    text = {
      Column {
        Text(
          preview.exportedAt,
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary
        )
        Spacer(Modifier.height(2.dp))
        // 版本单独一行:拼成「时间 · 应用版本 X」后整串查不到翻译表
        Text(
          "应用版本 ${preview.appVersion.ifEmpty { "未知" }}",
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary
        )
        Spacer(Modifier.height(4.dp))
        Text(preview.counts.summary(), fontSize = 13.sp, color = AppTheme.colors.textPrimary)
        Spacer(Modifier.height(12.dp))
        Text("恢复方式", fontSize = 13.sp, color = AppTheme.colors.textSecondary)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
          RestoreMode.entries.forEach { candidate ->
            val selected = candidate == mode
            Box(
              Modifier
                .weight(1f)
                .padding(end = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(
                  if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.bottomBar
                )
                .clickable(enabled = !busy) { mode = candidate }
                .padding(vertical = 8.dp),
              contentAlignment = Alignment.Center
            ) {
              Text(
                candidate.label,
                fontSize = 14.sp,
                color = if (selected) AppTheme.colors.onFab else AppTheme.colors.textPrimary
              )
            }
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          when (preview.section) {
            BackupSection.Characters -> when (mode) {
              RestoreMode.Merge -> "合并:保留本机已有角色,补充备份里多出来的;同 id 的角色以备份为准"
              RestoreMode.Replace -> "覆盖:本机多出来的角色会被清掉,只留备份里的角色卡"
            }
            BackupSection.Chats -> when (mode) {
              RestoreMode.Merge -> "合并:保留本机会话,只补充备份里多出来的消息;本机还没总结过记忆的角色会补上备份里的记忆"
              RestoreMode.Replace -> "覆盖:本机多出来的会话会被清掉,只留备份里的聊天记录;备份里没带记忆的会话,本机记忆也会清掉"
            }
            BackupSection.Memories -> when (mode) {
              RestoreMode.Merge -> "合并:只补本机还没有记忆的角色,已有记忆保持不动"
              RestoreMode.Replace -> "覆盖:本机所有角色的记忆都会被替换成备份里的内容"
            }
            BackupSection.ApiKeys -> when (mode) {
              RestoreMode.Merge -> "合并:保留本机配置,补充备份里多出来的;同 id 的配置以备份为准"
              RestoreMode.Replace -> "覆盖:本机多出来的配置会被清掉,只留备份里的模型配置"
            }
            BackupSection.Full -> when (mode) {
              // 自己的名片只有一份,合并与覆盖都直接以备份为准 —— 这一点得写在用户点确认之前
              RestoreMode.Merge -> "合并:保留本机全部数据,只补充备份里多出来的角色、消息与配置;" +
                "你自己的头像、昵称、签名与在线状态会换成备份里的。覆盖模式也不会清空本机用量。本机调用流水或未计量事件非空时跳过用量恢复;仅前台采样非空时保留采样并恢复用量。备份缺少用量时保留本机数据"
              RestoreMode.Replace -> "覆盖:本机的角色卡、聊天记录(含记忆)与模型配置会被备份内容整份替换;" +
                "你自己的头像、昵称、签名与在线状态也会换成备份里的。覆盖模式也不会清空本机用量。本机调用流水或未计量事件非空时跳过用量恢复;仅前台采样非空时保留采样并恢复用量。备份缺少用量时保留本机数据"
            }
          },
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary
        )
        error?.let {
          Spacer(Modifier.height(8.dp))
          Text(it, fontSize = 12.sp, color = AppTheme.colors.badge)
        }
      }
    },
    confirmButton = {
      Text(
        if (busy) "正在恢复..." else "恢复",
        Modifier
          .clickable(enabled = !busy) { startRestore() }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 15.sp,
        color = if (busy) AppTheme.colors.more else AppTheme.colors.iconCurrent
      )
    },
    dismissButton = {
      Text(
        "取消",
        Modifier
          .clickable(enabled = !busy, onClick = onDismiss)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 15.sp,
        color = AppTheme.colors.textSecondary
      )
    }
  )
}
