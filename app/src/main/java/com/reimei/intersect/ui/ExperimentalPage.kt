package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.reimei.intersect.data.FriendsStore
import com.reimei.intersect.data.User
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 「实验性功能」页:设置页里 [SettingsPage] 的第二级入口。
 *
 * 前置模型可在此配置,尚未实现的项目标记为待开发。
 * 「记忆修复」需要作用在一个具体角色上,所以这一行先选角色,再打开修复弹窗
 * (真正的流水线在 [com.reimei.intersect.data.memory.MemoryRepair])。
 */
@Composable
fun ExperimentalPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
  /** 记忆被修复 / 回滚后通知外层(让聊天页与记忆库页按版本号重读)。 */
  onMemoryChanged: () -> Unit = {},
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  var showPreModel by remember { mutableStateOf(false) }
  /** 角色选择弹窗;选中后 [repairFriend] 非空,修复弹窗就开着。 */
  var repairPick by remember { mutableStateOf(false) }
  var repairFriend by remember { mutableStateOf<User?>(null) }
  val friends = remember(repairPick) { if (repairPick) FriendsStore.load(context) else emptyList() }

  Box(modifier.fillMaxSize()) {
  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "实验性功能", onBack = onBack)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      SettingsGroup {
        SettingsRow(title = t("前置模型"), onClick = { showPreModel = true })
        SettingsDivider()
        SettingsRow(title = "记忆修复", value = "选择角色", onClick = { repairPick = true })
        SettingsDivider()
        SettingsRow(title = "动态触卡", value = NOT_READY, onClick = { notReadyToast(context) })
        SettingsDivider()
        SettingsRow(title = "TTS", value = NOT_READY, onClick = { notReadyToast(context) })
        SettingsDivider()
        SettingsRow(title = "表情包", value = NOT_READY, onClick = { notReadyToast(context) })
        SettingsDivider()
        SettingsRow(title = "人物管理器", value = NOT_READY, onClick = { notReadyToast(context) })
      }
    }
  }
  if (repairPick) {
    AlertDialog(
      onDismissRequest = { repairPick = false },
      title = { Text(t("记忆修复:选择角色")) },
      text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
          if (friends.isEmpty()) Text(t("还没有任何角色。"))
          friends.forEach { friend ->
            TextButton(onClick = {
              repairPick = false
              repairFriend = friend
            }) { Text(friend.name.ifBlank { "未命名" }) }
          }
        }
      },
      confirmButton = { TextButton(onClick = { repairPick = false }) { Text(t("取消")) } },
    )
  }
  repairFriend?.let { friend ->
    MemoryRepairSheet(
      friendId = friend.id,
      onClose = { repairFriend = null },
      onChanged = onMemoryChanged,
    )
  }
  SlideOverlay(payload = Unit.takeIf { showPreModel }) {
    PreModelSettingsPage(onBack = { showPreModel = false })
  }
  }
}
