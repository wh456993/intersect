package com.reimei.intersect.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import com.reimei.intersect.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.MainViewModel
import com.reimei.intersect.R
import com.reimei.intersect.data.BackgroundSetting
import com.reimei.intersect.data.LangMode
import com.reimei.intersect.data.LangSetting
import com.reimei.intersect.data.OutputPathSetting
import com.reimei.intersect.data.ThemeMode
import com.reimei.intersect.data.ThemeSetting
import com.reimei.intersect.data.ThinkingSetting
import com.reimei.intersect.data.UiScaleSetting
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.theme.AppTheme
import java.io.File

/**
 * 「设置」页(「我 → 设置」)。
 *
 * 三张卡片自上而下,卡片之间留 8dp 空隙 —— 相邻卡片紧贴时两个圆角会在接缝处咬成
 * 一个内凹的尖角,看起来就像「下面的卡片和上面没对齐」。三张卡片同宽(都是 fillMaxWidth
 * 减掉同一个水平 padding)、同 12dp 圆角、同一水平起点,边缘才对得齐。
 * - 第一张:常驻项 —— 语言 / 主题 / 权限 / 文件默认路径四个选择页([LanguagePage] / [ThemePage] /
 *   [PermissionSettingsPage] / [FilePathPage]),末尾两个开关(后台常驻 / 从最近任务隐藏)
 *   是原有功能,新结构里没列,先留在这张卡末尾;
 * - 第二张:「实验性功能」与「开发者」入口,各自进一个二级页;
 * - 第三张:整页最后两项 —— 版本(显示真实 versionName)与隐私政策([PrivacyPolicyPage])。
 *
 * 隐私政策只在这里开:「我」页那一项已经删掉,同一份正文不再有两个平级入口。
 */
@Composable
fun SettingsPage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
  onOpenDeveloper: () -> Unit,
  /** 记忆被修复 / 回滚后通知外层(实验性功能里的「记忆修复」改的是 memory.db)。 */
  onMemoryChanged: () -> Unit = {},
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  // 语言 / 主题 / 实验性功能 / 开发者 / 隐私政策 各是一个二级页,按这些状态推入 / 退出
  var showLanguage by remember { mutableStateOf(false) }
  var showTheme by remember { mutableStateOf(false) }
  var showPermission by remember { mutableStateOf(false) }
  var showExperimental by remember { mutableStateOf(false) }
  var showDeveloper by remember { mutableStateOf(false) }
  var showPrivacy by remember { mutableStateOf(false) }
  var showFilePath by remember { mutableStateOf(false) }
  var showUiScale by remember { mutableStateOf(false) }

  // 版本号读一次即可:装上新包才会变,而装新包会重建整个进程
  val versionName = remember {
    runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()
  }

  Box(modifier.fillMaxSize()) {
    Column(
      Modifier
        .fillMaxSize()
        .blockTouchesThrough()
        .background(AppTheme.colors.background)
    ) {
      TitleBar(title = "设置", onBack = onBack)
      // 项变多了,整块内容可滚动:weight(1f) 让它在顶栏下面占满剩余高度,
      // 不用 fillMaxSize(那会让内容按父高度铺满,底部被顶出屏幕)
      Column(
        Modifier
          .fillMaxWidth()
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 12.dp)
      ) {
        // 第一张:常驻项
        SettingsGroup {
          // 语言:只显示当前值,点进去选。做成开关会逼用户在「开 / 关」和具体语言之间换算
          SettingsRow(
            title = "语言",
            value = langLabel(),
            onClick = { showLanguage = true }
          )
          SettingsDivider()
          // 主题与语言一样点进去选,不在设置页里摊开三个选项
          SettingsRow(
            title = "主题",
            value = themeLabel(),
            onClick = { showTheme = true }
          )
          SettingsDivider()
          // 权限:和开屏授权页是同一份任务表,点进去查看状态 / 补授权
          SettingsRow(title = "权限", onClick = { showPermission = true })
          SettingsDivider()
          // 文件默认路径:设了之后导出直接写进那个文件夹,不再每次弹系统选择器
          SettingsRow(
            title = "文件默认路径",
            value = filePathLabel(),
            onClick = { showFilePath = true }
          )
          SettingsDivider()
          // 调整界面:右侧只显示当前百分比,点进去是带示例聊天窗口 + 滑块的二级页 ——
          // 缩放这种事要「先看一眼再决定」,就地弹一层选项看不出效果。
          SettingsRow(
            title = "调整界面",
            value = "${UiScaleSetting.percent}%",
            onClick = { showUiScale = true }
          )
          // 这两个是本来的功能(后台服务与任务卡片),新结构里没列,先留在这张卡末尾不丢入口
          SettingsDivider()
          SettingsSwitchRow(
            title = "后台常驻",
            checked = BackgroundSetting.keepAlive,
            onCheckedChange = { BackgroundSetting.setKeepAlive(context, it) }
          )
          SettingsDivider()
          SettingsSwitchRow(
            title = "从最近任务隐藏",
            checked = BackgroundSetting.hideFromRecents,
            onCheckedChange = { BackgroundSetting.setHideFromRecents(context, it) }
          )
          SettingsDivider()
          SettingsSwitchRow(
            title = "流式输出",
            checked = com.reimei.intersect.data.StreamingSetting.enabled,
            onCheckedChange = { com.reimei.intersect.data.StreamingSetting.setEnabled(context, it) }
          )
          SettingsDivider()
          // 深度思考内容的两个显示模式二选一:点右侧的当前值就地弹一层浮层选,开二级页太重。
          // 思考本身发不发由聊天页附件面板里那个开关决定,与这里无关。
          SettingsChoiceRow(
            title = t("深度思考"),
            options = THINKING_MODE_LABELS.map { t(it) },
            selectedIndex = if (ThinkingSetting.showThinking) 0 else 1,
            onSelect = { index -> ThinkingSetting.setShowThinking(context, index == 0) }
          )
        }

        SettingsGroupGap()

        // 第二张:三个二级组的入口 —— 内容各自成页,不在设置页里摊开
        SettingsGroup {
          SettingsRow(title = "实验性功能", onClick = { showExperimental = true })
          SettingsDivider()
          SettingsRow(title = "开发者", onClick = { showDeveloper = true })
        }

        SettingsGroupGap()

        // 第三张:整页最后两项 —— 版本与隐私政策
        SettingsGroup {
          // 版本:右边显示真实版本号;应用不联网,没有在线更新检查这条通路,点了如实说明
          SettingsRow(
            title = "版本",
            value = versionName.ifEmpty { "未知" },
            onClick = {
              Toast.makeText(
                context,
                "暂不支持在线更新检查,当前版本 ${versionName.ifEmpty { "未知" }}",
                Toast.LENGTH_SHORT
              ).show()
            }
          )
          SettingsDivider()
          SettingsRow(title = "隐私政策", onClick = { showPrivacy = true })
        }
        Spacer(Modifier.height(8.dp))
      }
    }

    SlideOverlay(payload = Unit.takeIf { showLanguage }) {
      LanguagePage(onBack = { showLanguage = false })
    }
    SlideOverlay(payload = Unit.takeIf { showTheme }) {
      ThemePage(onBack = { showTheme = false })
    }
    SlideOverlay(payload = Unit.takeIf { showPermission }) {
      PermissionSettingsPage(onBack = { showPermission = false })
    }
    SlideOverlay(payload = Unit.takeIf { showExperimental }) {
      ExperimentalPage(onBack = { showExperimental = false }, onMemoryChanged = onMemoryChanged)
    }
    // 控制台是 ShellPage 上的独立覆盖层,只能由外层打开;这里把回调透传下去
    SlideOverlay(payload = Unit.takeIf { showDeveloper }) {
      DeveloperSettingsPage(
        onOpenConsole = onOpenDeveloper,
        onBack = { showDeveloper = false }
      )
    }
    SlideOverlay(payload = Unit.takeIf { showPrivacy }) {
      PrivacyPolicyPage(onBack = { showPrivacy = false })
    }
    SlideOverlay(payload = Unit.takeIf { showFilePath }) {
      FilePathPage(onBack = { showFilePath = false })
    }
    SlideOverlay(payload = Unit.takeIf { showUiScale }) {
      // 离开缩放页时把「待生效」比例抬升为全局生效(页面内 onDispose 也会调一次,幂等)
      UiScalePage(onBack = {
        UiScaleSetting.commitPending(context)
        showUiScale = false
      })
    }
  }
}

/**
 * 文件默认路径当前值的显示名。
 *
 * 右侧只放最后一段目录名:整条绝对路径会把其它项的值挤得没法看,完整路径在二级页里看。
 * 没设的时候直接写「Download(默认)」—— 导出真的会写到那儿,写「未设定」反而看不出文件去哪。
 */
@Composable
private fun filePathLabel(): String {
  val path = OutputPathSetting.path
  if (path.isEmpty()) return t("intersect(默认)")
  return File(path).name.ifEmpty { path }
}

/**
 * 「深度思考内容怎么显示」的两个选项文案(中文原文,渲染时过翻译表;顺序即 [ThinkingSetting] 的两态)。
 *
 * 第一个 = 思考过程印在气泡里但默认收起(点标题展开);第二个 = 根本不打印思考内容。
 */
private val THINKING_MODE_LABELS = listOf("自动折叠", "不显示思考")

/** 还没实现的项在右侧统一显示这个,免得点进去才发现是空的。 */
internal const val NOT_READY = "待开发"

/** 未实现功能的统一反馈,各二级页共用:不做假动作,只说还没做。 */
internal fun notReadyToast(context: android.content.Context) {
  Toast.makeText(context, "功能开发中", Toast.LENGTH_SHORT).show()
}

/** 当前语言的显示名:跟随系统时不显示具体语言,只说明它跟着系统走。 */
@Composable
private fun langLabel(): String = when (LangSetting.mode) {
  LangMode.Chinese -> "中文"
  LangMode.English -> "English"
  LangMode.System -> t("跟随系统")
}

/** 当前明暗的显示名。 */
@Composable
private fun themeLabel(): String = when (ThemeSetting.mode) {
  ThemeMode.Light -> t("浅色模式")
  ThemeMode.Dark -> t("深色模式")
  ThemeMode.System -> t("跟随系统")
}

/**
 * 相邻两张卡片之间的空隙。
 *
 * 不能省:两张圆角卡片上下紧贴时,接缝处两个圆角咬出一个内凹尖角,
 * 视觉上就像下面那张卡片的边缘和上面的没对齐。
 */
@Composable
internal fun SettingsGroupGap() {
  Spacer(Modifier.height(8.dp))
}

/** 一组设置项的白色圆角卡片。分隔线由调用方在项与项之间插 [SettingsDivider]。 */
@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem),
    content = content
  )
}

@Composable
internal fun SettingsDivider() {
  Box(
    Modifier
      .fillMaxWidth()
      .padding(start = 16.dp)
      .height(1.dp)
      .background(AppTheme.colors.chatListDivider)
  )
}

@Composable
internal fun SettingsSwitchRow(
  title: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  /** 副标题:需要说明「开与关分别是什么意思」的开关用它,不必另开一页。 */
  hint: String? = null
) {
  Row(
    Modifier
      .fillMaxWidth()
      .clickable { onCheckedChange(!checked) }
      .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, fontSize = 16.sp, color = AppTheme.colors.textPrimary)
      if (hint != null) {
        Text(
          hint,
          Modifier.padding(top = 2.dp),
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary
        )
      }
    }
    Spacer(Modifier.width(12.dp))
    // 开关只做展示,点击交给整行,避免行内区域出现「点了没反应」的死角
    Switch(
      checked = checked,
      onCheckedChange = null,
      colors = SwitchDefaults.colors(
        checkedThumbColor = AppTheme.colors.onFab,
        checkedTrackColor = AppTheme.colors.iconCurrent,
        uncheckedThumbColor = AppTheme.colors.textSecondary,
        uncheckedTrackColor = AppTheme.colors.chatListDivider
      )
    )
  }
}

/**
 * 一行「几选一」设置:右边是当前值,点它**就地**弹出浮层选,不推进二级页。
 *
 * 只有两三个短选项时,弹一层比压一整页轻:选完立刻生效并收起浮层,点浮层外的空白处
 * (或按返回)同样收起。浮层里的选项是单选:选中项用主色文字 + 对勾 + 淡底色标出来,
 * 让人一眼看出现在停在哪一项。
 *
 * 只有右侧那一小块响应点击 —— 整行可点会让人以为后面还有一层页面。
 */
@Composable
internal fun SettingsChoiceRow(
  title: String,
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit
) {
  var expanded by remember { mutableStateOf(false) }
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 16.sp,
      color = AppTheme.colors.textPrimary
    )
    Box {
      // 锚在右侧当前值上:浮层从这一小块展开,才知道自己改的是哪一行
      Row(
        Modifier
          .clip(RoundedCornerShape(6.dp))
          .clickable { expanded = true }
          .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          options.getOrElse(selectedIndex) { "" },
          fontSize = 14.sp,
          color = AppTheme.colors.textSecondary
        )
        Spacer(Modifier.width(4.dp))
        // 箭头朝下:和「进二级页」的右箭头区分开,说明这里是就地弹一层
        Icon(
          painterResource(R.drawable.ui_chevron_right),
          contentDescription = null,
          Modifier
            .size(14.dp)
            .rotate(90f),
          tint = AppTheme.colors.more
        )
      }
      DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        options.forEachIndexed { index, label ->
          val selected = index == selectedIndex
          DropdownMenuItem(
            onClick = {
              expanded = false
              onSelect(index)
            },
            modifier = if (selected) {
              Modifier.background(AppTheme.colors.iconCurrent.copy(alpha = 0.10f))
            } else {
              Modifier
            }
          ) {
            Text(
              label,
              fontSize = 15.sp,
              color = if (selected) {
                AppTheme.colors.iconCurrent
              } else {
                AppTheme.colors.textPrimary
              }
            )
            if (selected) {
              Spacer(Modifier.width(10.dp))
              Icon(
                Icons.Filled.Check,
                contentDescription = null,
                Modifier.size(16.dp),
                tint = AppTheme.colors.iconCurrent
              )
            }
          }
        }
      }
    }
  }
}

/**
 * 一行设置项。
 *
 * [valueColor] 留给需要强调状态的行(如「已开启」显示主色),默认与其它值一样是次要色。
 */
@Composable
internal fun SettingsRow(
  title: String,
  value: String? = null,
  valueColor: androidx.compose.ui.graphics.Color? = null,
  onClick: (() -> Unit)? = null,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 16.sp,
      color = AppTheme.colors.textPrimary
    )
    if (value != null) {
      // 右侧先给当前值,再给箭头:一眼看出现在是哪种语言,不用点进去才知道
      Text(
        value,
        Modifier.padding(end = if (onClick == null) 0.dp else 8.dp),
        fontSize = 14.sp,
        color = valueColor ?: AppTheme.colors.textSecondary
      )
    }
    // 不可点的行不画箭头:否则会让人以为点进去还有一层
    if (onClick != null) {
      Icon(
        painterResource(R.drawable.ui_chevron_right),
        contentDescription = null,
        Modifier.size(14.dp),
        tint = AppTheme.colors.more
      )
    }
  }
}

/**
 * 开发者页:直接进开发者控制台,不再做口令验权。
 *
 * 控制台里的「压测面板」(TASK-04)要操作主聊天的真实会话与记忆库,所以把 [viewModel]
 * 一路传下去 —— 只有它持有内存里那份活着的会话列表。
 */
@Composable
fun DeveloperPage(
  modifier: Modifier = Modifier,
  viewModel: MainViewModel,
  onBack: () -> Unit
) {
  DevConsole(
    modifier,
    viewModel = viewModel,
    onBack = onBack
  )
}
