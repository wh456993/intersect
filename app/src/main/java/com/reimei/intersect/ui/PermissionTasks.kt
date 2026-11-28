package com.reimei.intersect.ui

import android.Manifest
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.AlertDialog
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.reimei.intersect.PermTask
import com.reimei.intersect.canRequestNotificationPermission
import com.reimei.intersect.confirmBatteryUnrestricted
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.isBatteryConfirmed
import com.reimei.intersect.isIgnoringBatteryOptimizations
import com.reimei.intersect.isTaskDone
import com.reimei.intersect.launchTaskGuide
import com.reimei.intersect.notificationsEnabled

/**
 * 权限任务表的运行时状态:开屏页的勾选、设置页的状态列,用的都是同一份。
 *
 * 四项授权见 [PermTask];判定走 `isTaskDone`,跳转走 `launchTaskGuide`。
 * 「已开启 / 未开启」与开屏页的勾选因此永远一致:两边都只读这里的 [doneStates]。
 */
@Immutable
internal class PermissionTasksState(
  val doneStates: Map<PermTask, Boolean>,
  val allDone: Boolean,
  val unfinished: Int,
  val batteryConfirmVisible: Boolean,
  val onGuide: (PermTask) -> Unit,
  val onBatteryConfirm: () -> Unit,
  val onBatteryDismiss: () -> Unit,
)

/**
 * 取/维护权限任务表状态。
 *
 * 每次从系统授权页返回都靠 ON_RESUME 重新校验一遍,已授权的项自动打勾;
 * 电池那项是例外 —— MIUI / 澎湃 OS 的省电策略读不到系统白名单,
 * 从电池设置页回来若仍检测不到,就弹一次让用户自己确认。
 */
@Composable
internal fun rememberPermissionTasks(prefs: SharedPreferences): PermissionTasksState {
  val context = LocalContext.current
  // 校验戳:每次变化都重新算一遍 doneStates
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

  return PermissionTasksState(
    doneStates = doneStates,
    allDone = doneStates.values.all { it },
    unfinished = doneStates.values.count { !it },
    batteryConfirmVisible = showBatteryConfirm,
    onGuide = guide,
    onBatteryConfirm = {
      context.confirmBatteryUnrestricted(prefs)
      showBatteryConfirm = false
      checkStamp++
    },
    onBatteryDismiss = { showBatteryConfirm = false },
  )
}

/** 「已经开启电池无限制了吗?」:系统白名单读不到时由用户自己确认。 */
@Composable
internal fun BatteryConfirmDialog(state: PermissionTasksState) {
  if (!state.batteryConfirmVisible) return
  AlertDialog(
    onDismissRequest = state.onBatteryDismiss,
    title = { Text("已经开启电池无限制了吗?") },
    confirmButton = {
      TextButton(onClick = state.onBatteryConfirm) { Text("已开启") }
    },
    dismissButton = {
      TextButton(onClick = state.onBatteryDismiss) { Text("还没开启") }
    }
  )
}
