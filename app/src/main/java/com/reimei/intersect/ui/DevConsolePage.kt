package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import androidx.compose.runtime.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.R
import com.reimei.intersect.MainViewModel
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiKeyStore
import com.reimei.intersect.data.ApiModels
import com.reimei.intersect.data.ApiProvider
import com.reimei.intersect.data.ApiUsage
import com.reimei.intersect.data.BugReport
import com.reimei.intersect.data.DevApiClient
import com.reimei.intersect.data.DevApiResult
import com.reimei.intersect.data.DevCharacter
import com.reimei.intersect.data.DevConsoleCore
import com.reimei.intersect.data.DevConsoleEndpoint
import com.reimei.intersect.data.DevConsoleStore
import com.reimei.intersect.data.DevCredential
import com.reimei.intersect.data.DevExchange
import com.reimei.intersect.data.DevLogFiles
import com.reimei.intersect.data.ExportAccess
import com.reimei.intersect.data.DevMsg
import com.reimei.intersect.data.DevParamSpec
import com.reimei.intersect.data.DevRedact
import com.reimei.intersect.data.DevRequestConfig
import com.reimei.intersect.data.ImmediateMemoryState
import com.reimei.intersect.data.Item
import com.reimei.intersect.data.ItemStore
import com.reimei.intersect.data.MemoryJobs
import com.reimei.intersect.data.MemoryRounds
import com.reimei.intersect.data.MemoryStore
import com.reimei.intersect.data.MemorySummaryResult
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.RoleplayMode
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.UsageLog
import com.reimei.intersect.data.UsagePlan
import com.reimei.intersect.data.UsageSchema
import com.reimei.intersect.data.UsageStatus
import com.reimei.intersect.data.UsageUnmetered
import com.reimei.intersect.data.User
import com.reimei.intersect.data.inspect.Inspector
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.world.Space
import com.reimei.intersect.data.world.SpaceStore
import com.reimei.intersect.data.world.WorldStore
import com.reimei.intersect.percentOffsetX
import com.reimei.intersect.ui.theme.AppTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 输出区最多留多少行事件,超出丢最旧的,避免无限涨。 */
private const val MAX_LOG_LINES = 300

/** 输入历史最多留多少条(命令与消息)。 */
private const val MAX_HISTORY = 60

/** 「报文」页最多留多少轮。每轮都带着完整请求体与响应体(各可达 1 MiB),不设上限迟早吃光内存。 */
private const val MAX_EXCHANGES = 30

/** 超过这个长度的报文不再重新缩进(整段 JSON 排版的副本比它本身还大)。 */
private const val PRETTY_LIMIT = 64 * 1024

/**
 * 控制台自己的物品目录挂在哪。
 *
 * 物品目录([ItemStore])是按「角色 id」分开存的;控制台没有通讯录里的角色,就用这个保留 id
 * 单独存一份,和任何好友的物品互不相干。好友 id 由 [FriendsStore.newFriendId] 生成
 * (`friend_<时间戳>`)或来自内置的助手,不会撞上它。
 */
private const val DEV_CONSOLE_ID = "dev-console"

/**
 * 开发者控制台:一个深色终端风格的调试面板。
 *
 * 布局从上到下:顶栏(返回 / 标题 / 对话↔终端 / 报文) → 请求配置条(模型 / 深度思考 / 联网搜索)
 * → **状态行**(执行状态 · 耗时 · HTTP 状态码) → **连续输出区**([DevConsoleTerminal],等宽字体,
 * 自动跟随最新一行,可暂停跟随 / 复制 / 保存 / 清空) → **输入区**([DevTerminalInput],
 * 单独的输入行 + 工具面板)。输入区和输出区是分开的两块,不采用传统表单布局。
 *
 * 输入区的约定(像 shell 一样):
 * - 以 `/` 开头的是本应用命令:`/help` `/clear` `/copy` `/save` `/pause` `/follow` `/history` `/raw` `/cancel`;
 * - 要发送以 `/` 开头的正文,写成 `//` 开头;
 * - 其余内容照旧走两步发送:先把这一轮的完整报文拼好推到「本次请求体」页,确认 / 细改后再发。
 *
 * 顶栏右侧:「对话 / 终端」在气泡列表与终端输出之间切换(气泡仍可长按复制 / 删除 / 回滚 / 多选);
 * 「报文」逐轮列出完整请求体与响应(展示前已过 [DevRedact])。
 *
 * 安全边界:
 * - 输出区只收 [DevEvent] 事件与数字 —— 请求体、响应、端点、模型名、异常原文都进不了日志,
 *   所以复制 / 保存出去的日志天然不含敏感内容;
 * - 展示给用户的错误文案与报文先过 [DevRedact](已知 KEY 原文 + `Authorization` / `Bearer` / `sk-` 这类形状);
 * - [DevSecretMask] 只负责输入框里的星号遮蔽(visual transformation),不当脱敏规则用。
 *
 * 凭据按**端点绑定**([DevConsoleEndpoint.bind]):端点归一化后与保存的 KEY 逐字相等才命中;
 * 命中多条或一条都不命中一律拒绝发送 —— 不按域名、不按模型、也不退回「第一条 KEY」。
 * 发送与用量归属用的是同一条已绑定的 KEY 与同一个归一化端点。
 *
 * 发送侧是**单飞**的:`sending` 在发起前置位,发送中再点「执行」或再次调用 dispatch 都不会发出第二笔;
 * 一笔请求只产生一次终态回调,所以消耗统计也只会记一条。
 */
@Composable
fun DevConsole(
  modifier: Modifier = Modifier,
  viewModel: MainViewModel,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val clipboard = LocalClipboardManager.current

  var config by remember { mutableStateOf(DevConsoleStore.load(context)) }
  /** 控制台的角色设定:只在控制台里用,不写进通讯录。 */
  var character by remember { mutableStateOf(DevConsoleStore.loadCharacter(context)) }
  /** 控制台角色自己的唯一 ID(第一次进控制台时发号):消息编码里代表「对方」。 */
  val peerUid = remember { DevConsoleStore.characterUid(context) }
  /** 控制台角色的扮演模式:与角色设定一样只属于控制台,不碰通讯录里的任何角色。 */
  var mode by remember { mutableStateOf(DevConsoleStore.loadMode(context)) }
  // 聊天记录会落盘:退出控制台 / 重启进程后接着上次的记录继续,不再每次从零开始
  val messages = remember {
    mutableStateListOf<DevMsg>().apply { addAll(DevConsoleStore.loadMessages(context)) }
  }
  /**
   * 是否在每条气泡下方显示它自己的编码(发送方 UID v 接收方 UID:精确到秒的时间)。
   *
   * 和主聊天附件菜单里的「全部显示」是同一套开关:默认显示,不想看就点「收起全部」。
   */
  var showCodes by remember { mutableStateOf(true) }

  // —— 输出区(终端):只收 [DevEvent] 事件与数字 ——
  val logs = remember { mutableStateListOf<DevLogLine>() }
  var nextLogId by remember { mutableStateOf(0L) }
  /** 是否自动跟随最新一行;手动往上滑(或输 /pause)会关掉。 */
  var following by remember { mutableStateOf(true) }
  /** 输出区上方的一次性提示(已复制 N 行 / 保存到哪),不写进日志本身。 */
  var logNotice by remember { mutableStateOf<String?>(null) }
  /** 当前 / 上一次请求的状态、耗时与 HTTP 状态码(状态行显示)。 */
  var requestState by remember { mutableStateOf(DevRequestState.IDLE) }
  var elapsedMs by remember { mutableStateOf<Long?>(null) }
  var httpStatus by remember { mutableStateOf<Int?>(null) }
  var startedAt by remember { mutableStateOf(0L) }
  var sending by remember { mutableStateOf(false) }
  /** 正在跑的那一笔请求:取消命令 / 取消按钮要能中止它。 */
  var activeJob by remember { mutableStateOf<Job?>(null) }
  /** 输入历史(命令与消息原文,最新的在最后);历史面板点一条回填输入框。 */
  val history = remember { mutableStateListOf<String>() }
  var showHistory by remember { mutableStateOf(false) }
  /** 对话(气泡)视图开关:默认显示终端输出区。 */
  var showChat by remember { mutableStateOf(false) }

  val exchanges = remember { mutableStateListOf<DevExchange>() }
  /** 下一轮报文的序号:由它编号,淘汰旧报文时序号不会跟着回退。 */
  var nextExchange by remember { mutableStateOf(1) }
  var showExchanges by remember { mutableStateOf(false) }
  var showEditor by remember { mutableStateOf(false) }
  var showCharacter by remember { mutableStateOf(false) }
  var showMode by remember { mutableStateOf(false) }
  /** 拼好待确认的报文;非 null 时「本次请求体」页在屏幕上。 */
  var pending by remember { mutableStateOf<PendingRequest?>(null) }
  /** 控制台的物品目录(自己的那份,不混进任何好友名下)。 */
  val items = remember { mutableStateListOf<Item>() }
  var showCharacterInfo by remember { mutableStateOf(false) }
  var showItems by remember { mutableStateOf(false) }
  var showAddItem by remember { mutableStateOf(false) }
  /** 控制台的空间拓扑(自己那份,挂在 [DEV_CONSOLE_ID] 上,不进任何好友名下)。 */
  val spaces = remember { mutableStateListOf<Space>() }
  var showSpaces by remember { mutableStateOf(false) }
  var showAddSpace by remember { mutableStateOf(false) }
  /** 当前地点跟着世界状态走(与主聊天同一个写入口 [WorldStore])。 */
  var currentSpace by remember { mutableStateOf("") }
  /** 记忆库:和主聊天同一页([MemoryLibraryPage]),只是记忆挂在控制台自己的保留 id 上。 */
  var showMemory by remember { mutableStateOf(false) }
  /** 记忆压测面板(TASK-04):三个上帝按钮(注入假数据 / 强制总结 / 状态看板)。 */
  var showStress by remember { mutableStateOf(false) }
  /** Inspector 轻量工具(F2):批量导出当前角色的调试记录 / 注入一条假轮次。 */
  var showInspectorTools by remember { mutableStateOf(false) }
  /** 输入框内容由控制台持有:取消本轮时要把原文放回输入框,不能随输入框内部状态一起丢。 */
  var draftText by remember { mutableStateOf("") }
  /** 工具面板是否展开(点「工具」从输入区上方长出来)。 */
  var attachOpen by remember { mutableStateOf(false) }
  /** 模型选择页:列出当前这家接口的所有模型,点了就换(同一个 API 的不同模型)。 */
  var showModelPicker by remember { mutableStateOf(false) }

  // 多选与气泡菜单:与主聊天([ConversationPage])同一套交互 —— 长按出菜单,多选后顶栏换成操作条
  val selected = remember { mutableStateListOf<DevMsg>() }
  val selectionMode = selected.isNotEmpty()
  /** 长按哪条就在哪条旁边弹菜单;null 表示没有打开的菜单。 */
  var menuMsg by remember { mutableStateOf<DevMsg?>(null) }
  /** 待确认删除的消息,null 表示没有弹确认框。 */
  var pendingDelete by remember { mutableStateOf<List<DevMsg>?>(null) }
  /** 待确认回滚的那条消息(删掉它以及它之后的所有消息),null 表示没有弹确认框。 */
  var pendingRollback by remember { mutableStateOf<DevMsg?>(null) }

  /** 已保存的 KEY 原文:只用于输入框星号遮蔽与日志 / 错误 / 报文脱敏,不外传。 */
  val knownKeys = remember(config) {
    ApiKeyStore.load(context).map { it.key }.filter { it.isNotBlank() }
  }
  val secretMask = remember(knownKeys) { DevSecretMask(knownKeys) }
  val secretPattern = remember(knownKeys) { DevRedact.patternFor(knownKeys) }

  /**
   * 展示给用户 / 写进报文的文本统一走这一处脱敏。
   *
   * [extra] 是本次请求实际绑定的那把 KEY:它可能与页面缓存的快照不同步(KEY 页改完回来),
   * 带上它就不靠快照碰运气。
   */
  fun redact(text: String, extra: String? = null): String =
    DevRedact.mask(text, if (extra == null) secretPattern else DevRedact.patternFor(knownKeys + extra))

  /** 往输出区写一条事件(只收事件与数字,绝不收自由文本)。 */
  fun emit(event: DevEvent, vararg numbers: Long) {
    val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
    logs.add(DevLogLine(nextLogId++, stamp, event, numbers.toList()))
    while (logs.size > MAX_LOG_LINES) logs.removeAt(0)
  }

  /** 新增一条消息并立刻落盘:控制台的聊天不会因为退出页面或重启进程被清零。 */
  fun append(msg: DevMsg) {
    messages.add(msg)
    DevConsoleStore.saveMessages(context, messages.toList())
  }

  /**
   * 控制台自己的对话轮次(用户一句 + 模型一句为一轮)。
   *
   * 控制台的记录是 [DevMsg],按同一套规则转成 [Msg] 再交给 [MemoryRounds] 分组,
   * 这样记忆库里的总结、覆盖轮次与主聊天是同一把尺子。
   */
  fun consoleRounds(): List<List<Msg>> {
    val devCharacter = User(DEV_CONSOLE_ID, "控制台角色", R.drawable.ui_avatar_helper)
    return MemoryRounds.group(
      messages.filter { !it.error }.map { msg ->
        Msg(
          from = if (msg.role == "user") User.Me else devCharacter,
          text = msg.text,
          time = msg.time,
        )
      }
    )
  }

  /** 删掉若干条消息并落盘;按对象身份匹配,内容相同的两条各删各的。 */
  fun deleteMsgs(targets: Collection<DevMsg>) {
    if (targets.isEmpty()) return
    val before = messages.size
    messages.removeAll { msg -> targets.any { it === msg } }
    DevConsoleStore.saveMessages(context, messages.toList())
    // 记忆层的轮数与覆盖轮次跟着校正:否则「距下次总结」会一直停着不动,
    // 还会继续注入已经被删掉的那段对话的总结
    MemoryStore.reconcile(context.applicationContext, DEV_CONSOLE_ID, consoleRounds().size)
    emit(DevEvent.DELETE, (before - messages.size).toLong())
  }

  /**
   * 回滚到某条消息之前:这条以及它之后的全部消息一起删掉。
   *
   * 调试时最常用的一步 —— 报文改到一半发歪了,直接退回到出问题的那一条前面重来。
   * 与「删除」一样只动控制台自己的聊天记录,不影响主聊天、物品与记忆库。
   */
  fun rollbackTo(msg: DevMsg) {
    val index = messages.indexOfFirst { it === msg }
    if (index < 0) return
    val removed = messages.size - index
    while (messages.size > index) messages.removeAt(messages.lastIndex)
    DevConsoleStore.saveMessages(context, messages.toList())
    MemoryStore.reconcile(context.applicationContext, DEV_CONSOLE_ID, consoleRounds().size)
    emit(DevEvent.ROLLBACK, removed.toLong())
  }

  /** 多选:全选 / 取消全选。 */
  fun selectAll() {
    if (selected.size == messages.size) {
      selected.clear()
    } else {
      selected.clear()
      selected.addAll(messages)
    }
  }

  LaunchedEffect(Unit) {
    items.addAll(ItemStore.load(context.applicationContext, DEV_CONSOLE_ID))
    spaces.addAll(SpaceStore.load(context.applicationContext, DEV_CONSOLE_ID))
    currentSpace = WorldStore.load(context.applicationContext, DEV_CONSOLE_ID, System.currentTimeMillis()).location
    emit(DevEvent.READY)
    emit(DevEvent.RESTORED, messages.size.toLong())
    if (character.isBlank) emit(DevEvent.CHARACTER_EMPTY) else emit(DevEvent.CHARACTER_SET)
    emit(DevEvent.ITEMS, items.size.toLong())
    emit(DevEvent.SPACES, spaces.size.toLong())
  }

  // 发送中每 80ms 刷新一次耗时显示;结束就停
  LaunchedEffect(sending) {
    while (sending) {
      elapsedMs = System.currentTimeMillis() - startedAt
      delay(80)
    }
  }

  /** 物品目录的增删:每次都整体写盘,和主聊天([MainViewModel])那边的做法一致。 */
  fun addItem(name: String, description: String) {
    items.add(Item(ItemStore.newId(), name, description))
    ItemStore.save(context.applicationContext, DEV_CONSOLE_ID, items)
    emit(DevEvent.ITEM_ADDED)
  }

  fun deleteItem(item: Item) {
    items.removeAll { it.id == item.id }
    ItemStore.save(context.applicationContext, DEV_CONSOLE_ID, items)
    emit(DevEvent.ITEM_DELETED)
  }

  /** 空间拓扑的维护:与主聊天的空间管理器同一套语义(同名不重复、删除不动当前地点)。 */
  fun addSpace(name: String, description: String): Boolean {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || spaces.any { it.name == trimmed }) return false
    spaces.add(Space(SpaceStore.newId(), trimmed, description = description.trim()))
    SpaceStore.save(context.applicationContext, DEV_CONSOLE_ID, spaces)
    emit(DevEvent.SPACE_ADDED)
    return true
  }

  fun deleteSpace(space: Space) {
    if (!spaces.removeAll { it.id == space.id }) return
    SpaceStore.save(context.applicationContext, DEV_CONSOLE_ID, spaces)
    emit(DevEvent.SPACE_DELETED)
  }

  fun changeFollowers(space: Space, delta: Int) {
    val index = spaces.indexOfFirst { it.id == space.id }
    if (index < 0) return
    val next = (spaces[index].followers + delta).coerceAtLeast(0)
    if (next == spaces[index].followers) return
    spaces[index] = spaces[index].copy(followers = next)
    SpaceStore.save(context.applicationContext, DEV_CONSOLE_ID, spaces)
  }

  fun setCurrentSpace(space: Space) {
    currentSpace = space.name
    val stored = WorldStore.load(context.applicationContext, DEV_CONSOLE_ID, System.currentTimeMillis())
    WorldStore.save(context.applicationContext, DEV_CONSOLE_ID, stored.at(space.name))
    emit(DevEvent.LOCATION_CHANGED)
  }

  /**
   * 把控制台当前配置绑定到唯一一条已保存的凭据上。
   *
   * 端点先归一化再逐字比较(见 [DevConsoleEndpoint.bind]):不按域名、不按模型、
   * 也不退回「第一条保存的 KEY」—— 那会把请求发到别的账上。
   */
  fun bindCredential(): DevCredential =
    DevConsoleEndpoint.bind(config.endpoint(), ApiKeyStore.load(context))

  /**
   * 一键改请求配置(模型 / 深度思考 / 联网搜索):改完立刻落盘并写一行事件。
   *
   * [next] 为 null 表示请求体不是合法 JSON 对象 —— 这时只提示,不动配置,
   * 免得用户以为「点了没反应」。返回是否真的改了。
   */
  fun applyConfig(next: DevRequestConfig?, what: String): Boolean {
    if (next == null) {
      emit(DevEvent.CONFIG_INVALID)
      return false
    }
    config = next
    DevConsoleStore.save(context, next)
    emit(DevEvent.CONFIG_SAVED)
    return true
  }

  /**
   * 第一下发送:不真的发,先把这一轮的完整报文拼好推给「本次请求体」页。
   *
   * 拼法就是 [DevRequestConfig.payload];这里**不往 [messages] 里加这条 user 消息**——
   * 它还没发出去。等用户在编辑页点发送时才进会话(见 [dispatch]),取消就整轮作废。
   *
   * 返回是否拼好了报文(false 时调用方把原文放回输入框)。
   */
  fun stage(text: String): Boolean {
    if (sending) return false
    // 控制台角色切到 Self-insert 时,控制台发的每轮对话也由时间管理器注入本地时间
    val injectTime = mode == RoleplayMode.SELF_INSERT
    val credential = when (val bound = bindCredential()) {
      is DevCredential.EndpointInvalid -> {
        emit(DevEvent.ENDPOINT_INVALID)
        append(
          DevMsg.intersect(
            "请求地址不是可用的 HTTPS 端点:只能写 https 地址,不能带查询串、片段或账号密码。请到「请求体」里把接口地址改对。",
            error = true,
            peerUid = peerUid,
          )
        )
        return false
      }
      is DevCredential.KeyMissing -> {
        emit(DevEvent.KEY_MISSING)
        append(
          DevMsg.intersect(
            "没有可用的 API KEY。请到「我 → API KEY 管理」里添加一条地址与 ${config.provider} 端点完全一致的配置。",
            error = true,
            peerUid = peerUid,
          )
        )
        return false
      }
      is DevCredential.KeyAmbiguous -> {
        emit(DevEvent.KEY_AMBIGUOUS)
        append(
          DevMsg.intersect(
            "这个端点匹配到多条 API KEY 配置,无法判断该用哪一把:请先在「API KEY 管理」里删掉重复的地址。",
            error = true,
            peerUid = peerUid,
          )
        )
        return false
      }
      is DevCredential.Bound -> bound
    }
    val message = DevMsg.me(
      text,
      time = if (injectTime) TimeManager.nowDateTime() else null,
      peerUid = peerUid,
    )
    // 记忆库:和控制台自己的记忆状态同口径 —— 已总结的轮次不再注入原文
    val memory = MemoryStore.load(context.applicationContext, DEV_CONSOLE_ID)
    val payload = DevConsoleCore.prepare(config, messages.toList() + message, character, items, memory)
    pending = PendingRequest(payload = payload, text = text, injectTime = injectTime, credential = credential)
    emit(DevEvent.DRAFT_READY, payload.length.toLong())
    return true
  }

  /**
   * 第二下发送(「本次请求体」页里的发送):把用户手改过的报文逐字发出去,不再重新拼。
   *
   * [payload] 是编辑页里的最终文本,原样交给 [DevConsoleCore.send];模型名以它为准确,
   * 因为它可能被改成别的模型(消耗统计要跟着变)。
   *
   * 用 [PendingRequest.credential]:发送与用量归属是同一条已绑定的 KEY 与同一个归一化端点。
   */
  fun dispatch(staged: PendingRequest, payload: String) {
    // 防重复发起:一次只允许一笔在飞(取消后 activeJob 才清空)
    if (sending) return
    val credential = staged.credential
    val endpoint = credential.endpoint
    val provider = config.provider
    val model = runCatching { JSONObject(payload).optString("model") }.getOrDefault("")
      .ifBlank { config.model() }
    val streaming = runCatching { JSONObject(payload).optBoolean("stream", false) }.getOrDefault(false)
    append(
      DevMsg.me(
        staged.text,
        time = if (staged.injectTime) TimeManager.nowDateTime() else null,
        peerUid = peerUid,
      )
    )
    emit(DevEvent.REQUEST_STARTED)
    sending = true
    startedAt = System.currentTimeMillis()
    elapsedMs = 0L
    httpStatus = null
    requestState = DevRequestState.SENDING

    // 一笔请求只记一次账:结果与取消两条终态回调里先到的那个赢
    var recorded = false
    var cancelledUsage: ApiUsage? = null
    // 已经落账的那个终态:取消与结果撞在一起时,界面显示的状态要与账本一致
    var recordedState: DevRequestState? = null
    var recordedCode: Int? = null
    fun recordOnce(result: DevApiResult?, cancelled: Boolean, elapsed: Long) {
      if (recorded) return
      recorded = true
      val usage = DevApiClient.usageOf(result) ?: if (cancelled) cancelledUsage else null
      val ok = !cancelled && result is DevApiResult.Ok
      recordedState = when {
        ok -> DevRequestState.OK
        cancelled -> DevRequestState.CANCELLED
        else -> DevRequestState.FAILED
      }
      recordedCode = result?.statusCode?.takeIf { it > 0 }
      val call = UsagePlan.devConsole(
        endpoint = endpoint,
        model = model,
        usage = usage,
        latencyMs = elapsed,
        isStream = streaming,
        status = if (ok) UsageStatus.SUCCESS else UsageStatus.ERROR,
        now = startedAt,
      )
      if (usage != null) {
        // 有 usage:成功 / 失败 / 取消都按流水记下这笔真实消耗
        UsageLog.record(context, call)
      } else {
        // 没有 usage:不编 token,只留「为什么没有」这条事实
        UsageUnmetered.record(
          context, call,
          if (cancelled) MeteringStatus.CANCELLED else MeteringStatus.REQUEST_FAILED,
        )
      }
    }

    val job = scope.launch(start = CoroutineStart.LAZY) {
      try {
        val response = DevConsoleCore.send(
          apiKey = credential.apiKey,
          payload = payload,
          endpoint = endpoint,
          onRequestCancelled = { recordOnce(null, true, System.currentTimeMillis() - startedAt) },
          onRequestResult = { recordOnce(it, false, System.currentTimeMillis() - startedAt) },
          onCancelledUsage = { cancelledUsage = it },
        )
        val result = response.result
        val elapsed = System.currentTimeMillis() - startedAt
        sending = false
        elapsedMs = elapsed
        httpStatus = result.statusCode.takeIf { it > 0 }
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        // 思考链单独提出来:这一轮模型想的什么,调试时要能看见,而不是混在原始响应那一整段 JSON 里
        val thinking = (result as? DevApiResult.Ok)?.reasoning
          ?.takeIf { it.isNotBlank() && it != result.text }
          .orEmpty()
        // 报文可达 1 MiB:脱敏要跑四遍正则,别在组合线程上做
        val pattern = DevRedact.patternFor(knownKeys + credential.apiKey)
        val entry = withContext(Dispatchers.Default) {
          DevExchange(
            index = nextExchange,
            time = time,
            provider = provider,
            endpoint = endpoint,
            status = result.statusCode,
            request = DevRedact.mask(payload, pattern),
            response = DevRedact.mask(response.response, pattern).ifBlank { "(没有响应体)" } +
              (if (response.truncated) "\n[响应捕获已截断]" else "") +
              (if (response.rawExact || response.truncated) "" else "\n[流式响应捕获的尾部可能不完整]"),
            thinking = DevRedact.mask(thinking, pattern),
          )
        }
        nextExchange += 1
        exchanges.add(entry)
        while (exchanges.size > MAX_EXCHANGES) exchanges.removeAt(0)
        when (result) {
          is DevApiResult.Ok -> {
            requestState = DevRequestState.OK
            emit(DevEvent.REQUEST_OK, result.statusCode.toLong(), elapsed)
            append(
              DevMsg.intersect(
                result.text,
                time = if (staged.injectTime) TimeManager.nowDateTime() else null,
                peerUid = peerUid,
                thinking = thinking.ifEmpty { null },
              )
            )
            // 即时记忆层:轮数按控制台自己的对话校正,攒够 20 轮就总结一次(与主聊天同一套规则)
            val rounds = consoleRounds()
            val memoryBefore = MemoryStore.load(context.applicationContext, DEV_CONSOLE_ID)
            val afterRound = MemoryStore.afterRound(
              context = context.applicationContext,
              friendId = DEV_CONSOLE_ID,
              roundsCount = rounds.size,
              injectedBlock = memoryBefore.injectBlock,
            )
            if (afterRound.needsSummary) {
              // 记忆总结用的也是同一把已绑定的 KEY,不另找一条
              val memoryKey = ApiKey(
                id = credential.keyId,
                name = config.provider,
                model = model,
                url = endpoint,
                key = credential.apiKey,
              )
              val launched = MemoryJobs.launch(
                context = context.applicationContext,
                friendId = DEV_CONSOLE_ID,
                apiKey = memoryKey,
                state = afterRound,
                rounds = rounds,
              ) { summary ->
                when (summary) {
                  null -> emit(DevEvent.MEMORY_SKIPPED)
                  is MemorySummaryResult.Ok -> emit(DevEvent.MEMORY_DONE, summary.actualTokens.toLong())
                  is MemorySummaryResult.Fail -> emit(DevEvent.MEMORY_FAILED)
                }
              }
              if (launched) {
                emit(DevEvent.MEMORY_STARTED, ImmediateMemoryState.SUMMARY_EVERY.toLong())
              }
            }
          }

          is DevApiResult.Fail -> {
            requestState = DevRequestState.FAILED
            // 失败文案可能带着服务商回显的请求头 / KEY:先脱敏再展示与落盘
            val message = redact(result.message)
            if (result.statusCode > 0) {
              emit(DevEvent.REQUEST_FAILED, result.statusCode.toLong(), elapsed)
            } else {
              emit(DevEvent.REQUEST_ABORTED, elapsed)
            }
            append(DevMsg.intersect(message, error = true, peerUid = peerUid))
          }
        }
      } catch (e: CancellationException) {
        val elapsed = System.currentTimeMillis() - startedAt
        elapsedMs = elapsed
        // 结果回调先落账、协程随后才被取消:界面照账本说同一件事,别再报一次「已取消」
        requestState = recordedState ?: DevRequestState.CANCELLED
        httpStatus = recordedCode
        if (recordedState == null) emit(DevEvent.REQUEST_CANCELLED, elapsed)
        throw e
      } finally {
        sending = false
        activeJob = null
      }
    }
    // 先挂上 job 再启动:否则请求要是不挂起就返回,这里会把已完成的 Job 写回状态里
    activeJob = job
    job.start()
  }

  /** 把当前输出区整段复制到剪贴板(内容是脱敏后的事件行)。 */
  fun copyLogs() {
    val text = logs.joinToString("\n") { it.render(t(it.event.label)) }
    clipboard.setText(AnnotatedString(text))
    logNotice = "已复制 ${logs.size} 行到剪贴板"
  }

  /** 把当前输出区存成文件:IO 线程写,临时文件 + 改名(不覆盖、不半截)。 */
  fun saveLogs() {
    // 附录 B / 统一导出授权门:默认保存位置导出前先拿到「所有文件访问权限」
    if (!ExportAccess.requireAllFiles(context)) {
      logNotice = ExportAccess.DENY_BODY
      return
    }
    val snapshot = logs.map { it.render(t(it.event.label)) }
    scope.launch {
      logNotice = withContext(Dispatchers.IO) {
        runCatching { DevLogFiles.save(context, snapshot) }.fold(
          onSuccess = { "已保存:${it.absolutePath}" },
          onFailure = { "保存失败:${it.message ?: "无法写入外部存储"}" },
        )
      }
    }
  }

  fun clearLogs() {
    logs.clear()
    logNotice = null
    emit(DevEvent.CLEARED)
  }

  /** 本应用命令;返回是否认出了这条命令。 */
  fun runCommand(raw: String): Boolean {
    when (raw.trim().substringBefore(' ')) {
      "/help" -> emit(DevEvent.HELP)
      "/clear" -> clearLogs()
      "/copy" -> copyLogs()
      "/save" -> saveLogs()
      "/pause" -> following = false
      "/follow" -> following = true
      "/history" -> showHistory = true
      "/raw" -> showExchanges = true
      "/cancel" -> {
        if (sending) activeJob?.cancel()
      }
      else -> return false
    }
    return true
  }

  /** 输入区回车的总入口:命令 / 消息 / 记历史。 */
  fun submitInput(raw: String) {
    val text = raw.trim()
    if (text.isEmpty()) return
    if (text.startsWith("/") && !text.startsWith("//") && sending) {
      // 发送中只放行命令(比如 /cancel),不发起第二笔
      if (runCommand(text)) draftText = ""
      return
    }
    if (sending) return
    history.add(raw)
    while (history.size > MAX_HISTORY) history.removeAt(0)
    draftText = ""
    if (text.startsWith("/") && !text.startsWith("//")) {
      if (!runCommand(text)) emit(DevEvent.UNKNOWN_COMMAND)
      return
    }
    // `//` 开头表示「正文本身以 / 开头」,把第一个 / 去掉再发
    val body = if (text.startsWith("//")) text.substring(1) else text
    if (!stage(body)) draftText = raw
  }

  Box(modifier.fillMaxSize()) {
    Column(
      Modifier
        .fillMaxSize()
        .background(TerminalBackground)
    ) {
      if (selectionMode) {
        // 多选顶栏:全选 / 复制 / 删除,返回键退出多选
        DevSelectionTopBar(
          count = selected.size,
          total = messages.size,
          onClose = { selected.clear() },
          onSelectAll = { selectAll() },
          onCopy = {
            // 按聊天顺序复制,而不是按点选顺序:复制出去要能直接读
            val picked = messages.filter { msg -> selected.any { it === msg } }
            clipboard.setText(AnnotatedString(picked.joinToString("\n") { it.text }))
            emit(DevEvent.COPIED, picked.size.toLong())
            selected.clear()
          },
          onDelete = {
            pendingDelete = selected.toList()
          }
        )
      } else {
        DevConsoleTopBar(
          title = "${config.provider} · ${ModelNames.display(config.model())}",
          chat = showChat,
          onBack = onBack,
          onToggleChat = { showChat = !showChat },
          onExchanges = { showExchanges = true },
        )
        // 模型 / 深度思考 / 联网搜索三个按钮:点一下就改请求配置,不用进「请求体」页手写 JSON
        DevRequestBar(
          config = config,
          onPickModel = { showModelPicker = true },
          onToggleThinking = {
            applyConfig(config.withThinking(!config.thinkingEnabled()), "深度思考")
          },
          onToggleSearch = {
            applyConfig(config.withSearch(!config.searchEnabled()), "联网搜索")
          },
        )
      }
      // 对话视图与多选视图共用同一块列表;多选时顶栏换成了操作条,终端区让位
      if (showChat || selectionMode) {
        MessageList(
          Modifier.weight(1f),
          messages = messages,
          sending = sending,
          showCodes = showCodes,
          selected = selected,
          selectionMode = selectionMode,
          menuMsg = menuMsg,
          onLongPress = { msg ->
            if (selectionMode) toggleSelect(selected, msg) else menuMsg = msg
          },
          onTap = { msg -> if (selectionMode) toggleSelect(selected, msg) },
          onDismissMenu = { menuMsg = null },
          onCopyOne = { msg ->
            clipboard.setText(AnnotatedString(msg.text))
            emit(DevEvent.COPIED, 1)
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
            selected.clear()
            selected.add(msg)
          },
        )
      } else {
        // 状态行:执行状态 · 耗时 · HTTP 状态码
        DevStatusStrip(
          state = requestState,
          elapsedMs = elapsedMs,
          statusCode = httpStatus,
        )
        DevConsoleTerminal(
          modifier = Modifier.weight(1f),
          logs = logs,
          following = following,
          onFollowChange = { following = it },
          notice = logNotice,
          onCopy = { copyLogs() },
          onSave = { saveLogs() },
          onClear = { clearLogs() },
        )
      }
      DevTerminalInput(
        draft = draftText,
        onDraftChange = { draftText = it },
        mask = secretMask,
        enabled = true,
        sending = sending,
        historyCount = history.size,
        onCancel = { activeJob?.cancel() },
        onHistory = { showHistory = true },
        sheetOpen = attachOpen,
        onSheetOpenChange = { attachOpen = it },
        onSubmit = { submitInput(it) },
        sheet = {
          AttachSheet(
            listOf(
              // 「全部显示」:和主聊天附件面板里那一项同一套开关,打开后每条气泡下面带上它自己的编码
              AttachEntry(
                label = if (showCodes) "收起全部" else "全部显示",
                iconRes = R.drawable.ui_menu_bars,
              ) {
                showCodes = !showCodes
                attachOpen = false
              },
              AttachEntry(if (showChat) "终端视图" else "对话视图", R.drawable.ui_menu_bars) {
                attachOpen = false
                showChat = !showChat
              },
              AttachEntry("请求体", R.drawable.ui_dev_request) {
                attachOpen = false
                showEditor = true
              },
              // 和主聊天一致:角色信息是一层入口,角色身份 / 物品管理器都在它下面
              AttachEntry("角色信息", R.drawable.ui_dev_character) {
                attachOpen = false
                showCharacterInfo = true
              },
              // 压测面板:注入假数据 / 强制触发总结 / 看当前记忆库状态(动的是主聊天的真实数据)
              AttachEntry("压测面板", R.drawable.ui_dev_stress) {
                attachOpen = false
                showStress = true
              },
              // Inspector 轻量工具(F2):批量导出 / 注入假轮次,动的是主聊天当前角色
              AttachEntry("Inspector", R.drawable.ui_dev_request) {
                attachOpen = false
                showInspectorTools = true
              },
              AttachEntry("模式", R.drawable.ui_dev_mode) {
                attachOpen = false
                showMode = true
              },
              AttachEntry("历史记录", R.drawable.ui_menu_bars) {
                attachOpen = false
                showHistory = true
              },
            )
          )
        },
      )
    }

    // 返回键:先收菜单,再退多选,最后才是离开控制台
    BackHandler(enabled = menuMsg != null) { menuMsg = null }
    BackHandler(enabled = menuMsg == null && selectionMode) { selected.clear() }
    // 工具面板展开时,返回先收面板(和主聊天一致)
    BackHandler(enabled = attachOpen) { attachOpen = false }

    val confirmDelete = pendingDelete
    if (confirmDelete != null) {
      AlertDialog(
        onDismissRequest = { pendingDelete = null },
        title = { Text("删除聊天记录") },
        text = {
          Text(
            if (confirmDelete.size == 1) "这条消息将被删除,且无法恢复。"
            else "选中的 ${confirmDelete.size} 条消息将被删除,且无法恢复。"
          )
        },
        confirmButton = {
          TextButton(onClick = {
            deleteMsgs(confirmDelete)
            selected.clear()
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
      val index = messages.indexOfFirst { it === confirmRollback }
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
          if (index >= 0) {
            TextButton(onClick = {
              rollbackTo(confirmRollback)
              selected.clear()
              pendingRollback = null
            }) { Text("确认回滚", color = AppTheme.colors.badge) }
          }
        },
        dismissButton = {
          TextButton(onClick = { pendingRollback = null }) { Text("取消") }
        }
      )
    }

    val historyOffset by animateFloatAsState(
      targetValue = if (showHistory) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showHistory) {
      DevHistoryPage(
        Modifier.percentOffsetX(historyOffset),
        history = history.toList(),
        redact = { redact(it) },
        onPick = { draftText = it; showHistory = false },
        onClear = { history.clear() },
        onBack = { showHistory = false },
      )
    }

    val draftOffset by animateFloatAsState(
      targetValue = if (pending != null) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    val staged = pending
    if (staged != null) {
      StagedRequestEditor(
        Modifier.percentOffsetX(draftOffset),
        payload = staged.payload,
        endpoint = staged.credential.endpoint,
        onCancel = {
          emit(DevEvent.DRAFT_DISCARDED, staged.payload.length.toLong())
          // 本轮作废,原文放回输入框,用户接着改就是了
          draftText = staged.text
          pending = null
        },
        onSend = { edited ->
          pending = null
          dispatch(staged, edited)
        }
      )
    }

    val exchangesOffset by animateFloatAsState(
      targetValue = if (showExchanges) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showExchanges) {
      ExchangePage(
        Modifier.percentOffsetX(exchangesOffset),
        exchanges = exchanges,
        onBack = { showExchanges = false }
      )
    }

    val editorOffset by animateFloatAsState(
      targetValue = if (showEditor) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showEditor) {
      RequestEditor(
        Modifier.percentOffsetX(editorOffset),
        config = config,
        onBack = { showEditor = false },
        onSave = { saved ->
          config = saved
          DevConsoleStore.save(context, saved)
          emit(DevEvent.CONFIG_SAVED)
          showEditor = false
        }
      )
    }

    val characterInfoOffset by animateFloatAsState(
      targetValue = if (showCharacterInfo) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showCharacterInfo) {
      DevCharacterInfoPage(
        Modifier.percentOffsetX(characterInfoOffset),
        character = character,
        itemCount = items.size,
        selfInsert = mode == RoleplayMode.SELF_INSERT,
        onOpenIdentity = { showCharacter = true },
        onOpenMemory = { showMemory = true },
        onOpenSpaceManager = { showSpaces = true },
        onOpenItems = { showItems = true },
        onBack = { showCharacterInfo = false }
      )
    }

    val characterOffset by animateFloatAsState(
      targetValue = if (showCharacter) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showCharacter) {
      CharacterIdentityEditor(
        Modifier.percentOffsetX(characterOffset),
        stateKey = DEV_CONSOLE_ID,
        title = "角色身份",
        initialName = character.name,
        initialPersonality = character.personality,
        initialRole = character.role,
        onBack = { showCharacter = false },
        onSave = { name, personality, role ->
          val saved = DevCharacter(name = name, role = role, personality = personality)
          character = saved
          DevConsoleStore.saveCharacter(context, saved)
          emit(DevEvent.CHARACTER_SET)
          showCharacter = false
        }
      )
    }

    val itemsOffset by animateFloatAsState(
      targetValue = if (showItems) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showItems) {
      ItemManagerPage(
        Modifier.percentOffsetX(itemsOffset),
        items = items,
        onBack = { showItems = false },
        onAdd = { showAddItem = true },
        onDelete = { deleteItem(it) }
      )
    }

    val addItemOffset by animateFloatAsState(
      targetValue = if (showAddItem) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showAddItem) {
      AddItemPage(
        Modifier.percentOffsetX(addItemOffset),
        onBack = { showAddItem = false },
        onSave = { name, description ->
          addItem(name, description)
          showAddItem = false
        }
      )
    }

    val spacesOffset by animateFloatAsState(
      targetValue = if (showSpaces) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showSpaces) {
      SpaceManagerPage(
        Modifier.percentOffsetX(spacesOffset),
        spaces = spaces,
        currentName = currentSpace,
        onBack = { showSpaces = false },
        onAdd = { showAddSpace = true },
        onSelect = { space -> setCurrentSpace(space) },
        onFollowers = { space, delta -> changeFollowers(space, delta) },
        onDelete = { space -> deleteSpace(space) }
      )
    }

    val addSpaceOffset by animateFloatAsState(
      targetValue = if (showAddSpace) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showAddSpace) {
      AddSpacePage(
        Modifier.percentOffsetX(addSpaceOffset),
        onBack = { showAddSpace = false },
        onSave = { name, description ->
          addSpace(name, description).also { if (it) showAddSpace = false }
        }
      )
    }

    // 记忆压测面板:三个上帝按钮。这里动的是**主聊天**的真实会话与 memory.db
    // (而不是控制台自己的 DEV_CONSOLE_ID)—— 压测要测的就是用户真正跑的那条链路。
    val stressOffset by animateFloatAsState(
      targetValue = if (showStress) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showStress) {
      DevStressPanel(
        Modifier.percentOffsetX(stressOffset),
        viewModel = viewModel,
        onBack = { showStress = false }
      )
    }

    // Inspector 轻量工具(F2):只做两个按钮 —— 批量导出当前角色 / 注入一条假轮次。
    // 操作对象是主聊天当前这个角色(压测面板同一套取法),不是控制台自己的保留 id:
    // 控制台不发主聊天请求,Inspector 里也就没有它的记录可导。
    val inspectorOffset by animateFloatAsState(
      targetValue = if (showInspectorTools) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showInspectorTools) {
      DevInspectorToolsPage(
        Modifier.percentOffsetX(inspectorOffset),
        target = viewModel.currentChat?.friend ?: viewModel.chats.lastOrNull()?.friend,
        onResult = { event -> emit(event) },
        onBack = { showInspectorTools = false },
      )
    }

    // 记忆库:与主聊天同一页(即时记忆层 / 引导线索层 / 长期记忆层)。
    // 控制台没有通讯录里的角色,记忆挂在 DEV_CONSOLE_ID 上,和任何好友互不相干;
    // 总结用的轮次从控制台自己的聊天记录里按「用户一句 + 模型一句」分组。
    val memoryOffset by animateFloatAsState(
      targetValue = if (showMemory) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showMemory) {
      MemoryLibraryPage(
        Modifier.percentOffsetX(memoryOffset),
        friendId = DEV_CONSOLE_ID,
        // 控制台的总结仍走旧链路(MemoryJobs → SharedPreferences),这两个页签只读 memory.db
        note = "控制台的总结写的是旧版记忆库,这里只读 memory.db,所以通常是空的;" +
          "要测真实数据请用「压测面板」选一个主聊天的角色。",
        onBack = { showMemory = false }
      )
    }

    // 控制台角色的扮演模式切换:手动在两种模式间切,选完即生效并写盘
    val modeOffset by animateFloatAsState(
      targetValue = if (showMode) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showMode) {
      ChoicePage(
        title = "控制台角色模式",
        options = listOf(
          ChoiceOption(
            title = "角色代入",
            selected = mode == RoleplayMode.AVATAR_BASED,
            onClick = {
              mode = RoleplayMode.AVATAR_BASED
              DevConsoleStore.saveMode(context, mode)
              showMode = false
            }
          ),
          ChoiceOption(
            title = "本体代入",
            selected = mode == RoleplayMode.SELF_INSERT,
            onClick = {
              mode = RoleplayMode.SELF_INSERT
              DevConsoleStore.saveMode(context, mode)
              showMode = false
            }
          ),
        ),
        modifier = Modifier.percentOffsetX(modeOffset),
        onBack = { showMode = false }
      )
    }

    // 模型选择:只列当前这家接口自己的模型 —— 同一个 API 的不同模型,换模型不用重填 URL 与 KEY
    val modelPickerOffset by animateFloatAsState(
      targetValue = if (showModelPicker) 0f else 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
      )
    )
    if (showModelPicker) {
      val models = config.providerSpec().models
      val current = config.rawModel()
      ChoicePage(
        title = "选择模型",
        options = models.map { name ->
          ChoiceOption(
            title = ModelNames.display(name),
            selected = name.equals(current, ignoreCase = true),
            onClick = {
              if (applyConfig(config.withModel(name), "模型")) showModelPicker = false
            }
          )
        },
        modifier = Modifier.percentOffsetX(modelPickerOffset),
        onBack = { showModelPicker = false }
      )
    }
  }
}

/**
 * 第一次点发送时拼好的这一轮请求:还没发出去,等用户在「本次请求体」页细改确认。
 *
 * [payload] 是拼好的完整报文(用户可逐字改);[text] 是用户这一轮输入的原话,
 * 确认发送时才作为一条 user 消息进会话——取消则整轮作废,原文回填输入框。
 */
private data class PendingRequest(
  val payload: String,
  val text: String,
  val injectTime: Boolean,
  /** 这一轮用的凭据(端点与 KEY 是绑定的那一条):发送与用量归属都用它。 */
  val credential: DevCredential.Bound,
)

/**
 * 可编辑的请求体代码框:深色底 + 等宽字体,顶上小字写明这份报文发往哪。
 *
 * 「请求体」配置页与「本次请求体」页共用——两边改的都是同一段 JSON 文本,
 * 只是一个写盘、一个只用于这一轮。
 */
@Composable
private fun RequestBodyBox(
  text: String,
  subtitle: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(TerminalBackground)
      .padding(10.dp)
  ) {
    Text(
      subtitle,
      fontFamily = FontFamily.Monospace,
      fontSize = 10.sp,
      color = TerminalDim,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Spacer(Modifier.height(6.dp))
    BasicTextField(
      value = text,
      onValueChange = onValueChange,
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
      textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = TerminalText
      ),
      cursorBrush = SolidColor(TerminalGreen),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default)
    )
  }
}

/**
 * 第一下发送之后的「本次请求体」页:这一轮真正要发出去的报文全文,可以先改再发。
 *
 * 与「请求体」配置页的区别:这里改的只影响这一轮,不写回配置(配置是后续每一轮的底子)。
 * 「取消」= 本轮作废,原文回填输入框;「发送」= 把框里这份报文逐字 POST 出去。
 */
@Composable
private fun StagedRequestEditor(
  modifier: Modifier = Modifier,
  payload: String,
  endpoint: String,
  onCancel: () -> Unit,
  onSend: (String) -> Unit,
) {
  BackHandler { onCancel() }
  // 按 payload 记住草稿:换了一轮请求体就重新从这里开始改
  var text by remember(payload) { mutableStateOf(payload) }
  var error by remember { mutableStateOf<String?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "本次请求体", onBack = onCancel)
    Text(
      "这就是这一轮真正要发出去的报文,可以逐字改:再点「发送」才发出,点「取消」则整轮作废(原文回填输入框)。改动不写回「请求体」配置。",
      Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
      fontSize = 11.sp,
      color = AppTheme.colors.textSecondary
    )
    Spacer(Modifier.height(8.dp))
    RequestBodyBox(
      text = text,
      subtitle = "POST $endpoint",
      onValueChange = {
        text = it
        error = null
      },
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 12.dp)
    )
    if (error != null) {
      Text(
        error!!,
        Modifier.padding(horizontal = 16.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.badge
      )
    }
    DialogActions(
      cancelText = "取消",
      confirmText = "发送",
      onCancel = onCancel,
      onConfirm = {
        // 报文是要发给服务商的,发之前至少要是个 JSON 对象,否则只会拿回一个 400
        if (runCatching { JSONObject(text) }.getOrNull() == null) {
          error = "报文不是合法的 JSON 对象"
        } else {
          error = null
          onSend(text)
        }
      }
    )
  }
}

/**
 * 开发者控制台的「角色信息」页:与控制台自己那份角色设定对应的入口。
 *
 * 排版与条目组件和主聊天的 [CharacterInfoPage] 是同一套,但**入口清单随扮演模式走**:
 * 控制台的 [DevCharacter] 没有世界观 / 背景,所以这两项在这里不出现;
 * 空间管理器与物品管理器都是真的(存的是控制台自己那份,挂在 [DEV_CONSOLE_ID] 上),但它们是
 * **世界侧**入口 —— 控制台角色切到本体代入时这两行不出现,与主聊天那边一致;记忆库也是真的:
 * 它打开的是同一页 [MemoryLibraryPage],只是记忆挂在控制台自己的保留 id 上。
 *
 * [selfInsert] 为 true 时(控制台角色是 Self-insert 模式)时间管理器显示实时时间,
 * 和主聊天里 Self-insert 角色的那一行一致。
 */
@Composable
private fun DevCharacterInfoPage(
  modifier: Modifier = Modifier,
  character: DevCharacter,
  itemCount: Int,
  selfInsert: Boolean,
  onOpenIdentity: () -> Unit,
  onOpenMemory: () -> Unit,
  onOpenSpaceManager: () -> Unit,
  onOpenItems: () -> Unit,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }

  // 时间管理器每 30 秒重取一次,与主聊天同一节奏
  var now by remember { mutableStateOf(TimeManager.nowDateTime()) }
  if (selfInsert) {
    LaunchedEffect(Unit) {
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
      title = "角色信息",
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
      // 名片:头像用内置的助手图(控制台没有真实角色),副标题直接显示这份设定拼出来的 system 内容
      CharacterProfileCard(
        avatar = User(DEV_CONSOLE_ID, character.name, R.drawable.ui_avatar_helper),
        name = character.name.ifBlank { "未命名角色" },
        detail = if (character.isBlank) "还没有填写角色设定" else character.systemPrompt(),
      )

      Spacer(Modifier.height(12.dp))

      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
      ) {
        CharacterEntryRow(
          title = "角色身份",
          detail = identitySummary(character.name, character.personality, character.role),
          onClick = onOpenIdentity
        )
        CharacterDivider()
        CharacterEntryRow(
          title = "记忆库",
          detail = "即时记忆 / 引导线索 / 长期记忆",
          onClick = onOpenMemory
        )
        // 空间管理器 / 物品管理器是**世界侧**的入口:本体代入没有可管理的世界
        // (时间就是系统时间,没有物品与空间),所以这两行在那一刻不出现 ——
        // 与主聊天角色信息页的入口清单保持同一个口径(见 RoleplayMode.SELF_INSERT.modules)。
        if (!selfInsert) {
          CharacterDivider()
          CharacterEntryRow(
            title = "空间管理器",
            detail = "地点清单 · 设为当前地点 · 随行人数",
            onClick = onOpenSpaceManager
          )
          CharacterDivider()
          CharacterEntryRow(
            title = "物品管理器",
            detail = if (itemCount == 0) "登记物品,对话提到名称时自动补充简介"
            else "已登记 $itemCount 件 · 对话提到名称时自动补充简介",
            onClick = onOpenItems
          )
        }
        CharacterDivider()
        if (selfInsert) {
          TimeManagerRow(now)
        } else {
          ComingSoonRow("时间管理器", BASE_TIME_NOTE)
        }
      }
    }
  }
}

/**
 * 顶栏(终端风格):返回 + 标题 + 右上两个入口(对话↔终端 / 报文)。
 * 其余入口挪到输入区的工具面板里。
 */
@Composable
private fun DevConsoleTopBar(
  title: String,
  chat: Boolean,
  onBack: () -> Unit,
  onToggleChat: () -> Unit,
  onExchanges: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .background(TerminalBackground)
      .statusBarsPadding(),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      painterResource(R.drawable.ui_chevron_left),
      contentDescription = "返回",
      Modifier
        .clickable(onClick = onBack)
        .size(48.dp)
        .padding(14.dp),
      tint = TerminalGreen
    )
    // 标题占中间的剩余空间(两个入口是固定宽度),放不下就省略
    Text(
      "$ $title",
      Modifier
        .weight(1f)
        .padding(horizontal = 2.dp, vertical = 14.dp),
      fontFamily = FontFamily.Monospace,
      fontSize = 13.sp,
      color = TerminalText,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Row {
      DevTerminalAction(if (chat) "终端" else "对话", onClick = onToggleChat)
      DevTerminalAction("报文", onClick = onExchanges)
    }
  }
}

@Composable
private fun TopAction(text: String, onClick: () -> Unit) {
  Text(
    text,
    Modifier
      .clickable(onClick = onClick)
      .padding(horizontal = 6.dp, vertical = 14.dp),
    fontSize = 13.sp,
    color = AppTheme.colors.iconCurrent
  )
}

/**
 * 顶栏下面那条请求配置条:模型 / 深度思考 / 联网搜索。
 *
 * 三个都是「点一下就换状态」的按钮,改完立刻写进请求体并落盘:
 * - **模型**:打开几选一页,列出当前这家接口自己的模型(同一个 API 的不同模型,不用重填 URL 与 KEY);
 * - **深度思考 / 联网搜索**:直接开 / 关。写法按服务商走(见 [DevParamSpec]):千问是请求体里的
 *   `enable_thinking` / `enable_search`,DeepSeek / MiMo 的 `thinking.type`,
 *   没内置参数的那家按钮置灰(靠换模型的旧写法 [DevParamSpec.onModel] 还留着,但三家都不用了)。
 *
 * 放在顶栏下而不是塞进附件菜单,是因为这两项要能一眼看出「现在开着还是关着」;
 * 三个按钮排在一行,窄屏放不下时整条可以横向滑。
 */
@Composable
private fun DevRequestBar(
  config: DevRequestConfig,
  onPickModel: () -> Unit,
  onToggleThinking: () -> Unit,
  onToggleSearch: () -> Unit,
) {
  val provider = config.providerSpec()
  val thinkingOn = config.thinkingEnabled()
  val searchOn = config.searchEnabled()
  Row(
    Modifier
      .fillMaxWidth()
      .background(TerminalBackground)
      .horizontalScroll(rememberScrollState())
      .padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    DevBarChip(
      text = config.rawModel().ifEmpty { "未设置模型" },
      active = false,
      onClick = onPickModel
    )
    DevBarChip(
      text = toggleLabel("深度思考", thinkingOn, provider.thinking.supported),
      active = thinkingOn,
      enabled = provider.thinking.supported,
      onClick = onToggleThinking
    )
    DevBarChip(
      text = toggleLabel("联网搜索", searchOn, provider.search.supported),
      active = searchOn,
      enabled = provider.search.supported,
      onClick = onToggleSearch
    )
  }
}

/** 开关按钮上的文案:支持就写当前状态,不支持就直说 —— 免得点了没反应还一头雾水。 */
@Composable
private fun toggleLabel(title: String, on: Boolean, supported: Boolean): String = when {
  !supported -> t("{0}:不支持", t(title))
  on -> t("{0}:开", t(title))
  else -> t("{0}:关", t(title))
}

/** 配置条上的一个小按钮:选中态用主题色实心,置灰的表示这家没有这个开关。 */
@Composable
private fun DevBarChip(
  text: String,
  active: Boolean,
  enabled: Boolean = true,
  onClick: () -> Unit
) {
  Box(
    Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(
        when {
          !enabled -> TerminalPanel
          active -> TerminalGreen.copy(alpha = 0.18f)
          else -> TerminalPanel
        }
      )
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 6.dp)
  ) {
    Text(
      text,
      fontFamily = FontFamily.Monospace,
      fontSize = 11.sp,
      maxLines = 1,
      color = when {
        !enabled -> TerminalDim.copy(alpha = 0.55f)
        active -> TerminalGreen
        else -> TerminalText
      }
    )
  }
}

/**
 * 多选时替换顶栏的操作条:全选 / 复制 / 删除。
 *
 * 和主聊天([ConversationPage])的顶栏一致:左边的返回键 = 退出多选,不离开控制台。
 */
@Composable
private fun DevSelectionTopBar(
  count: Int,
  total: Int,
  onClose: () -> Unit,
  onSelectAll: () -> Unit,
  onCopy: () -> Unit,
  onDelete: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .background(AppTheme.colors.background)
      .statusBarsPadding(),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      painterResource(R.drawable.ui_chevron_left),
      contentDescription = "退出多选",
      Modifier
        .clickable(onClick = onClose)
        .size(48.dp)
        .padding(14.dp),
      tint = AppTheme.colors.icon
    )
    Text(
      "已选择 $count 条",
      Modifier
        .weight(1f)
        .padding(horizontal = 4.dp, vertical = 14.dp),
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Row {
      // 全选 / 取消全选:消息一条都没有时没什么可选的,但按钮留着不碍事
      TopAction(if (count == total && total > 0) "取消全选" else "全选", onSelectAll)
      TopAction("复制", onCopy)
      Text(
        "删除",
        Modifier
          .clickable(enabled = count > 0, onClick = onDelete)
          .padding(horizontal = 6.dp, vertical = 14.dp),
        fontSize = 13.sp,
        color = if (count > 0) AppTheme.colors.badge else AppTheme.colors.more
      )
    }
  }
}

/** 气泡列表:自己的消息靠右(绿),模型回复靠左(白),错误用红色淡底。 */
@Composable
private fun MessageList(
  modifier: Modifier = Modifier,
  messages: List<DevMsg>,
  sending: Boolean,
  showCodes: Boolean,
  selected: List<DevMsg> = emptyList(),
  selectionMode: Boolean = false,
  menuMsg: DevMsg? = null,
  onLongPress: (DevMsg) -> Unit = {},
  onTap: (DevMsg) -> Unit = {},
  onDismissMenu: () -> Unit = {},
  onCopyOne: (DevMsg) -> Unit = {},
  onDeleteOne: (DevMsg) -> Unit = {},
  onRollbackOne: (DevMsg) -> Unit = {},
  onMultiSelect: (DevMsg) -> Unit = {},
) {
  val listState = rememberLazyListState()
  val maxBubble = (LocalConfiguration.current.screenWidthDp * 0.78f).dp
  LaunchedEffect(messages.size, sending) {
    val last = messages.lastIndex + if (sending) 1 else 0
    if (last >= 0) listState.animateScrollToItem(last)
  }
  LazyColumn(modifier.fillMaxSize(), state = listState) {
    itemsIndexed(messages) { _, msg ->
      DevBubble(
        msg = msg,
        maxWidth = maxBubble,
        showCode = showCodes,
        selected = selected.any { it === msg },
        selectionMode = selectionMode,
        showMenu = menuMsg === msg,
        onLongPress = { onLongPress(msg) },
        onTap = { onTap(msg) },
        onDismissMenu = onDismissMenu,
        onCopy = { onCopyOne(msg) },
        onDelete = { onDeleteOne(msg) },
        onRollback = { onRollbackOne(msg) },
        onMultiSelect = { onMultiSelect(msg) },
      )
    }
    if (sending) {
      item {
        Row(
          Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
          horizontalArrangement = Arrangement.Start
        ) {
          Text(
            "正在请求...",
            Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(AppTheme.colors.bubbleOthers)
              .padding(horizontal = 12.dp, vertical = 8.dp),
            fontSize = 14.sp,
            color = AppTheme.colors.textSecondary
          )
        }
      }
    }
    if (messages.isEmpty() && !sending) {
      item {
        Spacer(Modifier.height(48.dp))
      }
    }
  }
}

/**
 * 一条控制台消息气泡。
 *
 * 长按出菜单:复制 / 删除 / 回滚 / 多选 —— 回滚 = 删掉这条与它之后的所有消息,
 * 调试报文发歪了可以直接退回到出问题之前重来。多选模式下点一下即勾选。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DevBubble(
  msg: DevMsg,
  maxWidth: androidx.compose.ui.unit.Dp,
  showCode: Boolean,
  selected: Boolean = false,
  selectionMode: Boolean = false,
  showMenu: Boolean = false,
  onLongPress: () -> Unit = {},
  onTap: () -> Unit = {},
  onDismissMenu: () -> Unit = {},
  onCopy: () -> Unit = {},
  onDelete: () -> Unit = {},
  onRollback: () -> Unit = {},
  onMultiSelect: () -> Unit = {},
) {
  val mine = msg.role == "user"
  val background = when {
    msg.error -> AppTheme.colors.badge.copy(alpha = 0.12f)
    mine -> AppTheme.colors.bubbleMe
    else -> AppTheme.colors.bubbleOthers
  }
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp),
    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (selectionMode && !mine) SelectDot(selected)
    Box {
      Column(
        Modifier
          .widthIn(max = maxWidth)
          .clip(RoundedCornerShape(10.dp))
          .background(background)
          .combinedClickable(onClick = onTap, onLongClick = onLongPress)
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
      ) {
        // 思考链:控制台是调试窗口,不看设置里那个开关 —— 收到的思考过程一律放在正文上方,
        // 默认收起、点标题展开(与主聊天同一块 [ThinkingBlock])。
        val thinking = msg.thinking?.takeIf { it.isNotBlank() }
        if (!mine && thinking != null) {
          ThinkingBlock(thinking)
        }
        Text(
          msg.text,
          fontSize = 15.sp,
          color = if (msg.error) AppTheme.colors.badge else AppTheme.colors.textPrimary
        )
        // 这条消息自己的编码:发送方 UID v 接收方 UID + 秒级时间,例 (1v0:2026-11-07 20:42:31)
        val code = msg.code()
        if (showCode && code != null) {
          Text(
            code,
            Modifier.padding(top = 4.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = AppTheme.colors.textSecondary
          )
        }
      }
      // 菜单锚在气泡上:自己的消息在右边,往左挪一点免得出屏
      DropdownMenu(
        expanded = showMenu,
        onDismissRequest = onDismissMenu,
        offset = if (mine) DpOffset((-112).dp, 0.dp) else DpOffset(0.dp, 0.dp),
      ) {
        DevMenuRow("复制") { onCopy() }
        DevMenuRow("删除") { onDelete() }
        DevMenuRow("回滚") { onRollback() }
        DevMenuRow("多选") { onMultiSelect() }
      }
    }
    if (selectionMode && mine) SelectDot(selected)
  }
}

@Composable
private fun DevMenuRow(text: String, onClick: () -> Unit) {
  DropdownMenuItem(onClick = onClick) {
    Text(text, fontSize = 15.sp, color = AppTheme.colors.textPrimary)
  }
}

/** 多选模式下气泡旁的小圆勾。 */
@Composable
private fun SelectDot(selected: Boolean) {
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

/** 多选时按身份切换勾选状态:内容相同的两条消息各自独立。 */
private fun toggleSelect(selected: MutableList<DevMsg>, msg: DevMsg) {
  val index = selected.indexOfFirst { it === msg }
  if (index >= 0) selected.removeAt(index) else selected.add(msg)
}


/** 耗时显示:1 秒以内按毫秒,否则按秒(两位小数)。 */
internal fun formatElapsed(ms: Long): String =
  if (ms < 1000L) "$ms ms" else String.format(Locale.US, "%.2f s", ms / 1000.0)

/**
 * 状态行:执行状态(就绪 / 发送中 / 成功 / 失败 / 已取消)· 耗时 · HTTP 状态码。
 *
 * 放在输出区与顶栏之间,输入区在上面输入、状态行在中间、连续输出在下面 ——
 * 「现在在干什么、上一次花了多久」一眼能看到,不用翻日志去找。
 */
@Composable
private fun DevStatusStrip(
  state: DevRequestState,
  elapsedMs: Long?,
  statusCode: Int?,
) {
  val color = when (state) {
    DevRequestState.IDLE -> TerminalDim
    DevRequestState.SENDING -> TerminalAmber
    DevRequestState.OK -> TerminalGreen
    DevRequestState.FAILED -> TerminalError
    DevRequestState.CANCELLED -> TerminalAmber
  }
  Row(
    Modifier
      .fillMaxWidth()
      .background(TerminalPanel)
      .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Box(
      Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(color)
    )
    Spacer(Modifier.width(6.dp))
    Text(
      state.label,
      fontFamily = FontFamily.Monospace,
      fontSize = 11.sp,
      color = color,
      maxLines = 1
    )
    if (elapsedMs != null) {
      Spacer(Modifier.width(10.dp))
      Text(
        formatElapsed(elapsedMs),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        color = TerminalDim,
        maxLines = 1
      )
    }
    Spacer(Modifier.weight(1f))
    if (statusCode != null) {
      Text(
        "HTTP $statusCode",
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        color = if (statusCode in 200..299) TerminalGreen else TerminalError,
        maxLines = 1
      )
    }
  }
}

/**
 * 历史记录页:最近执行过的输入(命令与消息),最新的在最上面。
 *
 * 点一条把它回填到输入框(原文,不是脱敏后的显示文本);也可以整段清空。
 * 显示走 [redact],所以历史里万一粘过 KEY 也不会原样摆在屏幕上。
 */
@Composable
private fun DevHistoryPage(
  modifier: Modifier = Modifier,
  history: List<String>,
  redact: (String) -> String,
  onPick: (String) -> Unit,
  onClear: () -> Unit,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }
  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(TerminalBackground)
      .statusBarsPadding()
  ) {
    Row(
      Modifier
        .fillMaxWidth()
        .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Icon(
        painterResource(R.drawable.ui_chevron_left),
        contentDescription = "返回",
        Modifier
          .clickable(onClick = onBack)
          .size(36.dp)
          .padding(8.dp),
        tint = TerminalGreen
      )
      Text(
        "dev@intersect:~/history",
        Modifier.weight(1f),
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        color = TerminalGreen,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      DevTerminalAction("清空", enabled = history.isNotEmpty(), onClick = onClear)
      DevTerminalAction("返回", onClick = onBack)
    }
    if (history.isEmpty()) {
      Text(
        "还没有输入过任何内容。",
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = TerminalDim
      )
      return@Column
    }
    LazyColumn(
      Modifier
        .fillMaxSize()
        .padding(horizontal = 12.dp)
    ) {
      itemsIndexed(history) { index, line ->
        val number = history.size - index
        Text(
          "$number  ${redact(line)}",
          Modifier
            .fillMaxWidth()
            .clickable { onPick(line) }
            .padding(vertical = 8.dp),
          fontFamily = FontFamily.Monospace,
          fontSize = 12.sp,
          color = TerminalText,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
  }
}

/**
 * 「报文」页:每一轮一行抬头 + 请求体代码框 + 响应代码框(有思考链时多一个思考链框)。
 *
 * 全是只读的完整原文(能解析成 JSON 的就按 2 空格缩进展开),没有可以逐项编辑的地方;
 * 每个框右上一个复制按钮只复制那一块(输入 / 输出分开拷),右上角那个复制拷整轮。
 */
@Composable
private fun ExchangePage(
  modifier: Modifier = Modifier,
  exchanges: List<DevExchange>,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val clipboard = LocalClipboardManager.current
  val listState = rememberLazyListState()
  LaunchedEffect(exchanges.size) {
    if (exchanges.isNotEmpty()) listState.animateScrollToItem(exchanges.lastIndex)
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "报文", onBack = onBack)
    if (exchanges.isEmpty()) {
      Column(
        Modifier
          .fillMaxSize()
          .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
      ) {
        Text("还没有请求", fontSize = 16.sp, color = AppTheme.colors.textPrimary)
      }
      return@Column
    }
    LazyColumn(
      Modifier.fillMaxSize(),
      state = listState,
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
    ) {
      items(exchanges, key = { it.index }) { exchange ->
        ExchangeCard(
          exchange = exchange,
          onCopy = {
            clipboard.setText(
              AnnotatedString(
                buildString {
                  appendLine("#${exchange.index} ${exchange.time} ${exchange.provider} ${exchange.endpoint}")
                  appendLine("HTTP ${exchange.status}")
                  appendLine("--- request ---")
                  appendLine(pretty(exchange.request))
                  if (exchange.thinking.isNotBlank()) {
                    appendLine("--- thinking ---")
                    appendLine(exchange.thinking)
                  }
                  appendLine("--- response ---")
                  append(pretty(exchange.response))
                }
              )
            )
          }
        )
        Spacer(Modifier.height(12.dp))
      }
    }
  }
}

@Composable
private fun ExchangeCard(exchange: DevExchange, onCopy: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem)
      .padding(12.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        "#${exchange.index}",
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.iconCurrent
      )
      Spacer(Modifier.width(8.dp))
      Text(
        "${exchange.time} · ${exchange.provider} · HTTP ${exchange.status}",
        Modifier.weight(1f),
        fontSize = 12.sp,
        color = if (exchange.status in 200..299) AppTheme.colors.textSecondary
        else AppTheme.colors.badge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        "复制",
        Modifier
          .clickable(onClick = onCopy)
          .padding(horizontal = 6.dp, vertical = 4.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.iconCurrent
      )
    }
    Text(
      exchange.endpoint,
      Modifier.padding(top = 4.dp),
      fontFamily = FontFamily.Monospace,
      fontSize = 10.sp,
      color = AppTheme.colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Spacer(Modifier.height(8.dp))
    // 按 exchange 本身缓存:请求/响应都是不可变字符串,格式化一遍就够。
    // 不能用 exchange.index —— 列表清空重填或流式追加时 index 不变而内容会变,会展示旧报文。
    val reqText = remember(exchange) { pretty(exchange.request) }
    val respText = remember(exchange) { pretty(exchange.response) }
    CodeBox(title = "请求体", code = reqText)
    Spacer(Modifier.height(8.dp))
    // 思考链单独一框:从响应 JSON 里提出来,不用在一整段原文里找
    if (exchange.thinking.isNotBlank()) {
      CodeBox(title = "思考链", code = exchange.thinking)
      Spacer(Modifier.height(8.dp))
    }
    CodeBox(title = "响应", code = respText)
  }
}

/**
 * 只读代码框:深色底 + 等宽字体,里面是完整原文,横向可以拖,纵向限高。
 *
 * 用可横向滚动的 Text 而不是 TextField:这类内容只给看与复制,不给改。
 * 标题右边的「复制」只拷这一框的内容 —— 想只要输入或只要输出时不用再从整段里剔。
 */
@Composable
private fun CodeBox(title: String, code: String) {
  val clipboard = LocalClipboardManager.current
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(TerminalBackground)
      .padding(8.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        title,
        Modifier.weight(1f),
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        color = TerminalDim
      )
      Text(
        "复制",
        Modifier
          .clip(RoundedCornerShape(4.dp))
          .clickable { clipboard.setText(AnnotatedString(code)) }
          .padding(horizontal = 6.dp, vertical = 2.dp),
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        color = TerminalGreen
      )
    }
    Spacer(Modifier.height(4.dp))
    Box(
      Modifier
        .fillMaxWidth()
        .heightIn(max = 260.dp)
        .verticalScroll(rememberScrollState())
    ) {
      Text(
        code,
        Modifier.horizontalScroll(rememberScrollState()),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        color = TerminalText
      )
    }
  }
}

/** 能解析成 JSON 就按 2 空格缩进展开,否则原样返回。 */
private fun pretty(raw: String): String =
  // 整段 JSON 重新缩进会多出几份副本:超长报文原样显示,总比把组合线程卡住强
  if (raw.length > PRETTY_LIMIT) raw else runCatching { JSONObject(raw).toString(2) }.getOrElse { raw }

/**
 * 请求体编辑页:整段 JSON 就是一个代码框。
 *
 * 直接改整段文本(不再一项一项地填),顶部能切服务商(切过去先按该家的默认体填好),
 * 底部是重置与保存。保存前校验:必须是 JSON 对象、且带 model 字段。
 */
@Composable
private fun RequestEditor(
  modifier: Modifier = Modifier,
  config: DevRequestConfig,
  onBack: () -> Unit,
  onSave: (DevRequestConfig) -> Unit
) {
  BackHandler { onBack() }
  var draft by remember { mutableStateOf(config) }
  var error by remember { mutableStateOf<String?>(null) }

  val provider = draft.providerSpec()

  /** 改请求体失败(JSON 坏了)时统一给这句提示,别让按钮看着像坏了。 */
  fun apply(next: DevRequestConfig?) {
    if (next == null) {
      error = "请求体不是合法的 JSON 对象"
    } else {
      draft = next
      error = null
    }
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "请求体", onBack = onBack)
    ProviderChips(
      current = provider,
      onPick = { draft = DevRequestConfig.defaultFor(it) }
    )
    UrlRow(
      url = draft.url,
      onValueChange = { draft = draft.copy(url = it) }
    )
    // 模型:同一个接口地址下的不同模型,点一下只改 body 里的 model 字段
    ModelChips(
      models = provider.models,
      current = draft.rawModel(),
      onPick = { name -> apply(draft.withModel(name)) }
    )
    DevToggleRow(
      title = "深度思考",
      hint = specHint(provider.thinking),
      checked = draft.thinkingEnabled(),
      supported = provider.thinking.supported,
      onToggle = { apply(draft.withThinking(!draft.thinkingEnabled())) }
    )
    DevToggleRow(
      title = "联网搜索",
      hint = specHint(provider.search),
      checked = draft.searchEnabled(),
      supported = provider.search.supported,
      onToggle = { apply(draft.withSearch(!draft.searchEnabled())) }
    )
    Text(
      "角色设定在「角色」页填写,发送时会作为一条 system 消息插到最前面;这里只放请求体本身。" +
        "模型与两个开关也是改这份请求体,改完点下面的「保存」才落盘。",
      Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
      fontSize = 11.sp,
      color = AppTheme.colors.textSecondary
    )
    Spacer(Modifier.height(8.dp))
    RequestBodyBox(
      text = draft.body,
      subtitle = "POST ${draft.endpoint()}",
      onValueChange = {
        draft = draft.copy(body = it)
        error = null
      },
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 12.dp)
    )
    if (error != null) {
      Text(
        error!!,
        Modifier.padding(horizontal = 16.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.badge
      )
    }
    DialogActions(
      cancelText = "重置默认",
      confirmText = "保存",
      onCancel = {
        draft = DevRequestConfig.defaultFor(provider)
        error = null
      },
      onConfirm = {
        val url = draft.url.trim()
        val parsed = runCatching { JSONObject(draft.body) }.getOrNull()
        when {
          !(url.startsWith("http://") || url.startsWith("https://")) ->
            error = "URL 必须以 http:// 或 https:// 开头"

          parsed == null -> error = "请求体不是合法的 JSON 对象"
          parsed.optString("model").isBlank() -> error = "请求体里缺少 model 字段"
          else -> {
            error = null
            onSave(draft.copy(url = url))
          }
        }
      }
    )
  }
}

@Composable
private fun ProviderChips(current: ApiProvider, onPick: (ApiProvider) -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 8.dp)
  ) {
    ApiModels.PROVIDERS.forEach { provider ->
      val selected = provider.label == current.label
      Box(
        Modifier
          .weight(1f)
          .padding(horizontal = 4.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.listItem)
          .clickable { onPick(provider) }
          .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
      ) {
        Text(
          provider.label,
          fontSize = 13.sp,
          color = if (selected) AppTheme.colors.listItem else AppTheme.colors.textPrimary,
          maxLines = 1
        )
      }
    }
  }
}

/** URL 是独立配置(不在请求体里),所以单独一行放;它下面的代码框只放请求体。 */
@Composable
private fun UrlRow(url: String, onValueChange: (String) -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.listItem)
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      "URL",
      Modifier.width(44.dp),
      fontSize = 13.sp,
      color = AppTheme.colors.textSecondary
    )
    BasicTextField(
      value = url,
      onValueChange = onValueChange,
      modifier = Modifier.weight(1f),
      textStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = AppTheme.colors.textPrimary
      ),
      singleLine = true,
      cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
    )
  }
}

/**
 * 这家接口自己的模型清单:都是同一个 URL / 同一把 KEY 下的不同模型,点一下就换。
 *
 * 模型名长短差得多(如 qwen3-coder-plus),所以整行可横向滑,不截断。
 */
@Composable
private fun ModelChips(models: List<String>, current: String, onPick: (String) -> Unit) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
    Text(
      "模型",
      Modifier.padding(bottom = 6.dp),
      fontSize = 11.sp,
      color = AppTheme.colors.textSecondary
    )
    Row(
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      models.forEach { name ->
        val selected = name.equals(current, ignoreCase = true)
        Box(
          Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
              if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.listItem
            )
            .clickable { onPick(name) }
            .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
          Text(
            ModelNames.display(name),
            fontSize = 13.sp,
            maxLines = 1,
            color = if (selected) AppTheme.colors.listItem else AppTheme.colors.textPrimary
          )
        }
      }
    }
  }
}

/**
 * 一行开关:深度思考 / 联网搜索共用。
 *
 * [checked] 从请求体里读出来(不是自己记一份),所以在代码框里手改参数后这里的开关会跟着变;
 * [supported] 为 false 表示这家没有内置这个参数:整行置灰,只留一句「可以手写」的小字。
 */
@Composable
private fun DevToggleRow(
  title: String,
  hint: String,
  checked: Boolean,
  supported: Boolean,
  onToggle: () -> Unit
) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 2.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.listItem)
      .clickable(enabled = supported, onClick = onToggle)
      .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        title,
        fontSize = 13.sp,
        color = if (supported) AppTheme.colors.textPrimary else AppTheme.colors.more
      )
      Text(hint, fontSize = 11.sp, color = AppTheme.colors.textSecondary)
    }
    Spacer(Modifier.width(8.dp))
    // 开关只做展示,点击交给整行,和自己那套设置项一致
    Switch(
      checked = checked && supported,
      enabled = supported,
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

/** 开关下面那行小字:写清楚这个开关会往请求体里写什么,或者为什么用不了。 */
@Composable
private fun specHint(spec: DevParamSpec): String = when {
  spec.key != null -> t("写进请求体:{0}", spec.key)
  spec.onModel != null -> t("打开时模型切到 {0}", ModelNames.display(spec.onModel))
  else -> t("该服务商未内置这个参数,可以在请求体里手写")
}

/**
 * Inspector 轻量工具页(F2):两个按钮,不多做。
 *
 * 1. **批量导出当前角色**:把这个 friend_id 的三张表导出成 JSONL,写到
 *    [BugReport.resolveDir](外部目录优先,文件管理器能直接拿到);
 * 2. **注入假轮次**:往当前角色的 Inspector 里塞一条 `source=manual_inject` 的记录,
 *    用来验证列表 / 详情 / 导出在这些数据上是否正常。
 *
 * 两个动作都只动 Inspector,不写聊天记录、不影响普通用户的功能入口。
 */
@Composable
private fun DevInspectorToolsPage(
  modifier: Modifier = Modifier,
  target: User?,
  onResult: (DevEvent) -> Unit,
  onBack: () -> Unit,
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var notice by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "Inspector 工具", onBack = onBack)
    Column(
      Modifier
        .fillMaxWidth()
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
      Text(
        if (target == null) "当前没有可操作的角色:先去主聊天打开一个会话。" else "当前角色:${target.name}",
        fontSize = 14.sp,
        color = AppTheme.colors.textPrimary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        "调试模式:${if (com.reimei.intersect.data.DevMode.enabled) "开" else "关(去 设置 → 开发者 打开)"}" +
          " · 注入的数据在列表里标「注入」,导出里 source=manual_inject",
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary,
      )
      Spacer(Modifier.height(12.dp))

      DevToolButton("批量导出当前角色(JSONL)", enabled = target != null && !busy) {
        val friend = target ?: return@DevToolButton
        val repo = Inspector.repository() ?: return@DevToolButton
        busy = true
        scope.launch {
          val text = withContext(Dispatchers.IO) {
            runCatching {
              val jsonl = repo.exportFriend(friend.id)
              val file = java.io.File(BugReport.resolveDir(context), "inspect_${friend.id}.jsonl")
              file.parentFile?.mkdirs()
              file.writeText(jsonl, Charsets.UTF_8)
              "已导出 ${jsonl.lines().size} 行:${file.absolutePath}"
            }.getOrElse { "导出失败:${it.message ?: "未知原因"}" }
          }
          busy = false
          notice = text
          onResult(if (text.startsWith("导出失败")) DevEvent.INSPECTOR_EXPORT_FAILED else DevEvent.INSPECTOR_EXPORTED)
        }
      }
      Spacer(Modifier.height(8.dp))
      DevToolButton("注入一条假轮次(仅测试)", enabled = target != null && !busy) {
        val friend = target ?: return@DevToolButton
        val repo = Inspector.repository() ?: return@DevToolButton
        busy = true
        scope.launch {
          val text = withContext(Dispatchers.IO) {
            runCatching {
              val counts = repo.counts(friend.id)
              val record = repo.injectRound(
                friendId = friend.id,
                roundIndex = counts.requests + 1,
                note = "压测注入的假轮次",
              )
              "已注入 ${record.requestId} · source=${record.source}"
            }.getOrElse { "注入失败:${it.message ?: "未知原因"}" }
          }
          busy = false
          notice = text
          onResult(if (text.startsWith("注入失败")) DevEvent.INSPECTOR_INJECT_FAILED else DevEvent.INSPECTOR_INJECTED)
        }
      }

      val n = notice
      if (n != null) {
        Spacer(Modifier.height(12.dp))
        Text(n, fontSize = 12.sp, color = AppTheme.colors.textSecondary)
      }
      Spacer(Modifier.height(16.dp))
      Text(
        "导出的文件与「调试记录」页里导出的格式一致(每行带 type 字段);" +
          "这些动作不改聊天记录,也不给普通用户新增任何入口。",
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary,
      )
    }
  }
}

/** 工具页上的一个大按钮:禁用时变灰,点击不触发。 */
@Composable
private fun DevToolButton(text: String, enabled: Boolean, onClick: () -> Unit) {
  Text(
    text,
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.textFieldBackground)
      .clickable(enabled = enabled, onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    fontSize = 14.sp,
    color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.textSecondary,
  )
}
