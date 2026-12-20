package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import com.reimei.intersect.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.R
import com.reimei.intersect.data.CharacterModule
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.User
import com.reimei.intersect.data.Worldview
import com.reimei.intersect.data.time.BaseTime
import com.reimei.intersect.data.time.BaseTimeForm
import com.reimei.intersect.data.time.BaseTimeInput
import com.reimei.intersect.data.time.BaseTimeMode
import com.reimei.intersect.data.time.SceneConfig
import com.reimei.intersect.ui.theme.AppTheme
import kotlinx.coroutines.delay

/** 角色名称的字数上限:和添加角色页的昵称一致。 */
private const val NAME_MAX = 20

/** 性格可以写几句(语气、脾气、忌讳),但要能塞进系统提示里。 */
private const val PERSONALITY_MAX = 200

/** 身份一句话说清它是谁,同样按多行给足空间。 */
private const val ROLE_MAX = 200

/**
 * 角色信息页:从聊天信息页点角色名片进来,也是创建角色时点选扮演模式后进入的那一页(草稿形态)。
 *
 * 入口清单**逐项照抄**扮演模式自己的 [com.reimei.intersect.data.RoleplayMode.modules]:
 * 角色代入与本体代入是两套独立的界面,谁也不从谁推导出来 —— 页面上出现哪几行,只由这个角色
 * 的模式声明决定。
 *
 * [baseTime] 是这个角色的基准时间(程序设定的开局时刻)的人读文本,只有声明了
 * [CharacterModule.BASE_TIME] 的模式才用得上;声明了 [CharacterModule.LOCAL_TIME] 的模式
 * (本体代入)那一行显示的是实时本地时间,每 30 秒重取一次。
 *
 * [draft] 是「添加角色」流程里的草稿形态:此时角色还没落库,记忆库还没有内容可看,
 * 所以那一行只标一句「创建后可用」;身份 / 物品 / 世界观 / 背景 / 基准时间都能直接填,
 * 填的内容由创建页带着一起落盘。草稿形态下标题会带上模式名([title]),
 * 让人看得出现在进的是哪一套界面。
 *
 * 开发者控制台的「角色信息」页([DevCharacterInfoPage])用的是同一套行样式,
 * 所以下面这些条目组件是 internal 的。
 */
@Composable
fun CharacterInfoPage(
  modifier: Modifier = Modifier,
  friend: User,
  baseTime: String = "",
  draft: Boolean = false,
  title: String = "角色信息",
  onOpenIdentity: () -> Unit,
  onOpenMemory: () -> Unit,
  onOpenSpaceManager: () -> Unit,
  onOpenItemManager: () -> Unit,
  onOpenWorldview: () -> Unit,
  onOpenBackground: () -> Unit,
  onOpenTimeManager: () -> Unit,
  /**
   * 打开这个角色的调试记录(Inspector)。
   *
   * null 表示**不显示这一行** —— 门禁(调试模式总闸)由调用方判断,
   * 本页不做任何开关判断,也就不会出现「一行点进去是空的」。
   */
  onOpenInspector: (() -> Unit)? = null,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }

  // 实时时间管理器(本体代入)每 30 秒重取一次本地时间,精确到分钟;别的模式不跑这个循环
  var now by remember(friend.id) { mutableStateOf(TimeManager.nowDateTime()) }
  if (friend.roleplayMode.has(CharacterModule.LOCAL_TIME)) {
    LaunchedEffect(friend.id) {
      while (true) {
        now = TimeManager.nowDateTime()
        delay(30_000L)
      }
    }
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = title,
      actionText = "",
      actionEnabled = false,
      onBack = onBack,
      onAction = {}
    )

    Column(
      Modifier
        .weight(1f)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
    ) {
      // 名片:只是展示,点它自己没意义 —— 入口在下面的列表里(所以不再带签名副标题)
      CharacterProfileCard(
        avatar = friend,
        name = friend.name,
      )
      Spacer(Modifier.height(12.dp))

      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
      ) {
        // 入口清单来自模式自己声明的 modules:这里只是逐项翻译成一行,不做任何模式判断
        friend.roleplayMode.modules.forEachIndexed { index, module ->
          if (index > 0) CharacterDivider()
          when (module) {
            CharacterModule.IDENTITY -> CharacterEntryRow(
              title = "角色身份",
              detail = identitySummary(friend.name, friend.personality, friend.role),
              onClick = onOpenIdentity
            )

            // 记忆库的内容来自聊天记录:草稿形态还没有记录,先标一句创建后可用
            CharacterModule.MEMORY -> if (draft) {
              ComingSoonRow("记忆库", DRAFT_ONLY_NOTE)
            } else {
              CharacterEntryRow(
                title = "记忆库",
                detail = "即时记忆 / 引导线索 / 长期记忆",
                onClick = onOpenMemory
              )
            }

            // 空间拓扑在创建后才有地方存(按角色 id 落盘),草稿里先标一句创建后可用
            CharacterModule.SPACE -> if (draft) {
              ComingSoonRow("空间管理器", DRAFT_ONLY_NOTE)
            } else {
              CharacterEntryRow(
                title = "空间管理器",
                detail = "地点清单 · 设为当前地点 · 随行人数",
                onClick = onOpenSpaceManager
              )
            }

            CharacterModule.ITEMS -> CharacterEntryRow(
              title = "物品管理器",
              detail = "登记物品,对话提到名称时自动补充简介",
              onClick = onOpenItemManager
            )

            CharacterModule.WORLDVIEW -> CharacterEntryRow(
              title = "世界观",
              detail = worldviewSummary(friend.worldview),
              onClick = onOpenWorldview
            )

            CharacterModule.BACKGROUND -> CharacterEntryRow(
              title = "背景",
              detail = backgroundSummary(friend.background),
              onClick = onOpenBackground
            )

            // 基准时间是程序设定的开局时刻,可改:点这一行进 [BaseTimePage]。
            // 始终显示具体时刻(草稿里没改就是出厂基准 2026.1.1 8:00):同一行在创建前后看到的值一致,
            // 不会让人以为「没填却被记了值」
            CharacterModule.BASE_TIME -> CharacterEntryRow(
              title = "时间管理器",
              detail = if (baseTime.isBlank()) BASE_TIME_NOTE else "$BASE_TIME_LABEL · $baseTime",
              onClick = onOpenTimeManager
            )

            // 本体代入没有可改的时间:直接显示本机当前时刻
            CharacterModule.LOCAL_TIME -> TimeManagerRow(now)
          }
        }

        // 调试记录:不在任何模式的 modules 里(它不属于角色扮演能力),
        // 只在调试模式总闸开着时由调用方传进来;草稿形态没有记录可看。
        if (onOpenInspector != null && !draft) {
          CharacterDivider()
          CharacterEntryRow(
            title = "调试记录",
            detail = "只显示这个角色的请求 / 事件 / 记忆写入",
            onClick = onOpenInspector
          )
        }
      }
    }
  }
}

/** 创建流程里还没有角色的那些入口写的那句话。 */
internal const val DRAFT_ONLY_NOTE = "创建后可用"

/**
 * 角色信息页顶上的名片:头像 + 名字 + 可选的一行副标题。
 *
 * 角色信息页不传 [detail]:那里只放得出「这个角色是谁」的入口,再挂一行签名既填不出来
 * (创建角色时不再填签名)也没法点,不如留白。开发者控制台会把这份设定拼出的 system 当副标题传进来,
 * 那边仍然照常显示。
 */
@Composable
internal fun CharacterProfileCard(
  avatar: User,
  name: String,
  detail: String = "",
) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem)
      .padding(16.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    UserAvatar(avatar, size = 52.dp)
    Column(
      Modifier
        .weight(1f)
        .padding(start = 12.dp)
    ) {
      Text(
        name,
        fontSize = 17.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      if (detail.isNotBlank()) {
        Text(
          detail,
          Modifier.padding(top = 4.dp),
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

/** 角色身份这一行的副标题:说清它是哪三项,顺便提示已经填了没有。 */
internal fun identitySummary(name: String, personality: String?, role: String?): String {
  val filled = listOf(name.isNotBlank(), !personality.isNullOrBlank(), !role.isNullOrBlank())
  val count = filled.count { it }
  return if (count == 3) "名称、性格、身份都已填写" else "名称、性格、身份 · 已填写 $count 项"
}

/**
 * 世界观这一行的副标题:计数放在最前面。
 *
 * 四项名点出来能说清这一行是什么,但整行只有一行宽、超出会省略 —— 所以「已填几项」必须排在最前,
 * 否则被截掉的正好是唯一有信息量的那一截。
 */
internal fun worldviewSummary(worldview: Worldview?): String {
  val names = Worldview.LABELS.joinToString(" / ")
  val count = worldview?.filledCount ?: 0
  return if (count == 0) "还没填写 · $names" else "已填 $count/${Worldview.LABELS.size} · $names"
}

/** 背景这一行的副标题:没填时提示可以填,填了就给首行摘要(长文本由行尾省略兜住)。 */
internal fun backgroundSummary(background: String?): String {
  val text = background?.trim().orEmpty()
  if (text.isEmpty()) return "填写这个角色的来历与处境(可留空)"
  return text.lineSequence().first().trim()
}

/** 可进入的条目:标题 + 副标题 + 右侧箭头。 */
@Composable
internal fun CharacterEntryRow(
  title: String,
  detail: String,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, fontSize = 16.sp, color = AppTheme.colors.textPrimary)
      Text(
        detail,
        Modifier.padding(top = 4.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    Spacer(Modifier.width(8.dp))
    Icon(
      painterResource(R.drawable.ui_chevron_right),
      contentDescription = null,
      Modifier.size(14.dp),
      tint = AppTheme.colors.more
    )
  }
}

/** 还没做的条目:整行不可点,右侧标一句状态,文字也要比别的行淡。 */
@Composable
internal fun ComingSoonRow(title: String, note: String = "开发中") {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(title, Modifier.weight(1f), fontSize = 16.sp, color = AppTheme.colors.more)
    Text(note, fontSize = 12.sp, color = AppTheme.colors.more)
  }
}

/**
 * 角色代入的时间管理器右侧那句话:开局时刻是**程序设定的基准**。
 *
 * 这一行是可点入口,点进去是 [BaseTimePage](创建角色时是同一个页面,只是草稿形态)。
 * 基准时间不是导演事务:保存后直接作为时钟账本的初始状态落盘,事务日志从空开始。
 */
internal const val BASE_TIME_NOTE = "基准时间(程序设定的)"

/** 有具体基准时刻时的前缀(`基准时间 · 2026.1.1 8:00`)。 */
internal const val BASE_TIME_LABEL = "基准时间"

/** 现实模式(公元纪年)的说明。 */
internal const val BASE_TIME_REAL_HINT = "现实:公元纪年,按 公元 年 / 月 / 日 / 时 / 分 填写"

/** 架空模式(自定义纪年)的说明。 */
internal const val BASE_TIME_FICTION_HINT = "架空:填纪年名与 年 / 月 / 日 / 时 / 分"

/** 纪年名的规则提示(附录 A:最多 10 字、不含数字、不含前后关系词)。 */
internal const val BASE_TIME_ERA_HINT = "自由文本,最多 10 个字;不含数字,不含「公元前」「公元后」"

/** 现实模式的年份提示:负数 = 公元前。 */
internal const val BASE_TIME_YEAR_REAL_HINT = "负数 = 公元前,如 -200;正数可写 +500 或 500"

/** 架空模式的年份提示:负数 = 该纪年之前的年份。 */
internal const val BASE_TIME_YEAR_FICTION_HINT = "负数 = 该纪年之前,如 -200;正数可写 +500 或 500"

/** 基准时间页底部的说明:它只定当前时刻,不是一次导演改动,也不删已有记录。 */
internal const val BASE_TIME_NOTE_HINT =
  "基准时间是程序设定的开局时刻;改它只改当前的时刻,以前的时间记录不会被动。现实用公元纪年,架空用自定义纪年;负数年份表示在那之前。"

/** Self-insert 角色的时间管理器:右侧实时显示本地年月日时分,不再是「开发中」。 */
@Composable
internal fun TimeManagerRow(time: String) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text("时间管理器", Modifier.weight(1f), fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    Text(time, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
  }
}

@Composable
internal fun CharacterDivider() {
  Box(
    Modifier
      .fillMaxWidth()
      .padding(start = 16.dp)
      .height(1.dp)
      .background(AppTheme.colors.chatListDivider)
  )
}

/**
 * 时间管理器页(角色代入):编辑这个角色的**基准时间**。
 *
 * 附录 A —— 打开先选模式;时间是一整格单行掩码输入(`XXXX/XX/XX/XX:XX/`):
 * - 现实:公元纪年,年 4 位 + 月 / 日 / 时:分;
 * - 架空:上面单独一行填纪年名,下面时间行同款。
 *
 * 掩码的拼接与游标映射在纯 Kotlin 的 [BaseTimeInput] 里,校验与拼文本仍在 [BaseTimeForm]
 * 里(单测直接盯住),这一页只负责画:校验不过就显示原因并拦下「完成」;通过则把拼好的文本
 * (与 [SceneCalendar.label] 同源)交回去。
 *
 * 交回去的是**文本**而不是解析好的状态:已有角色要把时间**合进**当前时钟(保住地点 / 天气 /
 * 待注入的导演补丁),那一层由 ViewModel 用 [BaseTime.mergeInto] 做;刚创建的角色则直接把
 * 它当作账本初始状态。一进来什么都没改就点「完成」时原样交回进来的文本 ——
 * 创建角色页那份「空白 = 没改过 = 用出厂基准」的语义不会被这一页改写成显式文本。
 */
@Composable
fun BaseTimePage(
  modifier: Modifier = Modifier,
  stateKey: String,
  initialText: String,
  onBack: () -> Unit,
  onSave: (String) -> Unit,
) {
  BackHandler { onBack() }

  // 进来的文本 → 表单初值;只认一次(同一角色转屏 / 重组不重算,免得把手填的盖掉)
  val initial = remember(stateKey) { BaseTimeForm.ofText(initialText) }
  // 用 rememberSaveable:填到一半转个屏不至于白填
  var mode by rememberSaveable(stateKey) { mutableStateOf(initial.mode) }
  var eraName by rememberSaveable(stateKey) { mutableStateOf(initial.eraName) }
  // 时间那一行是一整格掩码输入(只存数字原串,分隔符由 [BaseTimeInput] 现拼)
  var raw by rememberSaveable(stateKey) { mutableStateOf(BaseTimeInput.rawOf(initial)) }

  // 掩码串拆回五个字段,校验与拼文本仍走原口径(BaseTimeForm)
  val form = BaseTimeInput.applyTo(BaseTimeForm(mode = mode, eraName = eraName), raw)
  // 旧角色原有的纪年名(祖父条款):原样保留时不再按新规则拦(见 [BaseTimeForm.validate])
  val legacyEraName = initial.effectiveEraName()
  val reason = form.validate(legacyEraName)
  val text = if (reason == null) form.toText(legacyEraName) else null
  // 什么都没改就原样交回进来的文本(空白仍是空白 = 用出厂基准)
  val unchanged = mode == initial.mode && eraName == initial.eraName &&
    raw == BaseTimeInput.rawOf(initial)

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = "时间管理器",
      actionText = "完成",
      actionEnabled = text != null,
      onBack = onBack,
      onAction = { if (text != null) onSave(if (unchanged) initialText.trim() else text) }
    )

    Column(
      Modifier
        .weight(1f)
        .fillMaxWidth()
        .imePadding()
        .verticalScroll(rememberScrollState())
    ) {
      // 先选模式:现实(公元纪年)/ 架空(自定义纪年)
      Row(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        BaseTimeMode.entries.forEach { candidate ->
          BaseTimeModeChip(
            label = candidate.label,
            selected = mode == candidate,
            modifier = Modifier.weight(1f),
            onClick = { mode = candidate },
          )
        }
      }
      Text(
        if (mode == BaseTimeMode.REAL) BASE_TIME_REAL_HINT else BASE_TIME_FICTION_HINT,
        Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        fontSize = 11.sp,
        color = AppTheme.colors.textSecondary
      )
      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
      ) {
        if (mode == BaseTimeMode.FICTION) {
          ProfileEditRow(
            label = "纪年名",
            value = eraName,
            maxLength = SceneConfig.ERA_NAME_MAX_CHARS,
            onValueChange = { eraName = it },
            hint = BASE_TIME_ERA_HINT,
          )
          CharacterDivider()
        }
        // 时间整行就是一格:数字边打边补 `/` 与 `:`,末尾斜杠是固定后缀
        BaseTimeMaskField(raw = raw, onRawChange = { raw = it })
        Text(
          if (mode == BaseTimeMode.REAL) BASE_TIME_YEAR_REAL_HINT else BASE_TIME_YEAR_FICTION_HINT,
          Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
          fontSize = 11.sp,
          color = AppTheme.colors.textSecondary
        )
      }
      // 填错时原因一直看得见;填对了就把将要保存下来的文本(与时间注入同一口径)摆出来
      if (reason != null) {
        Text(
          reason,
          Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
          fontSize = 11.sp,
          color = AppTheme.colors.badge
        )
      } else if (text != null) {
        Row(
          Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("将保存为", fontSize = 11.sp, color = AppTheme.colors.textSecondary)
          Spacer(Modifier.width(8.dp))
          Text(text, fontSize = 12.sp, color = AppTheme.colors.textPrimary)
        }
      }
      Text(
        BASE_TIME_NOTE_HINT,
        Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        fontSize = 11.sp,
        color = AppTheme.colors.textSecondary
      )
    }
  }
}

/**
 * 基准时间的单行掩码输入(一整格下划线输入框)。
 *
 * 用户只敲数字,分隔符由 [BaseTimeVisualTransformation] 自动补齐(掩码 `XXXX/XX/XX/XX:XX/`):
 * 未填的位是浅灰占位 `X`,已填的内容是正文色;窄屏时整行缩字号,不拆成两行。
 */
@Composable
private fun BaseTimeMaskField(raw: String, onRawChange: (String) -> Unit) {
  val placeholderColor = AppTheme.colors.more
  val filledColor = AppTheme.colors.textPrimary
  val transformation = remember(placeholderColor, filledColor) {
    BaseTimeVisualTransformation(placeholderColor, filledColor)
  }
  BoxWithConstraints(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 14.dp)
  ) {
    // 掩码宽度固定 17 个字符:字号按可用宽度撑满,窄屏整体缩字号、不拆两行
    val fontSize = (maxWidth.value / BaseTimeInput.DISPLAY_LENGTH * 1.85f)
      .coerceIn(14f, 30f).sp
    Column(Modifier.fillMaxWidth()) {
      BasicTextField(
        value = raw,
        onValueChange = { onRawChange(BaseTimeInput.sanitize(it)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        textStyle = TextStyle(
          fontSize = fontSize,
          fontWeight = FontWeight.Bold,
          color = filledColor,
        ),
        visualTransformation = transformation,
        cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
      )
      Spacer(Modifier.height(6.dp))
      // 整行的下划线:一条,不是每个字段各一条
      Box(
        Modifier
          .fillMaxWidth()
          .height(1.5.dp)
          .background(AppTheme.colors.chatListDivider)
      )
    }
  }
}

/**
 * 把「纯数字原串」画成 `XXXX/XX/XX/XX:XX/` 的掩码串。
 *
 * 颜色:整串先按占位色(浅灰)画,已填的字符逐位盖成正文色 —— 占位 `X` 与分隔符保持浅灰。
 * 游标位置得自己映射(掩码串比原串长,分隔符上也会停到游标),否则输入时光标会往回跳。
 */
private class BaseTimeVisualTransformation(
  private val placeholderColor: Color,
  private val filledColor: Color,
) : VisualTransformation {
  override fun filter(text: AnnotatedString): TransformedText {
    val raw = text.text
    val rendered = BaseTimeInput.render(raw)
    val builder = AnnotatedString.Builder(rendered.text)
    builder.addStyle(SpanStyle(color = placeholderColor), 0, rendered.text.length)
    for (offset in rendered.rawOffsets) {
      builder.addStyle(SpanStyle(color = filledColor), offset, offset + 1)
    }
    val mapping = object : OffsetMapping {
      override fun originalToTransformed(offset: Int): Int =
        BaseTimeInput.rawToDisplay(raw, offset)

      override fun transformedToOriginal(offset: Int): Int =
        BaseTimeInput.displayToRaw(raw, offset)
    }
    return TransformedText(builder.toAnnotatedString(), mapping)
  }
}

/** 时间管理器的模式选项(现实 / 架空):两段并排,选中那段是主色底。 */
@Composable
private fun BaseTimeModeChip(
  label: String,
  selected: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  Box(
    modifier
      .clip(RoundedCornerShape(10.dp))
      .background(if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.listItem)
      .clickable(onClick = onClick)
      .padding(vertical = 10.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      label,
      fontSize = 14.sp,
      color = if (selected) AppTheme.colors.onFab else AppTheme.colors.textPrimary
    )
  }
}

/**
 * 角色身份页:角色名称 / 角色性格 / 角色身份。
 *
 * 这三项就是每轮请求里的角色设定 —— 名称是它叫什么,性格决定它怎么说话,
 * 身份说明它是谁。保存后立刻进 [onSave],由 ViewModel 同步到通讯录与所有会话。
 *
 * [original] 是改之前的样子:进来的字段全是它的现值,没点「完成」就返回等于放弃修改。
 */
@Composable
fun CharacterIdentityPage(
  modifier: Modifier = Modifier,
  original: User,
  onBack: () -> Unit,
  onSave: (name: String, personality: String?, role: String?) -> Unit,
) = CharacterIdentityEditor(
  modifier = modifier,
  stateKey = original.id,
  title = "角色身份",
  initialName = original.name,
  initialPersonality = original.personality,
  initialRole = original.role,
  onBack = onBack,
  onSave = onSave,
)

/**
 * 角色身份页本体:名称 / 性格 / 身份三项的编辑框。
 *
 * 主聊天的角色身份页与开发者控制台的「角色」页都是它,区别只在标题与初值来源;
 * [stateKey] 变了才把草稿重置成初值(重进同一个角色时回到现值)。
 *
 * [minNameLength] 是名称至少几个字:默认 1(只说「不能为空」);创建角色流程传 3,
 * 否则它能存下表单不接受的名字,回去后右上角「完成」会莫名变灰。
 */
@Composable
fun CharacterIdentityEditor(
  modifier: Modifier = Modifier,
  stateKey: String,
  title: String,
  initialName: String,
  initialPersonality: String?,
  initialRole: String?,
  minNameLength: Int = 1,
  onBack: () -> Unit,
  onSave: (name: String, personality: String?, role: String?) -> Unit,
) {
  BackHandler { onBack() }

  var name by remember(stateKey) { mutableStateOf(initialName) }
  var personality by remember(stateKey) { mutableStateOf(initialPersonality.orEmpty()) }
  var role by remember(stateKey) { mutableStateOf(initialRole.orEmpty()) }

  val trimmedName = name.trim()
  val canSave = trimmedName.length >= minNameLength

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = title,
      actionText = "完成",
      actionEnabled = canSave,
      onBack = onBack,
      onAction = {
        if (!canSave) return@EditTopBar
        onSave(
          trimmedName,
          personality.trim().ifEmpty { null },
          role.trim().ifEmpty { null },
        )
      }
    )

    Column(
      Modifier
        .weight(1f)
        .fillMaxWidth()
        .imePadding()
        .verticalScroll(rememberScrollState())
    ) {
      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
      ) {
        ProfileEditRow(
          label = "名称",
          value = name,
          hint = if (trimmedName.isEmpty()) "不能为空"
          else if (trimmedName.length < minNameLength) "至少 $minNameLength 个字符"
          else "$NAME_MAX 个字符以内",
          hintColor = if (canSave) AppTheme.colors.textSecondary else AppTheme.colors.badge,
          maxLength = NAME_MAX,
          onValueChange = { name = it }
        )
        CharacterDivider()
        MultiLineField(
          label = "性格",
          value = personality,
          maxLength = PERSONALITY_MAX,
          placeholder = "可留空,比如:说话简短直接,偶尔吐槽,不喜欢寒暄",
          onValueChange = { personality = it }
        )
        CharacterDivider()
        MultiLineField(
          label = "身份",
          value = role,
          maxLength = ROLE_MAX,
          placeholder = "可留空,比如:本软件的向导,负责带新用户上手",
          onValueChange = { role = it }
        )
      }
    }
  }
}

/** 多行输入:标题与字数在上一行,下面是撑开的输入区,适合性格、身份这种能写几句的字段。 */
@Composable
internal fun MultiLineField(
  label: String,
  value: String,
  maxLength: Int,
  placeholder: String,
  onValueChange: (String) -> Unit,
) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(label, Modifier.weight(1f), fontSize = 16.sp, color = AppTheme.colors.textPrimary)
      Text(
        "${value.length}/$maxLength",
        fontSize = 11.sp,
        color = AppTheme.colors.textSecondary
      )
    }
    Spacer(Modifier.height(8.dp))
    Box(
      Modifier
        .fillMaxWidth()
        .heightIn(min = 84.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(AppTheme.colors.textFieldBackground)
        .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
      if (value.isEmpty()) {
        Text(placeholder, fontSize = 14.sp, color = AppTheme.colors.more)
      }
      BasicTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontSize = 14.sp, color = AppTheme.colors.textPrimary),
        cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default)
      )
    }
  }
}
