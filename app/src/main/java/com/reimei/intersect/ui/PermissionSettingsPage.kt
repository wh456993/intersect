package com.reimei.intersect.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.TextButton
import com.reimei.intersect.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.reimei.intersect.PREFS_NAME
import com.reimei.intersect.PermTask
import com.reimei.intersect.canRequestNotificationPermission
import com.reimei.intersect.confirmBatteryUnrestricted
import com.reimei.intersect.isBatteryConfirmed
import com.reimei.intersect.isIgnoringBatteryOptimizations
import com.reimei.intersect.isTaskDone
import com.reimei.intersect.launchTaskGuide
import com.reimei.intersect.notificationsEnabled
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 「权限」页:设置页里 [SettingsPage] 的二级入口。
 *
 * 四项与激活流程里的权限任务表是同一份([PermTask]),判定与跳转也复用同一套函数
 * (isTaskDone / launchTaskGuide),所以这里显示的「已开启」与开屏页的勾选状态永远一致;
 * 从系统页返回时靠 ON_RESUME 重新判定,不会出现「在系统里给了权限、回来还写着未开启」。
 *
 * 与开屏页的区别只在呈现:这里是设置项列表,每行右侧直接给出当前状态,点一下跳系统页。
 */
@Composable
fun PermissionSettingsPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

  // 每次从系统授权页返回都重新校验一遍(与激活页同一套做法)
  var checkStamp by remember { mutableStateOf(0) }
  // 刚打开过电池设置页,回来后若仍检测不到就请用户确认一下
  var awaitingBatteryReturn by remember { mutableStateOf(false) }
  var showBatteryConfirm by remember { mutableStateOf(false) }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        checkStamp++
        if (awaitingBatteryReturn) {
          awaitingBatteryReturn = false
          // MIUI / 澎湃 OS 的省电策略读不到,检测不到时让用户自己确认
          if (!context.isIgnoringBatteryOptimizations() && !context.isBatteryConfirmed(prefs)) {
            showBatteryConfirm = true
          }
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val doneStates = remember(checkStamp) {
    PermTask.entries.associateWith { context.isTaskDone(prefs, it) }
  }

  val notificationLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission()
  ) { granted ->
    checkStamp++
    // 用户拒绝、或系统根本没弹窗(旧 targetSdk)时,直接落到通知设置页
    if (!granted && !context.notificationsEnabled()) {
      context.launchTaskGuide(prefs, PermTask.Notifications)
    }
  }

  val guide: (PermTask) -> Unit = { task ->
    when {
      // 只有 targetSdk >= 33 的应用才能用运行时弹窗,否则弹不出来也没提示
      task == PermTask.Notifications && context.canRequestNotificationPermission() ->
        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

      task == PermTask.Battery -> {
        // 去电池页时挂上标记,回来才能知道该不该问用户「已经开启了吗」
        if (context.launchTaskGuide(prefs, task)) {
          awaitingBatteryReturn = true
        } else {
          // 这台机器没有可打开的相关页面,直接请用户确认
          showBatteryConfirm = true
        }
      }

      else -> context.launchTaskGuide(prefs, task)
    }
    checkStamp++
  }

  if (showBatteryConfirm) {
    AlertDialog(
      onDismissRequest = { showBatteryConfirm = false },
      title = { Text("已经开启电池无限制了吗?") },
      confirmButton = {
        TextButton(onClick = {
          context.confirmBatteryUnrestricted(prefs)
          showBatteryConfirm = false
          checkStamp++
        }) { Text("已开启") }
      },
      dismissButton = {
        TextButton(onClick = { showBatteryConfirm = false }) { Text("还没开启") }
      }
    )
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "权限", onBack = onBack)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      SettingsGroup {
        PermTask.entries.forEachIndexed { index, task ->
          if (index > 0) SettingsDivider()
          val done = doneStates[task] == true
          SettingsRow(
            title = task.title,
            value = if (done) grantedLabel(task) else NOT_GRANTED,
            valueColor = if (done) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
            onClick = { guide(task) }
          )
        }
      }
    }
  }
}

/** 未授权时右侧的文案。 */
private const val NOT_GRANTED = "未开启"

/** 已授权时右侧的文案:自启动查不到真实状态,只说「已设置」,不说「已开启」。 */
private fun grantedLabel(task: PermTask): String =
  if (task == PermTask.AutoStart) "已设置" else "已开启"
