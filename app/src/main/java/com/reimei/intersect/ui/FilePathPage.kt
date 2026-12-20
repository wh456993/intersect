package com.reimei.intersect.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Icon
import com.reimei.intersect.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.reimei.intersect.PREFS_NAME
import com.reimei.intersect.PermTask
import com.reimei.intersect.R
import com.reimei.intersect.data.OutputPath
import com.reimei.intersect.data.OutputPathSetting
import com.reimei.intersect.hasAllFilesAccess
import com.reimei.intersect.i18n.t
import com.reimei.intersect.launchTaskGuide
import com.reimei.intersect.ui.theme.AppTheme
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「文件默认路径」页(设置里的二级页)。
 *
 * 本应用申请了「所有文件访问权限」,所以保存位置不必被限制在下载目录:用户在这里指一个文件夹,
 * 之后导出备份 / 用量 / 开发日志就直接写进去,不再每次弹系统选择器([com.reimei.intersect.data.OutputPathSetting])。
 *
 * 三种设定方式:
 * - [DirectoryBrowser] 逐层进目录(从共享存储根开始,「上一级」停在根上,不让人上到 /storage);
 * - 手动输入绝对路径(给 SD 卡这类挂载点名不在共享存储里的位置用);
 * - 清除设定,回到默认的 Download/intersect 目录。
 *
 * 未设定时导出直接写进 `Download/intersect`(主目录下下载文件夹里的 intersect 子目录),不再弹选择器;
 * 设定值会落盘([OutputPathSetting]),下次启动照样生效。
 *
 * P0 —— 这一页同时是**文件权限管理页**:目录授权状态查看 / 去授权 / 修改保存位置都在这里。
 * 首次进来先把默认目录 `Download/intersect` 建出来;建不出来(没授权)就在顶部提示去授权。
 * 修改保存位置时若还没授权,先引导授权再继续 —— 没权限选了也写不进去。
 */
@Composable
fun FilePathPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

  var browsing by remember { mutableStateOf<File?>(null) }
  var editing by remember { mutableStateOf(false) }
  var notice by remember { mutableStateOf<String?>(null) }

  // 从系统授权页返回时要重新判定,否则刚给完「所有文件访问权限」回来这一页还写着没有
  var checkStamp by remember { mutableStateOf(0) }
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) checkStamp++
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  val hasAllFiles = remember(checkStamp) { context.hasAllFilesAccess() }
  // 没授权时先去把默认目录建出来(建不出来就是 null → 顶部提示去授权)
  val defaultReady = remember(checkStamp) { OutputPathSetting.ensureDefaultDir() != null }
  // P0 —— 修改保存位置时才按需要权限:没授权就引导去授权,不直接让用户白选一场
  val ensureAccess: () -> Boolean = {
    if (hasAllFiles) {
      true
    } else {
      toast(context, "还没有文件访问权限,请先授权")
      context.launchTaskGuide(prefs, PermTask.AllFiles)
      false
    }
  }

  val directory = browsing
  if (directory != null) {
    DirectoryBrowser(
      start = directory,
      onCancel = { browsing = null },
      onPick = { dir ->
        if (!ensureAccess()) {
          browsing = null
        } else {
          val reason = OutputPathSetting.set(context, dir.absolutePath)
          browsing = null
          if (reason == null) toast(context, "已保存到这个文件夹") else notice = reason
        }
      }
    )
    return
  }

  BackHandler { onBack() }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "文件默认路径", onBack = onBack)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      // P0 —— 目录授权状态:查看 / 授权都在这一页(没授权时修改保存位置会被引导回来)
      SettingsGroup {
        Column(Modifier.padding(16.dp)) {
          Text("文件访问授权", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
          Spacer(Modifier.height(6.dp))
          Text(
            if (hasAllFiles) "已授权" else "未授权",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = if (hasAllFiles) AppTheme.colors.textPrimary else AppTheme.colors.badge
          )
        }
        if (!hasAllFiles) {
          SettingsDivider()
          PathActionRow(title = "去授权") {
            context.launchTaskGuide(prefs, PermTask.AllFiles)
          }
        }
      }
      SettingsGroupGap()

      // 没拿到「所有文件访问权限」时才需要提一句:没有它,浏览器可能连读都读不到,
      // 默认的 Download/intersect 也建不出来
      if (!hasAllFiles || !defaultReady) {
        SettingsGroup {
          Column(Modifier.padding(16.dp)) {
            Text(
              "还没拿到「所有文件访问权限」,现在可能浏览不到全部文件夹。",
              fontSize = 13.sp,
              lineHeight = 19.sp,
              color = AppTheme.colors.badge
            )
            Spacer(Modifier.height(12.dp))
            PathButton("去授权", filled = true) {
              context.launchTaskGuide(prefs, PermTask.AllFiles)
            }
          }
        }
        SettingsGroupGap()
      }

      // 当前设定 + 三种改法
      SettingsGroup {
        Column(Modifier.padding(16.dp)) {
          Text("当前路径", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
          Spacer(Modifier.height(6.dp))
          val configured = OutputPathSetting.path
          // 未设定时显示的是真正会被写进去的那个目录(Download/intersect),不是空着一行
          val shown = OutputPathSetting.current(context)?.absolutePath ?: configured
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              shown.ifEmpty { "没有可写的文件夹" },
              fontSize = 14.sp,
              lineHeight = 20.sp,
              color = if (shown.isEmpty()) AppTheme.colors.badge else AppTheme.colors.textPrimary
            )
            if (configured.isEmpty() && shown.isNotEmpty()) {
              Spacer(Modifier.width(6.dp))
              Text("默认", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
            }
          }
        }
        SettingsDivider()
        // 起始位置:当前保存目录能写就接着往里选,否则从共享存储根开始
        PathActionRow(title = "选择文件夹") {
          val current = OutputPathSetting.current(context)
          browsing = current?.takeIf { OutputPath.canWrite(it) } ?: OutputPath.root()
        }
        SettingsDivider()
        PathActionRow(title = "手动输入路径") { editing = true }
        if (OutputPathSetting.path.isNotEmpty()) {
          SettingsDivider()
          PathActionRow(title = "清除设定", tint = AppTheme.colors.badge) {
            OutputPathSetting.clear(context)
            toast(context, "已清除设定,导出会直接写进 Download/intersect")
          }
        }
      }
    }
  }

  if (editing) {
    PathInputDialog(
      initial = OutputPathSetting.path,
      onDismiss = { editing = false },
      onConfirm = { text ->
        if (!ensureAccess()) {
          null
        } else {
          val reason = OutputPathSetting.set(context, text)
          if (reason == null) {
            editing = false
            toast(context, "已保存到这个文件夹")
          }
          reason
        }
      }
    )
  }

  val reason = notice
  if (reason != null) {
    AlertDialog(
      onDismissRequest = { notice = null },
      confirmButton = {
        Text(
          "好",
          Modifier
            .clickable { notice = null }
            .padding(horizontal = 12.dp, vertical = 8.dp),
          fontSize = 15.sp,
          color = AppTheme.colors.iconCurrent
        )
      },
      title = { Text("这个路径用不了", fontSize = 16.sp, color = AppTheme.colors.textPrimary) },
      text = { Text(reason, fontSize = 13.sp, color = AppTheme.colors.textSecondary) }
    )
  }
}

/** 一行可点的动作(和设置页的 [SettingsRow] 同一个样子,只是不需要右侧的值)。 */
@Composable
private fun PathActionRow(
  title: String,
  tint: Color = AppTheme.colors.iconCurrent,
  enabled: Boolean = true,
  onClick: () -> Unit
) {
  Row(
    Modifier
      .fillMaxWidth()
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 16.sp,
      color = if (enabled) tint else AppTheme.colors.textSecondary
    )
    Icon(
      painterResource(R.drawable.ui_chevron_right),
      contentDescription = null,
      Modifier.size(14.dp),
      tint = AppTheme.colors.more
    )
  }
}

/** 撑满一行的按钮:浅色底 + 主色文字,[filled] 时用主色底。 */
@Composable
private fun PathButton(
  text: String,
  modifier: Modifier = Modifier,
  filled: Boolean = false,
  enabled: Boolean = true,
  onClick: () -> Unit
) {
  val tint = if (enabled) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary
  Box(
    modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(
        when {
          !enabled -> AppTheme.colors.chatListDivider
          filled -> tint
          else -> tint.copy(alpha = 0.12f)
        }
      )
      .clickable(enabled = enabled, onClick = onClick)
      .padding(vertical = 12.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      text,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      color = if (filled && enabled) AppTheme.colors.onFab else tint
    )
  }
}

/**
 * 目录浏览:逐层进入子文件夹,选中当前这一层。
 *
 * 子目录列表在 IO 线程读([produceState]),目录里文件多时不会卡住首帧;
 * 「上一级」由 [OutputPath.parentOf] 决定能走到哪(停在共享存储根)。
 */
@Composable
private fun DirectoryBrowser(
  start: File,
  onCancel: () -> Unit,
  onPick: (File) -> Unit
) {
  BackHandler { onCancel() }
  var dir by remember { mutableStateOf(start) }

  val listing by produceState<BrowserListing?>(initialValue = null, key1 = dir) {
    value = withContext(Dispatchers.IO) { BrowserListing.of(dir) }
  }
  val up = remember(dir) { OutputPath.parentOf(dir) }

  Column(
    Modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "选择文件夹", onBack = onCancel)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(horizontal = 12.dp)
    ) {
      Spacer(Modifier.height(4.dp))
      Text("当前路径", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
      Spacer(Modifier.height(4.dp))
      Text(
        dir.absolutePath,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = AppTheme.colors.textPrimary
      )
      Spacer(Modifier.height(10.dp))

      if (up != null) {
        PathActionRow(title = "上一级") { dir = up }
        SettingsDivider()
      }

      val current = listing
      when {
        current == null -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
          Text("读取中...", fontSize = 13.sp, color = AppTheme.colors.textSecondary)
        }
        !current.readable -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
          Text(
            "读取不到这个文件夹,可能是权限不够",
            fontSize = 13.sp,
            color = AppTheme.colors.badge
          )
        }
        current.children.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
          Text("这里没有子文件夹", fontSize = 13.sp, color = AppTheme.colors.textSecondary)
        }
        else -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
          items(current.children, key = { it.absolutePath }) { child ->
            Row(
              Modifier
                .fillMaxWidth()
                .clickable { dir = child }
                .padding(horizontal = 4.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                child.name,
                Modifier.weight(1f),
                fontSize = 15.sp,
                color = AppTheme.colors.textPrimary
              )
              Icon(
                painterResource(R.drawable.ui_chevron_right),
                contentDescription = null,
                Modifier.size(14.dp),
                tint = AppTheme.colors.more
              )
            }
            SettingsDivider()
          }
        }
      }
    }
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
      PathButton("使用这个文件夹", filled = true) { onPick(dir) }
    }
  }
}

/** 一次目录列举:读不到(listFiles 返回 null)与「空目录」是两件事,界面上的说法也不同。 */
private class BrowserListing(
  val children: List<File>,
  val readable: Boolean
) {
  companion object {
    fun of(dir: File): BrowserListing {
      val raw = runCatching { dir.listFiles() }.getOrNull()
        ?: return BrowserListing(emptyList(), false)
      return BrowserListing(
        raw.filter { it.isDirectory }.sortedBy { it.name.lowercase(Locale.ROOT) },
        true
      )
    }
  }
}

/** 手动输入路径。确认时把校验失败的原因回填到框里,用户不用关掉重来。 */
@Composable
private fun PathInputDialog(
  initial: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> String?
) {
  var text by remember { mutableStateOf(initial) }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("手动输入路径", fontSize = 16.sp, color = AppTheme.colors.textPrimary) },
    text = {
      Column {
        Text(
          "要写完整的绝对路径,比如 /storage/emulated/0/Download/Intersect",
          fontSize = 12.sp,
          lineHeight = 18.sp,
          color = AppTheme.colors.textSecondary
        )
        Spacer(Modifier.height(10.dp))
        Box(
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(AppTheme.colors.bottomBar)
            .padding(10.dp)
        ) {
          BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            textStyle = TextStyle(fontSize = 13.sp, color = AppTheme.colors.textPrimary),
            cursorBrush = SolidColor(AppTheme.colors.iconCurrent)
          )
        }
        error?.let {
          Spacer(Modifier.height(8.dp))
          Text(it, fontSize = 12.sp, lineHeight = 17.sp, color = AppTheme.colors.badge)
        }
      }
    },
    confirmButton = {
      Text(
        "保存",
        Modifier
          .clickable { error = onConfirm(text) }
          .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 15.sp,
        color = AppTheme.colors.iconCurrent
      )
    },
    dismissButton = {
      Text(
        "取消",
        Modifier
          .clickable(onClick = onDismiss)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 15.sp,
        color = AppTheme.colors.textSecondary
      )
    }
  )
}

private fun toast(context: Context, message: String) {
  Toast.makeText(context, t(message), Toast.LENGTH_SHORT).show()
}
