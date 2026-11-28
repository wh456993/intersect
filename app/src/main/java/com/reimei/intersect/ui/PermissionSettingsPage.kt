package com.reimei.intersect.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.PREFS_NAME
import com.reimei.intersect.PermTask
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

  // 校验 / 跳转 / 电池确认框:与开屏权限页共用同一套
  val tasks = rememberPermissionTasks(prefs)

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
          val done = tasks.doneStates[task] == true
          SettingsRow(
            title = task.title,
            value = if (done) grantedLabel(task) else NOT_GRANTED,
            valueColor = if (done) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
            onClick = { tasks.onGuide(task) }
          )
        }
      }
    }
  }
  BatteryConfirmDialog(tasks)
}

/** 未授权时右侧的文案。 */
private const val NOT_GRANTED = "未开启"

/** 已授权时右侧的文案:自启动查不到真实状态,只说「已设置」,不说「已开启」。 */
private fun grantedLabel(task: PermTask): String =
  if (task == PermTask.AutoStart) "已设置" else "已开启"
