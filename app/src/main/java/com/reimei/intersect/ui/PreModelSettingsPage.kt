package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiKeyStore
import com.reimei.intersect.data.world.PreModelConfig
import com.reimei.intersect.data.world.PreModelMode
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 「前置模型」设置页(设置 → 实验性功能 → 前置模型)。
 * 关闭或每轮分析,以及 API KEY 的选择,改完即生效。
 * 启用后在主模型请求之前运行。
 *
 * **出厂是关闭**:默认一次请求都不发,也不花钱。
 */
@Composable
fun PreModelSettingsPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  // 列表不长,进页面读一次即可(改 KEY 要去 API KEY 管理,回来会重新组合这一页)
  val keys = remember { ApiKeyStore.load(context) }
  var showKey by remember { mutableStateOf(false) }
  var showHelp by remember { mutableStateOf(false) }

  Box(modifier.fillMaxSize()) {
    Column(
      Modifier
        .fillMaxSize()
        .blockTouchesThrough()
        .background(AppTheme.colors.background)
    ) {
      TitleBar(title = t("前置模型"), onBack = onBack)
      Column(
        Modifier
          .fillMaxWidth()
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 12.dp)
      ) {
        Box(Modifier.fillMaxWidth()) {
          Text(
            text = t("什么是前置模型?"),
            modifier = Modifier.clickable { showHelp = true }.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            fontSize = 12.sp,
            color = AppTheme.colors.textSecondary.copy(alpha = 0.7f)
          )
          DropdownMenu(expanded = showHelp, onDismissRequest = { showHelp = false }) {
            Column(Modifier.fillMaxWidth(0.9f).padding(16.dp)) {
              Hint(t("关闭:不跑前置模型,一次请求都不发。"))
              Hint(t("每轮分析:每次主模型请求前运行,会产生额外请求。"))
              Hint(t("前置结果经程序校验后用于本轮聊天;请求或解析失败时继续主聊天。"))
              Hint(t("没有可用的 API KEY 时不会运行。"))
            }
          }
        }

        SettingsGroupGap()

        // 关闭 / 每轮分析。
        SettingsGroup {
          ModeRow(PreModelMode.Off)
          ChoiceDivider()
          ModeRow(PreModelMode.EveryRound)
        }

        SettingsGroupGap()

        // 选择 API KEY。
        SettingsGroup {
          SettingsRow(
            title = t("API KEY"),
            value = keyLabel(keys, PreModelConfig.apiKeyId),
            onClick = { showKey = true }
          )
        }
        Spacer(Modifier.height(8.dp))
      }
    }

    SlideOverlay(payload = Unit.takeIf { showKey }) {
      ChoicePage(
        title = t("API KEY"),
        options = buildList {
          add(
            ChoiceOption(
              title = t("跟随会话"),
              selected = PreModelConfig.apiKeyId == null,
              onClick = { PreModelConfig.setApiKeyId(context, null) }
            )
          )
          keys.forEach { key ->
            add(
              ChoiceOption(
                title = key.name,
                selected = PreModelConfig.apiKeyId == key.id,
                onClick = { PreModelConfig.setApiKeyId(context, key.id) }
              )
            )
          }
        },
        onBack = { showKey = false }
      )
    }
  }
}

/** 说明卡里的一行灰字。 */
@Composable
private fun Hint(text: String) {
  Text(text, fontSize = 13.sp, color = AppTheme.colors.textSecondary)
  Spacer(Modifier.height(6.dp))
}

/** 一行模式选项:选中即生效,不需要再点保存。 */
@Composable
private fun ModeRow(mode: PreModelMode) {
  val context = LocalContext.current
  ChoiceRow(
    title = t(mode.label),
    selected = PreModelConfig.mode == mode,
    onClick = { PreModelConfig.setMode(context, mode) }
  )
}

/** 当前 API KEY 的显示名:跟随会话时直接说明它跟着主模型走。 */
private fun keyLabel(keys: List<ApiKey>, apiKeyId: String?): String {
  if (apiKeyId == null) return t("跟随会话")
  return keys.firstOrNull { it.id == apiKeyId }?.name ?: t("跟随会话")
}
