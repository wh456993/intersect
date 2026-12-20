package com.reimei.intersect.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reimei.intersect.R
import com.reimei.intersect.MainViewModel
import com.reimei.intersect.data.Chat
import com.reimei.intersect.data.DevMode
import com.reimei.intersect.data.ThinkingSetting
import com.reimei.intersect.data.ThinkingToggle
import com.reimei.intersect.data.memory.SummaryState
import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.RoleplayMode
import com.reimei.intersect.data.User
import com.reimei.intersect.data.time.SceneDraft
import com.reimei.intersect.ui.theme.AppTheme
import androidx.compose.ui.unit.IntOffset
import android.widget.Toast
import kotlinx.coroutines.delay

/**
 * 消息让位动画的规格。
 *
 * 提到顶层常量:原来每帧都要现 new 一个 spring 对象,既产生垃圾又让 modify 每次都不相等。
 */
private val ItemPlacementSpec = spring<IntOffset>(
  dampingRatio = Spring.DampingRatioNoBouncy,
  stiffness = Spring.StiffnessMediumLow
)

/**
 * 附件面板里「深度思考」那一格的文案:**未翻译的中文原文**(渲染层会过翻译表),
 * 支持就写当前状态,不支持就直说 —— 点了没反应比写「不支持」更让人迷惑。
 */
private fun thinkingLabel(on: Boolean, supported: Boolean): String = when {
  !supported -> "深度思考:不支持"
  on -> "深度思考:开"
  else -> "深度思考:关"
}

/**
 * 附件面板停在哪一页。
 *
 * 用一个枚举而不是几个互斥的布尔:面板同一时刻只能停在一页上,关闭时回到 [Root],
 * 回到入口页只有一种写法,不会出现「两个二级页同时为 true」的死结。
 */
private enum class SheetPage { Root, Help, Scene, Memory }

@Composable
fun ConversationPage(
  modifier: Modifier = Modifier,
  viewModel: MainViewModel = viewModel(),
  chat: Chat?,
  onBack: (() -> Unit),
  onOpenInfo: () -> Unit = {}
) {
  if (chat == null) return
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  // 调试模式:唯一的调试总闸(设置 → 开发者 → 调试模式)。它关着的时候这个页面上
  // 看不到任何存储层的东西 ——「全部显示」与「调试记录」都归它管。
  //
  // 「全部显示」(每条 AI 回复下面那一行记忆索引)以前是附件面板里的一个开关,属于很老的
  // 一段代码;现在没有开关了:调试模式开着就一直显示,关掉自动收起 —— 直接派生自总闸,
  // 不需要额外的状态,也就不存在「总闸关了、展开态还留着」的可能。
  val devMode = DevMode.enabled

  // 输入栏上方的面板:同一个弹出位置里换页(入口网格 / 指令帮助 / 场景 / 记忆设置)。
  // 停在哪一页只由 [sheetPage] 一个枚举决定 —— 以前是三个互斥的布尔,关面板时要一起清,
  // 少清一个就会出现「面板收起来了、下一页却已经选好」的状态。
  var attachPanelOpen by remember(chat) { mutableStateOf(false) }
  var sheetPage by remember(chat) { mutableStateOf(SheetPage.Root) }
  // 场景表单的草稿只在那一页开着时存在:关掉就丢,不会以「半截输入」的形态进请求体
  var sceneDraft by remember(chat) { mutableStateOf(SceneDraft()) }
  var sceneError by remember(chat) { mutableStateOf<String?>(null) }

  // 已读状态只在进入会话时写一次。以前放在组合体里,每帧重组都会扫一遍全部消息
  LaunchedEffect(chat) { viewModel.read(context, chat) }

  // 模块 4.2 —— 阻塞式记忆总结的状态:Loading 时输入框与发送按钮都要禁用
  val summaryState = viewModel.summaryState

  // 模块 1.2 —— 时钟生命周期:进后台冻结虚拟时间,回前台恢复并剔除后台流逝的时间差。
  // 用 LifecycleEventObserver 而不是在 send() 里临时判:页面被系统回收 / 切到别的页都算退出。
  // 本体代入没有虚拟时钟(时间就是系统时间),所以不注册这个观察者 —— 进出后台不为它读写任何东西。
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(chat.friend.id) {
    if (chat.friend.roleplayMode != RoleplayMode.AVATAR_BASED) return@DisposableEffect onDispose {}
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_STOP -> viewModel.onClockBackground(context, chat)
        Lifecycle.Event.ON_START -> viewModel.onClockForeground(context, chat)
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val selected = viewModel.selectedMsgs
  val selectionMode = selected.isNotEmpty()
  // 长按哪条就在哪条旁边弹菜单;null 表示没有打开的菜单
  var menuMsg by remember(chat) { mutableStateOf<Msg?>(null) }
  // 待确认删除的消息,null 表示没有弹确认框
  var pendingDelete by remember(chat) { mutableStateOf<List<Msg>?>(null) }
  // 待确认回滚的那条消息(它和它之后的都会被删掉),null 表示没有弹确认框
  var pendingRollback by remember(chat) { mutableStateOf<Msg?>(null) }
  // 输入框的内容由这里持有(而不是 ChatBottomBar 内部 remember):
  // 回滚一条自己发的消息时要把原文放回输入框,这份文本必须能被外部写入。
  var inputDraft by remember(chat) { mutableStateOf("") }

  // P0 —— 输入期间暂停计时:打开输入框并输入(聚焦 + 有草稿)时暂停;
  // 关闭输入框(失焦)或草稿清空(发出 / 删完)即恢复。
  var inputFocused by remember(chat) { mutableStateOf(false) }
  LaunchedEffect(chat.friend.id, inputFocused, inputDraft.isNotEmpty()) {
    viewModel.setTyping(context, chat, inputFocused && inputDraft.isNotEmpty())
  }
  // 离开本页(返回 / 切会话 / 页面销毁)也要把暂停解除,否则下次进来时钟还是停的
  DisposableEffect(chat.friend.id) {
    onDispose { viewModel.setTyping(context, chat, false) }
  }
  // P0 —— 按现实时间速率计时:页面活跃时每 20 秒结算一次现实时间
  //(只在角色代入生效;推进 / 暂停判定在 MainViewModel.tickProgramClock)
  LaunchedEffect(chat.friend.id) {
    if (chat.friend.roleplayMode != RoleplayMode.AVATAR_BASED) return@LaunchedEffect
    while (true) {
      delay(20_000L)
      viewModel.tickProgramClock(context, chat)
    }
  }

  // 菜单开着时,返回先收起菜单;ConversationPage 比首页的预测性返回后注册,所以它优先
  BackHandler(enabled = menuMsg != null) { menuMsg = null }
  // 面板开着时,返回先回入口网格,已经在入口网格了才收起面板(先收回二级页,再收附件条)
  BackHandler(enabled = attachPanelOpen) {
    when (sheetPage) {
      SheetPage.Root -> attachPanelOpen = false
      else -> {
        sheetPage = SheetPage.Root
        sceneError = null
      }
    }
  }

  val copySelected = {
    val text = chat.msgs.filter { msg -> selected.any { it === msg } }
      .joinToString("\n") { it.text }
    clipboard.setText(AnnotatedString(text))
    viewModel.clearSelection()
  }

  // 顶栏那条小字 → 场景表单(时间 / 地点 / 天气)。
  // 这张表单原来挂在附件面板的「导演模式」入口上,那个入口现在是指令帮助表;
  // 场景编辑改由这条小字进入 —— 想改时间就去点显示时间的那一行,比翻两层面板直白。
  // **本体代入没有剧情时钟**(参见 MainViewModel.hasWorld):点了也没东西可改,所以入口传 null。
  val openScene = {
    // 每次打开都重读一次:面板外的 /time 指令也可能刚改过时钟
    sceneDraft = viewModel.sceneDraft(context, chat.friend.id)
    sceneError = null
    sheetPage = SheetPage.Scene
    attachPanelOpen = true
  }

  Scaffold(
    modifier.background(AppTheme.colors.background),
    topBar = {
      if (selectionMode) {
        SelectionTopBar(
          count = selected.size,
          allSelected = selected.size == chat.msgs.size,
          onBack = viewModel::clearSelection,
          onToggleAll = { viewModel.toggleSelectAll(chat) },
          onCopy = copySelected,
          onDelete = { pendingDelete = selected.toList() },
        )
      } else {
        TitleBar(
          chat.friend.name,
          onBack,
          rowHeight = TITLE_ROW_HEIGHT,
          bottom = {
            ChatFavorLine(
              chat,
              viewModel,
              // 本体代入没有剧情时钟:整行不可点(否则点开一张改不了任何东西的表单)
              onOpenScene = openScene.takeIf { chat.friend.roleplayMode == RoleplayMode.AVATAR_BASED },
            )
          }
        ) {
          Icon(
            painterResource(R.drawable.ui_menu_bars),
            contentDescription = "聊天信息",
            Modifier
              .clickable(onClick = onOpenInfo)
              .align(Alignment.CenterVertically)
              .size(44.dp)
              .padding(12.dp),
            tint = AppTheme.colors.icon
          )
        }
      }
    },
    bottomBar = {
      Column {
        // 模块 4.3 —— 固化记忆时的阻塞反馈(输入框同时被禁用)
        if (summaryState is SummaryState.Loading) {
          Row(
            Modifier
              .fillMaxWidth()
              .background(AppTheme.colors.background)
              .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              "【正在固化记忆,请稍候...】",
              Modifier.weight(1f),
              fontSize = 12.sp,
              color = AppTheme.colors.textSecondary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
        // 等回复 / 请求失败的状态行:只在需要时出现,平时不占高度
        ChatStatusLine(
          error = viewModel.replyError,
          notice = viewModel.clockNotice,
          replying = viewModel.replyingCount > 0,
          onDismissError = { viewModel.clearReplyError() },
          onDismissNotice = { viewModel.clearClockNotice() }
        )
        ChatBottomBar(
          onSend = { text -> viewModel.send(context, chat, text) },
          // 固化记忆期间禁止发送:这一轮的总结必须先成功
          enabled = summaryState !is SummaryState.Loading,
          draft = inputDraft,
          onDraftChange = { inputDraft = it },
          onFocusChanged = { inputFocused = it },
          sheetOpen = attachPanelOpen,
          onSheetOpenChange = { open ->
            attachPanelOpen = open
            // 收起再打开总是从入口网格起步,不会停在上次那一页(场景草稿等进那一页时再读)
            sheetPage = SheetPage.Root
            sceneError = null
          },
          sheet = {
            when (sheetPage) {
              SheetPage.Help -> DirectorHelpSheet(
                onPick = { text ->
                  // 填进去的是示例(解析器认得、能直接发出去的那一版),不是带占位词的语法
                  inputDraft = text
                  sheetPage = SheetPage.Root
                  attachPanelOpen = false
                },
                onBack = { sheetPage = SheetPage.Root },
              )

              SheetPage.Scene -> DirectorScenePanel(
                draft = sceneDraft,
                onDraftChange = { sceneDraft = it },
                error = sceneError,
                onSave = {
                  // null 表示真的落账了(或本来就没改):收起面板;
                  // 非 null 是格式/长度问题,留在面板里让用户改
                  val reason = viewModel.saveScene(context, chat, sceneDraft)
                  sceneError = reason
                  if (reason == null) {
                    sheetPage = SheetPage.Root
                    attachPanelOpen = false
                  }
                },
                onBack = {
                  sheetPage = SheetPage.Root
                  sceneError = null
                },
              )

              // 记忆设置:friendId 固定为当前会话的角色 —— 面板里没有任何切换角色的入口,
              // 所以它改的必然只是这个角色的数据
              SheetPage.Memory -> MemorySettingsSheet(
                viewModel = viewModel,
                friendId = chat.friend.id,
                characterName = chat.friend.name,
                onBack = { sheetPage = SheetPage.Root },
              )

              SheetPage.Root -> {
                // 深度思考:这个会话的开关。写法按服务商走(见 ThinkingToggle):
                // 千问写 enable_thinking、DeepSeek / MiMo 写 thinking.type;
                // 认不出来的服务商不发参数,入口直说「不支持」。
                val apiKey = viewModel.apiKeyOf(chat)
                val thinkingSupported =
                  apiKey != null && ThinkingToggle.supported(apiKey.model, apiKey.url)
                // 点下去没反应最难受:不支持时当场把原因说清楚(没 KEY / 这家没内置开关)
                val thinkingHint = when {
                  apiKey == null -> "还没有 API KEY:先在「我 → API KEY 管理」里添加一条"
                  !thinkingSupported -> "这条 API KEY 的服务商没有内置深度思考开关"
                  else -> null
                }
                AttachSheet(
                  buildList {
                    // 深度思考:放在第一格 —— 这一轮想让它多想一会儿时,它就是最先要点的那一下
                    add(
                      AttachEntry(
                        label = thinkingLabel(chat.thinking, thinkingSupported),
                        iconRes = R.drawable.ui_thinking,
                        // 不支持的 KEY 不上色:否则会出现「不支持」与「开着」同时成立的自相矛盾
                        active = thinkingSupported && chat.thinking,
                      ) {
                        // 不支持时不能光弹提示:已经开着的话要允许拨回去(否则就是一个 UI 摸不到的死状态)
                        if (thinkingHint == null || chat.thinking) {
                          viewModel.toggleThinking(context, chat)
                        } else {
                          Toast.makeText(context, thinkingHint, Toast.LENGTH_SHORT).show()
                        }
                      }
                    )
                    // 指令帮助:替换了原来那个打开「导演模式」表单的入口 —— 同一个位置,
                    // 现在点开是一张对照表,再点一行就把示例填进输入框(场景表单改从顶栏小条进入)。
                    add(
                      AttachEntry(
                        label = "指令帮助",
                        icon = {
                          Icon(
                            Icons.Filled.Info,
                            contentDescription = "指令帮助",
                            Modifier.size(24.dp),
                            tint = AppTheme.colors.textPrimary
                          )
                        },
                      ) { sheetPage = SheetPage.Help }
                    )
                    // 记忆设置:提示词 + 长度上限 + 清空,只作用于当前这个角色
                    add(
                      AttachEntry(
                        label = "记忆设置",
                        onClick = { sheetPage = SheetPage.Memory },
                        iconRes = R.drawable.ui_backup_memory,
                      )
                    )
                    // 记忆索引的「全部显示」不在这里:「调试模式」开着时它自动显示,
                    // 关掉自动收起,不设开关(见上方 devMode 那段注释)。
                    // 调试记录:和「全部显示」同一个总闸(见 Inspector.visible)。
                    // 打开的是**当前会话这个角色**的记录,列表页里也只有它的数据。
                    if (devMode) {
                      add(
                        AttachEntry(
                          label = "调试记录",
                          onClick = {
                            attachPanelOpen = false
                            viewModel.openInspector(chat.friend.id)
                          },
                          iconRes = R.drawable.ui_dev_request,
                        )
                      )
                    }
                  }
                )
              }
            }
          },
        )
      }
    }
  ) { paddingValues ->
    Spacer(
      Modifier
        .background(AppTheme.colors.chatPage)
        .fillMaxSize()
    )
    // 新消息进来时滚到最新一条,否则发出去的话会在屏幕外
    val listState = rememberLazyListState()
    val messages = rememberUpdatedState(chat.msgs)
    LaunchedEffect(key1 = chat.msgs.size) {
      if (chat.msgs.isNotEmpty()) {
        listState.animateScrollToItem(chat.msgs.lastIndex)
      }
    }
    LaunchedEffect(chat.streamingMessage?.text, chat.streamingMessage?.thinking) {
      if (chat.streamingMessage != null && !listState.canScrollForward) {
        listState.scrollToItem(chat.msgs.size)
      }
    }
    // 键盘弹起会把列表的可视区压矮,而 LazyColumn 默认只认「第一个可见项」的位置,
    // 最后几条会被输入框盖住。这里盯住可视区高度的变化:只有原本就贴在最后一条、
    // 且最后一条真的被挤出去时才跟一次,让内容跟着键盘一起上移;内容本来就装得下
    // (短会话,常见于首次弹键盘)或用户正在翻历史,则一次都不滚,画面完全不动。
    LaunchedEffect(listState) {
      var lastViewportHeight = 0
      var pinnedToEnd = true
      snapshotFlow { listState.layoutInfo.viewportSize.height to !listState.canScrollForward }
        .collect { (viewportHeight, atEnd) ->
          val shrunk = viewportHeight > 0 && viewportHeight < lastViewportHeight
          if (shrunk && pinnedToEnd && messages.value.isNotEmpty() && listState.isLastItemClipped()) {
            // 逐帧跟一次:可视区收缩和列表上移同步发生,看着是滑上去而不是最后跳一下。
            // 这期间不动 pinnedToEnd,免得键盘动画的中间帧把「贴底」状态丢掉。
            listState.scrollToItem(messages.value.lastIndex)
          } else if (!shrunk) {
            pinnedToEnd = atEnd
          }
          if (viewportHeight > 0) lastViewportHeight = viewportHeight
        }
    }
    MessageList(
      messages = chat.msgs,
      streaming = chat.streamingMessage,
      selected = selected,
      selectionMode = selectionMode,
      listState = listState,
      modifier = Modifier.padding(paddingValues),
      onLongPress = { msg ->
        if (selectionMode) viewModel.toggleSelect(msg) else menuMsg = msg
      },
      onTap = { msg -> if (selectionMode) viewModel.toggleSelect(msg) },
      menuMsg = menuMsg,
      onDismissMenu = { menuMsg = null },
      onCopyOne = { msg ->
        clipboard.setText(AnnotatedString(msg.text))
        menuMsg = null
      },
      onDeleteOne = { msg ->
        menuMsg = null
        pendingDelete = listOf(msg)
      },
      onRollbackOne = { msg ->
        menuMsg = null
        pendingRollback = msg
      },
      onMultiSelect = { msg ->
        menuMsg = null
        viewModel.selectOnly(msg)
      },
    )
  }

  val confirmTarget = pendingDelete
  if (confirmTarget != null) {
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text("删除聊天记录") },
      text = {
        Text(
          if (confirmTarget.size == 1) "这条消息将被删除,且无法恢复。"
          else "选中的 ${confirmTarget.size} 条消息将被删除,且无法恢复。"
        )
      },
      confirmButton = {
        TextButton(onClick = {
          viewModel.deleteMsgs(context, chat, confirmTarget)
          viewModel.clearSelection()
          pendingDelete = null
        }) { Text("删除", color = AppTheme.colors.badge) }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text("取消") }
      }
    )
  }

  val confirmRollback = pendingRollback
  if (confirmRollback != null) {
    val index = chat.msgs.indexOfFirst { it === confirmRollback }
    AlertDialog(
      onDismissRequest = { pendingRollback = null },
      title = { Text("确认回滚") },
      text = {
        Text(
          if (index < 0) "这条消息已经不在了。"
          else "将删除此消息之后的所有消息。此操作不可撤销,确定继续吗?"
        )
      },
      confirmButton = {
        // 目标已不在时没什么可回滚的,只留一个关闭按钮
        if (index >= 0) {
          TextButton(onClick = {
            // 先取出原文再截断,回滚完这条对象已经不在会话里了
            val restored = confirmRollback.text
            if (viewModel.rollbackTo(context, chat, confirmRollback)) inputDraft = restored
            viewModel.clearSelection()
            pendingRollback = null
          }) { Text("确认回滚", color = AppTheme.colors.badge) }
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRollback = null }) { Text("取消") }
      }
    )
  }

  // 模块 4.3 —— 固化失败:警示弹窗。只有两个出口(重试 / 强制跳过),
  // 点弹窗外部不关:它必须二选一,否则输入栏一直锁着。
  // 只给「拦下它的那个会话」弹:切到别的会话后不能在别人的聊天里弹这张窗
  // (否则重试/跳过会把上一句消息发进当前会话)。
  val summaryFailure = summaryState as? SummaryState.Error
  if (summaryFailure != null && viewModel.pendingSummaryFriendId == chat.friend.id) {
    AlertDialog(
      onDismissRequest = {},
      title = { Text("记忆固化失败") },
      text = {
        Column {
          Text(summaryFailure.message)
          Spacer(Modifier.height(8.dp))
          Text("重试会再请求一次总结;强制跳过会把这一段当作已总结,不再拦你。")
        }
      },
      confirmButton = {
        TextButton(onClick = { viewModel.retryBlockingSummary(context, chat) }) {
          Text("重试", color = AppTheme.colors.iconCurrent)
        }
      },
      dismissButton = {
        TextButton(onClick = { viewModel.forceSkipSummary(context, chat) }) {
          Text("强制跳过", color = AppTheme.colors.badge)
        }
      }
    )
  }

  // 模块 1.3 —— 时间回退确认:当前时刻比最后一条消息晚 5 分钟以上时出现
  val rollback = viewModel.rollbackEvent
  if (rollback != null) {
    AlertDialog(
      onDismissRequest = { viewModel.dismissRollback() },
      title = { Text("要回退时间吗") },
      text = { Text("你已经离开 ${rollback.diffMinutes} 分钟。把时间拨回上一轮对话的时刻吗?") },
      confirmButton = {
        TextButton(onClick = { viewModel.confirmRollback(context, chat) }) {
          Text("回退", color = AppTheme.colors.iconCurrent)
        }
      },
      dismissButton = {
        TextButton(onClick = { viewModel.dismissRollback() }) { Text("不用") }
      }
    )
  }
}

/**
 * 聊天记录列表。
 *
 * 每项都用消息对象身份做 key:内容相同的两条消息各自独立,删除/插入时才不会串位;
 * 配合 animateItemPlacement,增删消息会平滑地让位,而不是整列表跳一下。
 */
/** 最后一条是否已经被可视区下沿挤出去。整段内容装得下时它一直是 false,不用跟着滚。 */
private fun androidx.compose.foundation.lazy.LazyListState.isLastItemClipped(): Boolean {
  val info = layoutInfo
  val last = info.visibleItemsInfo.lastOrNull() ?: return false
  return last.offset + last.size > info.viewportEndOffset
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageList(
  messages: List<Msg>,
  streaming: Msg?,
  selected: List<Msg>,
  selectionMode: Boolean,
  listState: androidx.compose.foundation.lazy.LazyListState,
  modifier: Modifier = Modifier,
  onLongPress: (Msg) -> Unit,
  onTap: (Msg) -> Unit,
  menuMsg: Msg?,
  onDismissMenu: () -> Unit,
  onCopyOne: (Msg) -> Unit,
  onDeleteOne: (Msg) -> Unit,
  onRollbackOne: (Msg) -> Unit,
  onMultiSelect: (Msg) -> Unit,
) {
  LazyColumn(
    modifier
      .fillMaxSize(),
    state = listState
  ) {
    items(
      count = messages.size,
      key = { index -> System.identityHashCode(messages[index]) },
    ) { index ->
      val msg = messages[index]
      MessageItem(
        msg = msg,
        selected = selected.any { it === msg },
        selectionMode = selectionMode,
        showMenu = menuMsg === msg,
        modifier = Modifier.animateItemPlacement(ItemPlacementSpec),
        onLongPress = { onLongPress(msg) },
        onTap = { onTap(msg) },
        onDismissMenu = onDismissMenu,
        onCopy = { onCopyOne(msg) },
        onDelete = { onDeleteOne(msg) },
        onRollback = { onRollbackOne(msg) },
        onMultiSelect = { onMultiSelect(msg) },
      )
    }
    if (streaming != null) {
      item {
        MessageItem(
          msg = streaming, selected = false, selectionMode = false, showMenu = false,
          onLongPress = {}, onTap = {}, onDismissMenu = {}, onCopy = {}, onDelete = {},
          onRollback = {}, onMultiSelect = {},
        )
      }
    }
    if (messages.isEmpty() && streaming == null) {
      item {
        Text(
          "还没有聊天记录,打个招呼吧",
          Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
          fontSize = 13.sp,
          color = AppTheme.colors.textSecondary,
          textAlign = TextAlign.Center
        )
      }
    }
  }
}

/**
 * 多选状态的顶栏:返回 · 已选条数 · 全选/复制/删除。
 *
 * 不复用 [TitleBar]:那个把标题居中叠在 [Box] 上,而多选时右边有三个动作
 * (全选 / 复制 / 删除),窄屏上居中的标题会被按钮压住。这里改成一行
 * 「返回 · 标题(吃掉剩余宽度,放不下就省略) · 动作」,三者永不重叠。
 */
@Composable
private fun SelectionTopBar(
  count: Int,
  allSelected: Boolean,
  onBack: () -> Unit,
  onToggleAll: () -> Unit,
  onCopy: () -> Unit,
  onDelete: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .background(AppTheme.colors.background)
      .statusBarsPadding()
      // heightIn 而不是 height:大字号下 15sp 文本不会被前后留白裁掉
      .heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      painterResource(R.drawable.ui_chevron_left),
      contentDescription = "退出多选",
      Modifier
        .clickable(onClick = onBack)
        .size(44.dp)
        .padding(14.dp),
      tint = AppTheme.colors.icon
    )
    Text(
      "已选择 $count 条",
      // 标题拿剩余宽度:按钮再多也只是把标题省略,不会互相盖住
      Modifier
        .weight(1f)
        .padding(start = 2.dp, end = 4.dp),
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    BarAction(if (allSelected) "取消全选" else "全选", AppTheme.colors.iconCurrent, onToggleAll)
    BarAction("复制", AppTheme.colors.iconCurrent, onCopy)
    BarAction("删除", AppTheme.colors.badge, onDelete)
  }
}

/** 顶栏上的文字按钮(多选时的全选/复制/删除)。 */
@Composable
private fun RowScope.BarAction(text: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
  Text(
    text,
    Modifier
      .clickable(onClick = onClick)
      .align(Alignment.CenterVertically)
      .padding(horizontal = 10.dp, vertical = 12.dp),
    fontSize = 15.sp,
    color = color,
    maxLines = 1
  )
}

/**
 * 会话页标题行的高度:比别处(48dp)矮 6dp。
 *
 * 矮下来的这几 dp 让给下面的 [ChatFavorLine],于是顶栏整体只多出「一行小字」的高度,
 * 而返回键 / 三条杠 / 角色名相对原来还往上挪了一点点 —— 看着是给好感腾了地方,不是凭空多一块。
 */
private val TITLE_ROW_HEIGHT = 42.dp

/** 好感那一行的字号:11sp 是一行小字,不撑高顶栏,也不跟角色名抢注意力。 */
private val STRIP_FONT_SIZE = 11.sp

/**
 * 标题行下面那行**好感度**。
 *
 * 标题栏里只留这一项,位置还是原来的左上角,但**没有底框了**:不画圆角矩形、不铺底色,
 * 就是一行小字 —— 顶栏不再多出一条「小条」,好感度也不再被框在一个盒子里。
 *
 * 它依旧是**活的**:换角色、来新消息(总结会把新状态并进好感度)、导演指令 / 场景面板保存
 * 都会重查一次 memory.db 里那一行;还没查完时先占位显示「好感 --」,宽度不会来回跳。
 *
 * 时间与世界状态**不在这里显示**(顶栏只保留好感);角色代入时整行仍可点,
 * 点开的是场景表单(时间 / 地点 / 天气)。本体代入没有剧情时钟,调用方传 null → 不可点。
 */
@Composable
private fun ChatFavorLine(chat: Chat, viewModel: MainViewModel, onOpenScene: (() -> Unit)?) {
  val context = LocalContext.current
  var favorability by remember(chat.friend.id) { mutableStateOf<Int?>(null) }
  // 好感存在 memory.db(要查一次库)。刷新信号:换角色、来了新消息、导演指令 / 场景面板保存
  val rounds = chat.msgs.size
  val clockNotice = viewModel.clockNotice
  val memoryVersion = viewModel.memoryVersion
  LaunchedEffect(chat.friend.id, rounds, clockNotice, memoryVersion) {
    favorability = viewModel.favorability(context, chat.friend.id)
  }
  Row(
    Modifier
      .fillMaxWidth()
      .then(if (onOpenScene != null) Modifier.clickable(onClick = onOpenScene) else Modifier)
      // 左边 20dp = 原来小条的外边距 12dp + 内边距 8dp:去掉白框后文字位置一点没动
      .padding(start = 20.dp, end = 12.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    // 左上角:当前好感度。还没查完库时先占个「--」,这一行的宽度就不会来回跳
    Text(
      t("好感 {0}", favorability ?: "--"),
      fontSize = STRIP_FONT_SIZE,
      color = AppTheme.colors.textSecondary,
      maxLines = 1
    )
  }
}

/**
 * 输入栏上方的一行状态:正在等回复时显示「对方正在输入...」,请求失败时显示原因。
 *
 * 失败原因只是这一轮请求的状态,不进聊天记录:它不是谁说过的话,点一下就能收起。
 */
@Composable
private fun ChatStatusLine(
  error: String?,
  notice: String?,
  replying: Boolean,
  onDismissError: () -> Unit,
  onDismissNotice: () -> Unit,
) {
  val text = error ?: notice ?: if (replying) "对方正在输入..." else null
  if (text == null) return
  val dismiss = if (error != null) onDismissError else if (notice != null) onDismissNotice else null
  Row(
    Modifier
      .fillMaxWidth()
      .background(AppTheme.colors.background)
      .clickable(enabled = dismiss != null, onClick = { dismiss?.invoke() })
      .padding(horizontal = 16.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      text,
      Modifier.weight(1f),
      fontSize = 12.sp,
      color = if (error != null) AppTheme.colors.badge else AppTheme.colors.textSecondary,
      maxLines = 3,
      overflow = TextOverflow.Ellipsis
    )
    if (dismiss != null) {
      Text("知道了", Modifier.padding(start = 12.dp), fontSize = 12.sp, color = AppTheme.colors.iconCurrent)
    }
  }
}

/** 输入框右侧按钮的直径:附件和发送必须一样大,并排时视觉重量才一致。 */
private val BAR_BUTTON_SIZE = 36.dp

/** 输入文字的行高:输入框能长到多高由它算出来,不能交给字体 metrics 决定。 */
private val INPUT_LINE_HEIGHT = 20.sp
/** 文字与输入框底色之间上下各留多少。 */
private val INPUT_TEXT_PADDING = 10.dp
/** 单行时输入框的视觉高度(行高 + 上下留白),和固定高度那一版保持一致。 */
private val INPUT_MIN_HEIGHT = 40.dp
/** 输入框最多长到几行:再多就不再变高,改成框内滚动。 */
private const val INPUT_MAX_LINES = 4
/** 按钮外圈留白:扩大点击区,同时不让按钮贴住输入框和屏幕右边缘。 */
private val BAR_BUTTON_PADDING = 4.dp

/**
 * 聊天页底栏:输入栏 + 可从屏幕底边展开的附件面板。
 *
 * 面板**不在输入栏上方**,也不是锚在加号旁的下拉菜单 —— 它排在输入栏下面、自己占住屏幕底边,
 * 展开时把输入栏顶上去(微信 / QQ / Telegram 的「+」都是这个交互,位移方向和输入法弹起一致)。
 * 主聊天和开发者控制台都用这一个组件,两边的附件入口长得一样。
 */
@Composable
fun ChatBottomBar(
  onSend: (String) -> Unit,
  /**
   * 底部面板的内容(入口网格 / 指令帮助表 / 场景表单 / 记忆设置)。null 表示这页没有附件入口,
   * 加号只作视觉占位,和发送按钮并排时重量一致。
   */
  sheet: (@Composable () -> Unit)? = null,
  sheetOpen: Boolean = false,
  onSheetOpenChange: (Boolean) -> Unit = {},
  /**
   * 外部托管的输入内容:非 null 时输入框由调用方持有(而不是自己 remember 一份)。
   *
   * 开发者控制台的「两步发送」需要它:第一次点发送后输入框被清空、内容进了报文编辑页,
   * 用户在那里取消时要把原文放回输入框——这份文本不能跟着输入框的内部状态一起丢掉。
   */
  draft: String? = null,
  onDraftChange: (String) -> Unit = {},
  /** 输入框焦点变化(附录 A:打开输入框输入时暂停计时,关闭输入框即恢复)。 */
  onFocusChanged: (Boolean) -> Unit = {},
  /** 输入与发送是否可用:固化记忆期间整条输入栏禁用(模块 4.3)。 */
  enabled: Boolean = true,
) {
  var internalText by remember { mutableStateOf("") }
  val editingText = draft ?: internalText
  val writeText: (String) -> Unit = { if (draft == null) internalText = it else onDraftChange(it) }
  val canSend = enabled && editingText.isNotBlank()
  val focusManager = LocalFocusManager.current
  val send = {
    val text = editingText.trim()
    if (enabled && text.isNotEmpty()) {
      onSend(text)
      writeText("")
    }
  }
  Column {
    ChatInputRow(
      editingText = editingText,
      writeText = writeText,
      send = send,
      canSend = canSend,
      enabled = enabled,
      hasSheet = sheet != null,
      sheetOpen = sheetOpen,
      onToggleSheet = {
        // 展开前先收键盘:面板要占的就是键盘那一块地方,两个同时在场只会互相遮挡
        if (!sheetOpen) focusManager.clearFocus()
        onSheetOpenChange(!sheetOpen)
      },
      onTextPressed = { if (sheetOpen) onSheetOpenChange(false) },
      onFocusChanged = onFocusChanged,
    )
    if (sheet != null) {
      // 面板排在输入栏**下面**,并自己让出键盘 / 导航栏的空间:
      // 展开时它从屏幕底边长出来、把输入栏顶上去,和输入法弹起是同一个位移方向。
      AnimatedVisibility(
        visible = sheetOpen,
        enter = expandVertically(
          animationSpec = tween(durationMillis = 180),
          expandFrom = Alignment.Bottom
        ) + fadeIn(animationSpec = tween(durationMillis = 120)),
        exit = shrinkVertically(
          animationSpec = tween(durationMillis = 160),
          shrinkTowards = Alignment.Bottom
        ) + fadeOut(animationSpec = tween(durationMillis = 100)),
      ) {
        Column(
          Modifier
            .fillMaxWidth()
            .sheetBottomSpace()
            .background(AppTheme.colors.bottomBar)
        ) {
          sheet()
        }
      }
    }
  }
}

/**
 * 底部面板要让出的空间:键盘弹起时让出键盘(面板被顶到键盘上方,场景表单里填时间时才不会被挡住),
 * 否则让出导航栏。
 *
 * 和 [TabBar] 的 `bottomBarSpace` 一样在**布局阶段**读值:键盘动画期间 inset 逐帧变化,
 * 放在组合阶段读会让整个面板每帧重组。
 */
@Composable
private fun Modifier.sheetBottomSpace(): Modifier {
  val imeInsets = WindowInsets.ime
  val navigationInsets = WindowInsets.navigationBars
  val density = LocalDensity.current
  return layout { measurable, constraints ->
    val bottom = maxOf(
      imeInsets.getBottom(density),
      navigationInsets.getBottom(density)
    ).coerceAtLeast(0)
    val placeable = measurable.measure(
      constraints.copy(maxHeight = (constraints.maxHeight - bottom).coerceAtLeast(0))
    )
    layout(placeable.width, placeable.height + bottom) {
      placeable.placeRelative(0, 0)
    }
  }
}

/** 输入栏本体(输入框 + 加号 + 发送)。拆出来只为让 [ChatBottomBar] 里「输入栏 + 面板」的结构看得清。 */
@Composable
private fun ChatInputRow(
  editingText: String,
  writeText: (String) -> Unit,
  send: () -> Unit,
  canSend: Boolean,
  enabled: Boolean,
  hasSheet: Boolean,
  sheetOpen: Boolean,
  onToggleSheet: () -> Unit,
  onTextPressed: () -> Unit,
  onFocusChanged: (Boolean) -> Unit,
) {
  TabBar(followsIme = true, reserveBottomSpace = !sheetOpen) {
    // 点输入框就收起面板(然后键盘自己弹出来):读交互事件而不是给输入框盖一层 clickable,
    // 盖上去会抢掉 BasicTextField 自己的聚焦与光标定位。
    val textInteraction = remember { MutableInteractionSource() }
    val pressed = rememberUpdatedState(onTextPressed)
    LaunchedEffect(textInteraction) {
      textInteraction.interactions.collect { if (it is PressInteraction.Press) pressed.value() }
    }
    // 输入框高度跟着内容长:单行时仍是 40dp,最多长到 4 行,再多就固定在 4 行高、内容在框内滚动。
    // 行高换成 dp 时已经把系统字体缩放算进去,大字号下 4 行的高度也跟着变高。
    val maxInputHeight = with(LocalDensity.current) {
      INPUT_LINE_HEIGHT.toDp() * INPUT_MAX_LINES + INPUT_TEXT_PADDING * 2
    }
    BasicTextField(
      editingText, onValueChange = writeText,
      modifier = Modifier
        .weight(1f)
        .padding(4.dp, 8.dp)
        // 不能写死 height:写死之后内容多少行都显示在同一格里,多出来的直接被裁掉
        .heightIn(min = INPUT_MIN_HEIGHT, max = maxInputHeight)
        .clip(MaterialTheme.shapes.small)
        .background(AppTheme.colors.textFieldBackground)
        .padding(start = 8.dp, top = INPUT_TEXT_PADDING, end = 8.dp, bottom = INPUT_TEXT_PADDING)
        .onFocusChanged { onFocusChanged(it.isFocused) },
      enabled = enabled,
      cursorBrush = SolidColor(AppTheme.colors.textPrimary),
      textStyle = TextStyle(
        fontSize = 15.sp,
        lineHeight = INPUT_LINE_HEIGHT,
        color = AppTheme.colors.textPrimary
      ),
      maxLines = INPUT_MAX_LINES,
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
      keyboardActions = KeyboardActions(onSend = { send() }),
      interactionSource = textInteraction,
    )
    val plusRotation by animateFloatAsState(
      targetValue = if (sheetOpen) PLUS_OPEN_ROTATION else 0f
    )
    if (hasSheet) {
      // 有面板:加号是面板开关,展开时转成「×」
      Icon(
        painterResource(R.drawable.ui_plus_frame),
        contentDescription = "附件",
        Modifier
          .align(Alignment.CenterVertically)
          .clickable(enabled = enabled, onClick = onToggleSheet)
          .rotate(plusRotation)
          .padding(BAR_BUTTON_PADDING)
          .size(BAR_BUTTON_SIZE),
        tint = AppTheme.colors.textPrimary
      )
    } else {
      // 没有面板时,加号只是视觉占位(和发送按钮并排的重量一致)
      Icon(
        painterResource(R.drawable.ui_plus_frame),
        contentDescription = "附件",
        Modifier
          .align(Alignment.CenterVertically)
          .padding(BAR_BUTTON_PADDING)
          .size(BAR_BUTTON_SIZE),
        tint = AppTheme.colors.textPrimary
      )
    }
    SendButton(
      modifier = Modifier.align(Alignment.CenterVertically),
      canSend = canSend,
      onSend = send,
    )
  }
}

/** 面板展开时加号转成的角度(转 45° 就是「×」)。 */
private const val PLUS_OPEN_ROTATION = 45f

/**
 * 输入框右侧的发送按钮:有文字时从右边「长出来」。
 *
 * 它不占用附件按钮的位置,而是自己挤出一块宽度——展开动画一帧帧把附件按钮往左推,
 * 输入框(weight 1f)同时被挤窄,所以看起来是滑过去,而不是加号突然被换成小飞机。
 *
 * 单独拆成函数,是为了让 [AnimatedVisibility] 落到顶层的那个重载上——
 * 直接写在 [TabBar] 的 RowScope 里会和 RowScope.AnimatedVisibility 抢解析。
 */
@Composable
private fun SendButton(
  modifier: Modifier = Modifier,
  canSend: Boolean,
  onSend: () -> Unit,
) {
  AnimatedVisibility(
    visible = canSend,
    modifier = modifier,
    enter = expandHorizontally(
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      ),
      expandFrom = Alignment.End
    ) + fadeIn(animationSpec = tween(durationMillis = 120)),
    exit = shrinkHorizontally(
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      ),
      shrinkTowards = Alignment.End
    ) + fadeOut(animationSpec = tween(durationMillis = 120)),
  ) {
    Box(Modifier.padding(BAR_BUTTON_PADDING)) {
      Box(
        Modifier
          .size(BAR_BUTTON_SIZE)
          .clip(CircleShape)
          .background(AppTheme.colors.fab)
          .clickable(onClick = onSend),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          painterResource(R.drawable.ui_send_arrow),
          contentDescription = "发送",
          Modifier.size(20.dp),
          tint = AppTheme.colors.onFab
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageItem(
  msg: Msg,
  selected: Boolean = false,
  selectionMode: Boolean = false,
  showMenu: Boolean = false,
  modifier: Modifier = Modifier,
  onLongPress: () -> Unit = {},
  onTap: () -> Unit = {},
  onDismissMenu: () -> Unit = {},
  onCopy: () -> Unit = {},
  onDelete: () -> Unit = {},
  onRollback: () -> Unit = {},
  onMultiSelect: () -> Unit = {},
) {
  // 系统输出(角色卡背景):不属于任何一方,居中显示,走另一套渲染
  if (msg.system) {
    SystemMessageItem(
      msg = msg,
      selected = selected,
      selectionMode = selectionMode,
      showMenu = showMenu,
      modifier = modifier,
      onLongPress = onLongPress,
      onTap = onTap,
      onDismissMenu = onDismissMenu,
      onCopy = onCopy,
      onDelete = onDelete,
      onMultiSelect = onMultiSelect,
    )
    return
  }
  val mine = msg.from == User.Me
  val bubbleColor = if (mine) AppTheme.colors.bubbleMe else AppTheme.colors.bubbleOthers
  // drawBehind 不在 @Composable 作用域里,颜色必须先取好
  val selectedTint = AppTheme.colors.badge.copy(alpha = 0.16f)
  val haptic = LocalHapticFeedback.current
  Row(
    modifier
      .fillMaxWidth()
      .padding(8.dp),
    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
  ) {
    if (!mine) UserAvatar(msg.from, size = 40.dp)
    if (selectionMode && !mine) SelectMark(selected)
    Box {
      Column(
        Modifier
          .clip(RoundedCornerShape(4.dp))
          .combinedClickable(
            onClick = onTap,
            onLongClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              onLongPress()
            }
          )
          // 用 drawWithCache:气泡路径只在尺寸/选中态变化时重建,滚动时不再每帧重算
          .drawWithCache {
            val bubble = Path().apply {
              val rect = RoundRect(
                10.dp.toPx(),
                0f,
                size.width - 10.dp.toPx(),
                size.height,
                4.dp.toPx(),
                4.dp.toPx()
              )
              addRoundRect(rect)
              // 小尖角指向说话的人:自己发朝右,对方发朝左
              if (mine) {
                moveTo(size.width - 10.dp.toPx(), 15.dp.toPx())
                lineTo(size.width - 5.dp.toPx(), 20.dp.toPx())
                lineTo(size.width - 10.dp.toPx(), 25.dp.toPx())
              } else {
                moveTo(10.dp.toPx(), 15.dp.toPx())
                lineTo(5.dp.toPx(), 20.dp.toPx())
                lineTo(10.dp.toPx(), 25.dp.toPx())
              }
              close()
            }
            onDrawBehind {
              drawPath(bubble, bubbleColor)
              // 选中时盖一层淡红底色,和没选中的区分开
              if (selected) drawPath(bubble, selectedTint)
            }
          }
          .padding(20.dp, 10.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
      ) {
        // 深度思考:思考过程收在气泡顶部的一小块里,点标题展开 / 收起。
        // 设置里那个开关关掉时整块不打印(见 ThinkingSetting.showThinking) —— 思考照样在服务端发生。
        val thinking = msg.thinking?.takeIf { it.isNotBlank() }
        if (!mine && thinking != null && ThinkingSetting.showThinking) {
          ThinkingBlock(thinking)
        }
        Text(
          msg.text,
          color = if (mine) AppTheme.colors.textPrimaryMe else AppTheme.colors.textPrimary
        )
        // Self-insert 会话:气泡里带一条本地时间,标记这一轮发生在几点几分
        msg.time?.let { time ->
          Text(
            time,
            Modifier.padding(top = 4.dp),
            fontSize = 10.sp,
            color = AppTheme.colors.textSecondary
          )
        }
        // 「全部显示」:这一轮落盘时的记忆索引,只挂在 AI 回复那一侧。
        // 没有自己的开关 —— 调试模式开着就显示,关掉就不显示。「全部显示」这个动作
        // 因此完全由 DevMode 决定,这里读的也是它。
        if (!mine && DevMode.enabled) {
          msg.memory?.let { memory ->
            Text(
              memory.label(),
              Modifier.padding(top = 4.dp),
              fontSize = 10.sp,
              color = AppTheme.colors.textSecondary
            )
          }
        }
      }
      // 菜单锚定在这条气泡上,从它旁边长出来,而不是从屏幕底部弹出
      DropdownMenu(
        expanded = showMenu,
        onDismissRequest = onDismissMenu,
        offset = if (mine) DpOffset((-112).dp, 0.dp) else DpOffset(0.dp, 0.dp),
      ) {
        MenuRow("复制") { onCopy() }
        MenuRow("删除") { onDelete() }
        // 回滚 = 「这条我说的话没发出去」:只能用于自己发的消息。
        // 对方的消息没有「重说一遍」的语义,截断到它之前会连带删掉自己那句话,
        // 且没有原话可以放回输入框,所以干脆不提供这个入口。
        if (mine) MenuRow("回滚") { onRollback() }
        MenuRow("多选") { onMultiSelect() }
      }
    }
    if (selectionMode && mine) SelectMark(selected)
    if (mine) UserAvatar(msg.from, size = 40.dp)
  }
}

/**
 * 系统输出的一条消息(目前只有角色卡的「背景」)。
 *
 * 位置:既不是对方说的话(不靠左),也不是用户打的字(不靠右),所以**居中**摆。
 * 样式:它不是一次发言,所以不用气泡,给一块**淡蓝半透明的小框**(底色 10%、同色细边 20%,
 * 文字比对话正文小一号且取略深的蓝),内容以「背景:......」的形式写在框里。
 *
 * 其它行为一律与普通消息相同:长按有复制 / 删除 / 多选,多选时能被勾上,删除也走同一套落盘。
 * 唯独**没有回滚**:回滚的语义是「这句话我不发了,改一改重说」,而系统输出的原文不在输入框里,
 * 截断到它之前会连开场一起抹掉。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SystemMessageItem(
  msg: Msg,
  selected: Boolean,
  selectionMode: Boolean,
  showMenu: Boolean,
  modifier: Modifier = Modifier,
  onLongPress: () -> Unit,
  onTap: () -> Unit,
  onDismissMenu: () -> Unit,
  onCopy: () -> Unit,
  onDelete: () -> Unit,
  onMultiSelect: () -> Unit,
) {
  val haptic = LocalHapticFeedback.current
  // drawWithCache 用不上(这里是不带尖角的普通圆角块),颜色直接取好
  val frameColor = if (selected) AppTheme.colors.badge.copy(alpha = 0.16f) else AppTheme.colors.systemBubble
  Row(
    modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.Top
  ) {
    if (selectionMode) SelectMark(selected)
    // 外层只负责限宽(长背景最多占这么宽),内层按内容收缩:短文本不会被拉成一整块
    Box(Modifier.fillMaxWidth(SYSTEM_MSG_WIDTH), contentAlignment = Alignment.Center) {
      Box {
        Column(
          Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(frameColor)
            .border(0.5.dp, AppTheme.colors.systemBubbleBorder, RoundedCornerShape(6.dp))
            .combinedClickable(
              onClick = onTap,
              onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPress()
              }
            )
            .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
          Text(
            SYSTEM_MSG_PREFIX + msg.text,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = AppTheme.colors.systemText
          )
          // 与普通气泡一致:Self-insert 会话里的时间戳同样落在系统输出上(目前不会出现)
          msg.time?.let { time ->
            Text(
              time,
              Modifier.padding(top = 2.dp),
              fontSize = 10.sp,
              color = AppTheme.colors.textSecondary
            )
          }
        }
        DropdownMenu(expanded = showMenu, onDismissRequest = onDismissMenu) {
          MenuRow("复制") { onCopy() }
          MenuRow("删除") { onDelete() }
          MenuRow("多选") { onMultiSelect() }
        }
      }
    }
  }
}

/**
 * 系统输出小框里固定的前缀。目前系统输出只有角色卡「背景」一种,
 * 所以不给 [Msg] 加类型字段,前缀直接写死;将来多出别的种类再换成字段。
 * 只加在渲染上,消息本体的文本(要发给模型、要落盘的内容)不含这个前缀。
 */
private const val SYSTEM_MSG_PREFIX = "背景:"

/** 系统输出卡片最多占对话宽度的多少:留出两侧空白,和左右两列的气泡区分开。 */
private const val SYSTEM_MSG_WIDTH = 0.78f

@Composable
private fun MenuRow(text: String, onClick: () -> Unit) {
  DropdownMenuItem(onClick = onClick) {
    Text(text, fontSize = 15.sp, color = AppTheme.colors.textPrimary)
  }
}

/** 多选模式下气泡旁的小圆勾。 */
@Composable
private fun SelectMark(selected: Boolean) {
  Box(
    Modifier
      .padding(horizontal = 6.dp)
      .size(22.dp)
      .clip(CircleShape)
      .background(
        if (selected) AppTheme.colors.badge else AppTheme.colors.more.copy(alpha = 0.35f)
      ),
    contentAlignment = Alignment.Center
  ) {
    if (selected) {
      Icon(
        Icons.Filled.Check,
        contentDescription = "已选择",
        Modifier.size(14.dp),
        tint = AppTheme.colors.onBadge
      )
    }
  }
}
