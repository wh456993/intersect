package com.reimei.intersect

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiKeyEditTarget
import com.reimei.intersect.data.ApiKeyStore
import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.CharacterModule
import com.reimei.intersect.data.Chat
import com.reimei.intersect.data.ChatReply
import com.reimei.intersect.data.ChatService
import com.reimei.intersect.data.ChatStore
import com.reimei.intersect.data.clock.ClockAuthority
import com.reimei.intersect.data.clock.RefreshGate
import com.reimei.intersect.data.clock.RollbackEvaluator
import com.reimei.intersect.data.clock.TimeChangeEvent
import com.reimei.intersect.data.clock.TimeRollbackEvent
import com.reimei.intersect.data.clock.TimeState
import com.reimei.intersect.data.clock.TimeWriteSource
import com.reimei.intersect.data.clock.UnifiedTimeAuthority
import com.reimei.intersect.data.console.ConsoleCommand
import com.reimei.intersect.data.console.DirectorConsole
import com.reimei.intersect.data.FriendsStore
import com.reimei.intersect.data.inspect.Inspector
import com.reimei.intersect.data.Item
import com.reimei.intersect.data.ItemStore
import com.reimei.intersect.data.MeMenu
import com.reimei.intersect.data.MemoryRounds
import com.reimei.intersect.data.MemoryStamp
import com.reimei.intersect.data.MemoryStore
import com.reimei.intersect.data.MetaInfo
import com.reimei.intersect.data.MetaInfoStore
import com.reimei.intersect.data.memory.MemoryPipeline
import com.reimei.intersect.data.memory.MemoryRepository
import com.reimei.intersect.data.memory.SummarySkipStore
import com.reimei.intersect.data.memory.SummaryState
import com.reimei.intersect.data.Module
import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.RoleplayMode
import com.reimei.intersect.data.SceneTime
import com.reimei.intersect.data.SeedStore
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.time.BaseTime
import com.reimei.intersect.data.time.ClockPersistence
import com.reimei.intersect.data.time.ClockSession
import com.reimei.intersect.data.time.ClockState
import com.reimei.intersect.data.time.ClockStore
import com.reimei.intersect.data.time.DirectorParser
import com.reimei.intersect.data.time.InjectionPlan
import com.reimei.intersect.data.time.OutputGuard
import com.reimei.intersect.data.time.PrefsClockPersistence
import com.reimei.intersect.data.time.ProgramClock
import com.reimei.intersect.data.time.RoundType
import com.reimei.intersect.data.time.SceneDraft
import com.reimei.intersect.data.time.SceneCalendar
import com.reimei.intersect.data.time.SceneEditor
import com.reimei.intersect.data.time.TimeFallback
import com.reimei.intersect.data.time.TimeLogs
import com.reimei.intersect.data.time.TimeRounds
import com.reimei.intersect.data.truncateAt
import com.reimei.intersect.data.UidStore
import com.reimei.intersect.data.UsageLog
import com.reimei.intersect.data.UsageCharacters
import com.reimei.intersect.data.UsagePlan
import com.reimei.intersect.data.User
import com.reimei.intersect.data.Worldview
import com.reimei.intersect.data.world.ContextInjector
import com.reimei.intersect.data.world.ItemManager
import com.reimei.intersect.data.world.PreModelConfig
import com.reimei.intersect.data.world.PreModelEngine
import com.reimei.intersect.data.world.PreModelTrigger
import com.reimei.intersect.data.world.SemanticMapper
import com.reimei.intersect.data.world.Space
import com.reimei.intersect.data.world.SpaceManager
import com.reimei.intersect.data.world.SpaceStore
import com.reimei.intersect.data.world.WorldState
import com.reimei.intersect.data.world.WorldStore
import com.reimei.intersect.data.world.WorldTick
import java.util.Collections
import java.util.IdentityHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainViewModel : ViewModel() {
  private val deliveries = IdentityHashMap<Msg, Pair<Chat, kotlinx.coroutines.Job>>()
  private var streamingAnchor: Msg? = null

  private fun cancelRemovedDeliveries(chat: Chat) {
    deliveries.entries.filter { it.value.first === chat && chat.msgs.none { msg -> msg === it.key } }
      .forEach { (anchor, entry) ->
        if (streamingAnchor === anchor) {
          chat.streamingMessage = null
          streamingAnchor = null
        }
        entry.second.cancel()
      }
  }

  /** 会话列表(含聊天记录),从本地存储加载;首次启动时播种内置助手。 */
  val chats = mutableStateListOf<Chat>()

  /** 通讯录里的好友,从本地存储加载。 */
  val contacts = mutableStateListOf<User>()

  /** 已添加的 API KEY,从本地存储加载。 */
  val apiKeys = mutableStateListOf<ApiKey>()

  /** 聊天页里被勾选的消息。放在 ViewModel 里:返回手势和多选状态才能互相配合。 */
  val selectedMsgs = mutableStateListOf<Msg>()

  /** 是否处于多选状态。 */
  val hasSelection: Boolean get() = selectedMsgs.isNotEmpty()

  /** 正在等回复的请求数(>0 时聊天页显示「对方正在输入...」)。 */
  var replyingCount by mutableStateOf(0)
    private set

  /** 上一轮请求失败的原因;null 表示没有失败。不属于聊天记录,不写盘。 */
  var replyError: String? by mutableStateOf(null)
    private set

  /** 导演时间指令 / 时钟回滚的回显(成功与拒绝都走这里)。与 [replyError] 分开:这不是错误。 */
  var clockNotice: String? by mutableStateOf(null)
    private set

  /** 模块 4.2 —— 阻塞式记忆总结的状态机。`Loading` 时聊天页禁用输入与发送。 */
  var summaryState: SummaryState by mutableStateOf(SummaryState.Idle)
    private set

  /**
   * 被阻塞式总结拦下的那条待发消息。
   *
   * 重试成功 / 强制跳过之后要把它真的发出去 —— 用户输入不该因为一次网络失败就消失。
   */
  var pendingUserText: String? by mutableStateOf(null)
    private set

  /** [pendingUserText] 属于哪个会话:切换会话后不能在另一个会话里把这句话发出去。 */
  var pendingSummaryFriendId: String? by mutableStateOf(null)
    private set

  /** 模块 1.3 —— 待确认的时间回退(非 null 时页面弹确认框)。 */
  var rollbackEvent: TimeRollbackEvent? by mutableStateOf(null)
    private set

  /** 模块 1.1 / 2.1 —— 当前会话的世界状态(顶栏与世界状态注入都用它)。 */
  var world: WorldState? by mutableStateOf(null)
    private set

  /** 模块 1.2 —— 虚拟时钟:物理时钟驱动,进出后台暂停/恢复(见 [onClockBackground])。 */
  private val clockAuthority = ClockAuthority()
  // Shared virtual clock and world cache require serialization across conversations too.
  private val deliveryMutex = Mutex()
  private val WEATHER_CONFIG = com.reimei.intersect.data.world.WeatherRotationConfig(
    360L, listOf(
      com.reimei.intersect.data.world.WeatherOption("晴", 4),
      com.reimei.intersect.data.world.WeatherOption("多云", 3),
      com.reimei.intersect.data.world.WeatherOption("雨", 2),
    ),
  )

  /**
   * P0 —— 时间变更事件的序号:每经统一入口成功写一次 +1。
   *
   * 这是**唯一**的时间变更通知通道:好感那行 / 导演提示 / 场景重算都靠它触发,
   * 不再各读各的(`world` 与 `clockNotice` 两条通道容易读到不一致的时间)。
   */
  var timeRevision by mutableStateOf(0)
    private set

  /** 最近一次时间变更事件(调试与测试用)。 */
  var lastTimeEvent: TimeChangeEvent? by mutableStateOf(null)
    private set

  /** 正式时间账本的落盘口:唯一实现是 [PrefsClockPersistence],模块里不直接碰 [ClockStore]。 */
  private fun clockPersistence(context: Context): ClockPersistence = PrefsClockPersistence(context)

  /**
   * P0 —— **唯一的时间写入入口**。
   *
   * 每次操作现构造:账本一律以盘上为准(统一入口内部还会再读一次),所以两个入口交错执行
   * 不会基于旧账本算新状态。虚拟时钟是实例共用的那一个,由入口串行化写入。
   *
   * [saveVirtual] 把新的虚拟时钟快照写进世界状态并落盘;[onEvent] 只做 UI 通知,
   * 回显文案仍由各调用点决定。
   */
  private fun unifiedTime(context: Context, friendId: String?): UnifiedTimeAuthority {
    val appContext = context.applicationContext
    return UnifiedTimeAuthority(
      friendId = friendId,
      store = clockPersistence(appContext),
      // 非当前会话只能修改自己的账本,不能推进当前会话共用的虚拟时钟。
      virtual = if (friendId == null || worldFriendId == friendId) clockAuthority else ClockAuthority().apply {
        restore(WorldStore.load(appContext, friendId, System.currentTimeMillis()).timeState)
      },
      saveVirtual = { snapshot ->
        val chat = currentChat
        if (chat != null && chat.friend.id == friendId && worldFriendId == friendId) {
          world = world?.withTime(snapshot)
          world?.let { WorldStore.save(appContext, chat.friend.id, it) }
        }
      },
      onEvent = { event ->
        lastTimeEvent = event
        timeRevision += 1
      },
    )
  }

  /** [world] 属于哪个角色;切会话时重新装载。 */
  private var worldFriendId: String? = null

  /** P0 —— 用户正在输入草稿(输入期间暂停计时)。 */
  private var typingPaused = false

  /** P0 —— 页面在后台(Activity.onStop):冻结虚拟时钟与程序推进。 */
  private var clockBackground = false

  /**
   * P0 —— 用户输入期间暂停计时:草稿非空即暂停,清空 / 发出后恢复。
   *
   * 暂停的落点是统一入口的虚拟时钟冻结([UnifiedTimeAuthority.pauseVirtual]),
   * 程序推进([tickProgramClock])在输入中 / 后台时也只刷新基准、不推进 ——
   * 于是「用户正在打字」这段时间两套时钟都不走。
   */
  fun setTyping(context: Context, chat: Chat?, typing: Boolean) {
    if (typingPaused == typing) return
    typingPaused = typing
    val target = chat ?: return
    if (!hasWorld(target.friend)) return
    // 后台期间不在这里恢复/暂停:等回前台时由 onClockForeground 统一恢复
    if (clockBackground) return
    val appContext = context.applicationContext
    val friendId = target.friend.id
    val unified = unifiedTime(appContext, friendId)
    if (typing) {
      unified.pauseVirtual()
    } else {
      unified.resumeVirtual()
      tickProgramClock(appContext, target)
    }
    if (worldFriendId == friendId) world = world?.withTime(clockAuthority.snapshot())
  }

  /**
   * P0 —— 按现实时间速率推进剧情时钟(角色代入)。
   *
   * 现实里走过的整分钟交给统一入口([UnifiedTimeAuthority.advanceProgramMinutes]):它按倍率推进账本,
   * 并把虚拟时钟按同一增量镜像 —— 两套时钟不会分叉。
   * 暂停中(后台 / 输入中 / `/time pause`)、正在等回复(不能把请求期间的账本基线改掉)
   * 时不推进,只把基准推到现在(暂停期间的现实时间不计入剧情)。本体代入没有剧情时钟,直接返回 false。
   */
  fun tickProgramClock(context: Context, chat: Chat?): Boolean {
    val target = chat ?: return false
    if (!hasWorld(target.friend)) return false
    if (replyingCount > 0) return false
    val appContext = context.applicationContext
    val friendId = target.friend.id
    val now = System.currentTimeMillis()
    val last = ProgramClock.lastSync(appContext, friendId)
    if (last == null) {
      ProgramClock.markSync(appContext, friendId, now)
      return false
    }
    val paused = clockBackground || typingPaused || clockPersistence(appContext).load(friendId).state.paused
    if (paused) {
      ProgramClock.markSync(appContext, friendId, now)
      return false
    }
    val elapsed = ProgramClock.elapsed(last, now)
    if (elapsed.minutes <= 0) return false
    val result = unifiedTime(appContext, friendId)
      .advanceProgramMinutes(elapsed.minutes, atRound = summaryRounds(target).size)
    ProgramClock.markSync(appContext, friendId, elapsed.nextBase)
    if (result.applied && worldFriendId == friendId) refreshWorld(appContext, target)
    return result.applied
  }

  private var itemManager = ItemManager()
  private var spaceManager = SpaceManager()

  /**
   * 这个角色的会话有没有「世界」—— 空间 / 物品 / 剧情时钟 / 前置世界状态这一整套。
   *
   * **只有角色代入有**([RoleplayMode.AVATAR_BASED],它自己声明了 SPACE / ITEMS / WORLDVIEW /
   * BACKGROUND / BASE_TIME)。本体代入([RoleplayMode.SELF_INSERT])就是用户本人活在真实时间里:
   * 时间直接取系统时钟(手机的时间由网络授时保持同步),**没有独立的计时器**,也没有物品 /
   * 空间 / 人物这些可管理的世界。所以那条链路上的读盘、注入、落盘在这里一刀切掉:
   * `hasWorld` 为 false 时,世界 / 物品 / 拓扑 / 剧情时钟**一个存储都不碰**。
   *
   * 这不是「界面少显示几行」,而是运行时的开关:[deliver] / [refreshWorld] / [ensureWorld] /
   * [worldForModel] / [onClockBackground] 都用它做第一道判断。
   */
  private fun hasWorld(friend: User): Boolean = friend.roleplayMode == RoleplayMode.AVATAR_BASED

  /** 已经问过的回退事件(角色 + 最后一条消息时刻):同一个事件只弹一次窗,不反复打扰。 */
  private var rollbackAsked: Pair<String, Long>? = null

  private var loaded = false

  var openModule: Module? by mutableStateOf(null)
  var currentChat: Chat? by mutableStateOf(null)
    private set

  /** 个人资料页是否展开在首页之上。 */
  var showProfile by mutableStateOf(false)
    private set

  /** 添加角色页是否展开。 */
  var showAddFriend by mutableStateOf(false)
    private set

  /** 聊天信息页当前对应的会话,null 表示没打开。 */
  var chatInfoChat: Chat? by mutableStateOf(null)
    private set

  /** 角色信息页对应的角色 id,null 表示没打开。 */
  var characterInfoId: String? by mutableStateOf(null)
    private set

  /** 角色信息页里「角色身份」子页是否打开。 */
  var showCharacterIdentity: Boolean by mutableStateOf(false)
    private set

  /** 角色信息页里「世界观」子页是否打开(角色代入专属)。 */
  var showWorldview: Boolean by mutableStateOf(false)
    private set

  /** 角色信息页里「背景」子页是否打开(角色代入专属)。 */
  var showBackground: Boolean by mutableStateOf(false)
    private set

  /** 角色信息页里「时间管理器」子页(基准时间编辑器)是否打开。 */
  var showBaseTime: Boolean by mutableStateOf(false)
    private set

  /** 物品管理器页对应的角色 id,null 表示没打开。 */
  var itemManagerFriendId: String? by mutableStateOf(null)
    private set

  /** 物品管理器里「添加物品」表单是否打开。 */
  var showAddItem: Boolean by mutableStateOf(false)
    private set

  /** 物品管理器里当前角色的物品目录。 */
  val items = mutableStateListOf<Item>()

  /** 空间管理器页对应的角色 id,null 表示没打开。 */
  var spaceManagerFriendId: String? by mutableStateOf(null)
    private set

  /** 空间管理器里「添加空间」表单是否打开。 */
  var showAddSpace: Boolean by mutableStateOf(false)
    private set

  /** 空间管理器里当前角色的空间拓扑。 */
  val spaces = mutableStateListOf<Space>()

  /**
   * 空间管理器页顶部显示的「当前地点」。
   *
   * 它读的是世界状态([WorldStore])里那个名字,不是清单里的某一项:地点可能指向一个还没登记的名字
   * (导演指令第一次写 `<*废弃医院>` 时就还没登记进清单)。
   */
  var currentSpaceName by mutableStateOf("")
    private set

  /** 记忆库页对应的角色 id,null 表示没打开。 */
  var memoryFriendId: String? by mutableStateOf(null)
    private set

  /**
   * 调试记录(Inspector)列表页对应的角色 id,null 表示没打开。
   *
   * 存的是**当前会话/当前角色卡的 id**:界面每次打开都只喂这一个值,
   * Inspector 的所有查询也都带它 —— 切换角色后看到的必然是另一个角色的数据,
   * 不存在「同一次打开里混着两个角色」的可能。
   */
  var inspectorFriendId: String? by mutableStateOf(null)
    private set

  /**
   * 自动总结完成后 +1。
   *
   * 记忆库页据此重读本地状态:总结是在聊天页后台跑完的,页面上那份快照得跟着刷新,
   * 否则用户切过去看到的还是「还没总结」。
   */
  var memoryVersion by mutableStateOf(0)
    private set

  /**
   * 「这个角色有一轮新的微总结待生效」的标记(只在内存里)。
   *
   * 时间子系统的总结轮需要知道「这一轮是不是刚有了新总结」:有就推进 `last_summary_period`
   * 并吸收 pending 导演补丁。旧实现靠「记忆里有总结」判断,那会让每一轮都算总结轮;
   * 现在只在流水线真的写进一条新微总结后置位,用完即清。
   *
   * 进程重启后丢掉是可以接受的:它只影响时钟的记账时机,不影响报文结构。
   */
  private val summaryRoundPending = mutableSetOf<String>()

  /** 「我」页里当前打开的功能入口,null 表示没打开。 */
  var meMenu: MeMenu? by mutableStateOf(null)
    private set

  /** API KEY 的添加 / 修改页,null 表示没打开。 */
  var apiKeyEdit: ApiKeyEditTarget? by mutableStateOf(null)
    private set

  /** 开发者控制台页是否展开在设置页之上。 */
  var showDeveloper by mutableStateOf(false)
    private set

  /** 预见性返回手势的进度:0 表示没在拖,1 表示已经滑到底。 */
  var backProgress by mutableStateOf(0f)
    private set

  /** 首次进入主界面时把好友和会话都读进来,重复调用无副作用。 */
  fun ensureLoaded(context: Context) {
    if (loaded) return
    loaded = true
    val appContext = context.applicationContext
    // 老版本的示例角色与内置默认角色卡在这里一次性清掉(不再播种任何角色)
    SeedStore.migrate(appContext)
    reloadFromStores(appContext)
  }

  /**
   * 从磁盘重新读入全部数据。
   *
   * 恢复备份会直接改写 SharedPreferences,内存里这份列表就过期了;这里整体重读一次,
   * 界面才会立刻反映出恢复后的角色、会话与 KEY。已经打开的聊天页/聊天信息页指向的是
   * 被替换掉的旧对象,所以一并收起来,让用户从列表重新进入。
   */
  fun reloadFromStores(context: Context) {
    val appContext = context.applicationContext
    contacts.clear()
    contacts.addAll(FriendsStore.load(appContext))
    // 会话也来自本地存储:发过的消息、删除重启后都还在
    chats.clear()
    chats.addAll(ChatStore.load(appContext) ?: emptyList())
    // 唯一 ID 跟着角色记录走:老数据 / 恢复回来的角色在这里补号、登记与纠正撞号
    ensureCharacterUids(appContext)
    apiKeys.clear()
    apiKeys.addAll(ApiKeyStore.load(appContext))
    // 让会话里的好友信息跟着通讯录走,头像、签名才能反映到界面
    chats.forEach { chat ->
      contacts.firstOrNull { it.id == chat.friend.id }?.let { chat.friend = it }
    }
    selectedMsgs.clear()
    currentChat = null
    chatInfoChat = null
    characterInfoId = null
    showCharacterIdentity = false
    showWorldview = false
    showBackground = false
    showBaseTime = false
    itemManagerFriendId = null
    showAddItem = false
    items.clear()
    spaceManagerFriendId = null
    showAddSpace = false
    spaces.clear()
    currentSpaceName = ""
    memoryFriendId = null
    openModule = null
    backProgress = 0f
    replyError = null
    // P1 —— 恢复备份会改写 memory.db 与价格配置:让记忆库页 / 好感行 / 价格页重新读取
    memoryVersion++
  }

  /** 会话是内存里的可变列表,任何改动都得显式写盘才算永久。 */
  private fun saveChats(context: Context) {
    ChatStore.save(context.applicationContext, chats)
  }

  /**
   * 保证每个角色都有一个唯一 ID。
   *
   * 三件事:老数据里还没发号的角色补一个(按创建顺序,最早加的拿最小的号)、把已有的号
   * 登记进计数器(恢复备份 / 换机后号可能比本机计数器大)、以及纠正撞号
   * (两台设备各自发过同一个号,合并恢复后会有两个角色共用一个号)。
   *
   * 补出来的号写回通讯录并落盘 —— 从这个版本起号跟着角色走,备份也就带着它了。
   */
  private fun ensureCharacterUids(context: Context) {
    // 第一轮:先登记已有的号(撞号的一个先判出来),否则接下来补号可能正好补到某个号上
    val seen = HashSet<Long>()
    val conflicting = HashSet<String>()
    contacts.asReversed().forEach { user ->
      val uid = user.uid ?: return@forEach
      if (!seen.add(uid)) conflicting.add(user.id)
    }
    seen.forEach { uid -> UidStore.reserve(context, uid) }
    // 不在通讯录里的角色(只在会话里留了一份快照)同样算数
    chats.forEach { chat -> chat.friend.uid?.let { uid -> UidStore.reserve(context, uid) } }

    // 第二轮:缺号的补一个,撞号(后到的那个)换一个
    var changed = false
    val fixed = contacts.map { user ->
      if (user.uid != null && user.id !in conflicting) {
        user
      } else {
        changed = true
        user.copy(uid = UidStore.nextUid(context))
      }
    }
    if (changed) {
      contacts.clear()
      contacts.addAll(fixed)
      FriendsStore.save(context, contacts)
    }
  }

  /**
   * 这个会话对方角色的 UID;老数据里的角色还没有号时当场发一个,并写进会话。
   *
   * 会话里存着一份对方快照,写进去就随消息一起落盘,下一次不必再发号。
   */
  private fun characterUidOf(context: Context, chat: Chat): Long {
    chat.friend.uid?.let { return it }
    val uid = UidStore.nextUid(context)
    chat.friend = chat.friend.copy(uid = uid)
    return uid
  }

  fun openProfile() {
    showProfile = true
  }

  fun closeProfile() {
    showProfile = false
  }

  fun openAddFriend() {
    showAddFriend = true
  }

  fun closeAddFriend() {
    showAddFriend = false
  }

  fun openMeMenu(menu: MeMenu) {
    meMenu = menu
  }

  fun closeMeMenu() {
    meMenu = null
    apiKeyEdit = null
    showDeveloper = false
  }

  fun openDeveloper() {
    showDeveloper = true
  }

  /** 退出开发者页就关掉控制台页。 */
  fun closeDeveloper() {
    showDeveloper = false
  }

  /** 打开 API KEY 的添加(key 传 null)或修改页。 */
  fun openApiKeyEdit(key: ApiKey?) {
    apiKeyEdit = ApiKeyEditTarget(key?.id)
  }

  fun closeApiKeyEdit() {
    apiKeyEdit = null
  }

  /** 保存 API KEY:原文存在就替换那一条,否则新增,然后整体落盘。 */
  fun saveApiKey(
    context: Context,
    original: ApiKey?,
    name: String,
    model: String,
    url: String,
    key: String
  ) {
    val stored = if (original == null) {
      ApiKey(ApiKeyStore.newId(), name, model, url, key)
    } else {
      original.copy(name = name, model = model, url = url, key = key)
    }
    val index = apiKeys.indexOfFirst { it.id == stored.id }
    if (index >= 0) apiKeys[index] = stored else apiKeys.add(stored)
    ApiKeyStore.save(context.applicationContext, apiKeys)
  }

  fun deleteApiKey(context: Context, key: ApiKey) {
    apiKeys.removeAll { it.id == key.id }
    ApiKeyStore.save(context.applicationContext, apiKeys)
  }

  /**
   * 这个会话实际生效的 API KEY。
   *
   * 优先用它自己关联的那条;没关联过、或者关联的那条已经被删掉了,就回落到列表里的第一条。
   * 这样每个聊天都「总是有一个模型」——新会话与老会话都不用先去设置里点一遍。
   */
  fun apiKeyOf(chat: Chat): ApiKey? =
    chat.apiKeyId?.let { id -> apiKeys.firstOrNull { it.id == id } } ?: apiKeys.firstOrNull()

  /** 把会话关联到某条 API KEY(模型跟着 KEY 走);传 null 表示改回跟随默认。 */
  fun bindApiKey(context: Context, chat: Chat, key: ApiKey?) {
    val target = key?.id
    if (chat.apiKeyId == target) return
    chat.apiKeyId = target
    saveChats(context)
  }

  /**
   * 这个会话的「深度思考」开关(入口在输入栏的附件面板里)。
   *
   * 只改开关不动历史:下一轮请求体里就会带上服务商的思考参数(见 [ChatService.payload]),
   * 已经收到的回复与它们的思考内容都不受影响。改完立刻落盘。
   */
  fun toggleThinking(context: Context, chat: Chat) {
    chat.thinking = !chat.thinking
    saveChats(context.applicationContext)
  }

  /** 某个角色实际生效的 API KEY:会话关联的那条,没有关联就用列表里的第一条。 */
  fun apiKeyForFriend(friendId: String): ApiKey? =
    chats.firstOrNull { it.friend.id == friendId }?.let { apiKeyOf(it) } ?: apiKeys.firstOrNull()

  /**
   * 某个角色的全部轮次(用户一句 + 角色一句为一轮)。
   *
   * 记忆库页拿它手动触发总结,发消息时拿它切「还没总结的原文」—— 两边必须是同一份分组,
   * 否则覆盖轮次会对不上。
   */
  fun roundsOf(friendId: String): List<List<Msg>> =
    chats.firstOrNull { it.friend.id == friendId }
      ?.let { chat -> MemoryRounds.group(chat.msgs.toList()) }
      ?: emptyList()

  /**
   * 后台跑一次记忆流水线(20 轮微总结 → 3 条微总结合成大总结)。
   *
   * 只在攒够轮数时由 [send] 调用;是否该跑、是否已有任务在跑,都由 [MemoryPipeline] 判断。
   * 失败静默 —— 轻量架构不重试,等下一次轮数到 20 的倍数再试。
   *
   * 成功之后把这个角色标成「有一轮新总结待生效」:下一轮请求因此算总结轮
   * (时钟据此推进 `last_summary_period`、吸收 pending 导演补丁),但**报文里不再多出
   * 一条总结消息** —— 记忆内容只走状态快照。
   */
  private fun summarizeMemory(
    context: Context,
    chat: Chat,
    rounds: List<List<Msg>>,
  ) {
    val friendId = chat.friend.id
    MemoryPipeline.maybeLaunch(
      context = context,
      friendId = friendId,
      apiKey = apiKeyOf(chat),
      rounds = rounds,
      // 防脏数据的快照比对读的是「此刻会话里还有多少条消息」,所以走 ViewModel 里的实时数据
      messageCount = { chats.firstOrNull { it.friend.id == friendId }?.msgs?.size ?: 0 },
    ) { ok ->
      if (ok) {
        summaryRoundPending.add(friendId)
        // 让记忆库页重读:新库有数据了
        memoryVersion++
      }
    }
  }

  // —— 开发者压测(TASK-04)——
  //
  // 三个上帝按钮的入口都在开发者控制台的「压测面板」里,但它们动的是**主聊天的真实数据**
  // (chat_store 里的会话 + memory.db),所以实现放在 ViewModel 这一侧:
  // 只有这里持有内存里那份活着的 [chats],绕过它直接改盘上的 JSON 会在下一次
  // saveChats 时被整体覆盖回去。

  /**
   * 一键注入假数据:向某个会话追加 [rounds] 轮「用户:测试语句N / 角色:测试回复N」。
   *
   * **纯本地** —— 不发任何网络请求,只为把轮数瞬间拉满,方便立刻测总结流水线。
   * 只写会话表(chat_store);memory.db 不塞假总结:那会污染微总结的水位,
   * 让之后真实的总结被误判成「这段已总结过」而吞掉。假数据要进记忆库,
   * 就在压测面板里点「强制触发记忆总结」,让流水线按真实数据流走一遍。
   *
   * 返回实际注入的轮数;-1 表示找不到这个会话。
   */
  fun injectFakeRounds(context: Context, friendId: String, rounds: Int): Int {
    val chat = chats.firstOrNull { it.friend.id == friendId } ?: return -1
    val count = rounds.coerceIn(1, MAX_FAKE_ROUNDS)
    repeat(count) { index ->
      val seq = index + 1
      chat.msgs.add(Msg(User.Me, "测试语句$seq").apply { read = true })
      chat.msgs.add(Msg(chat.friend, "测试回复$seq").apply { read = true })
    }
    saveChats(context.applicationContext)
    return count
  }

  /**
   * 强制触发记忆总结:**无视 `rounds % 20 == 0`**,直接按当前水位往后总结一段。
   *
   * 走的是和自动触发完全同一套落库逻辑([MemoryPipeline.launchManual]),所以这里测出来的
   * 报文、消耗与写入的库表都和真实运行一致 —— 唯一区别是「什么时候开始」由人决定。
   *
   * 返回 false 表示没启动:没有会话 / 没有可用 KEY / 这个角色正有一次总结在跑 / 没有可总结的轮次。
   */
  fun forceSummary(context: Context, friendId: String, onFinish: (Boolean) -> Unit = {}): Boolean =
    MemoryPipeline.launchManual(
      context = context.applicationContext,
      friendId = friendId,
      apiKey = apiKeyForFriend(friendId),
      rounds = roundsOf(friendId),
      // 防脏数据的快照比对读的是此刻会话里还剩多少条消息(与自动触发同一条尺子)
      messageCount = { chats.firstOrNull { it.friend.id == friendId }?.msgs?.size ?: 0 },
    ) { ok ->
      if (ok) {
        summaryRoundPending.add(friendId)
        // 记忆库页 / 压测看板据此重读:新库有数据了
        memoryVersion++
      }
      onFinish(ok)
    }

  /**
   * 压测面板就地改过 `memory.db`(比如「清洗脏大总结」)之后调用,让记忆库页重读。
   *
   * 为什么需要它:[memoryVersion] 是 `private set`,而清洗不经过流水线,没有别的机会自增 ——
   * 不通知的话用户切到记忆库页看到的还是清洗前的那条脏大总结。
   */
  fun notifyMemoryChanged() {
    memoryVersion++
  }

  /** 打开某个角色的角色信息页(从聊天信息页的角色名片进来)。 */
  fun openCharacterInfo(friendId: String) {
    characterInfoId = friendId
    showCharacterIdentity = false
    showWorldview = false
    showBackground = false
    showBaseTime = false
  }

  /** 关掉角色信息页,连同它下面的子页。 */
  fun closeCharacterInfo() {
    characterInfoId = null
    showCharacterIdentity = false
    showWorldview = false
    showBackground = false
    showBaseTime = false
    closeMemory()
    closeItemManager()
    closeSpaceManager()
    // 调试记录也是角色信息页的下层:父页关了它也得跟着收起来
    closeInspector()
  }

  /** 打开某个角色的调试记录(Inspector)列表;门禁由调用方判断(调试模式)。 */
  fun openInspector(friendId: String) {
    if (friendId.isBlank()) return
    inspectorFriendId = friendId
  }

  fun closeInspector() {
    inspectorFriendId = null
  }

  /** 打开某角色的记忆库页(即时记忆层 / 引导线索层 / 长期记忆层)。 */
  fun openMemory(friendId: String) {
    memoryFriendId = friendId
  }

  fun closeMemory() {
    memoryFriendId = null
  }

  fun openCharacterIdentity() {
    showCharacterIdentity = true
  }

  fun closeCharacterIdentity() {
    showCharacterIdentity = false
  }

  /** 打开某角色的世界观页(角色代入专属)。 */
  fun openWorldview() {
    showWorldview = true
  }

  fun closeWorldview() {
    showWorldview = false
  }

  /** 打开某角色的背景页(角色代入专属)。 */
  fun openBackground() {
    showBackground = true
  }

  fun closeBackground() {
    showBackground = false
  }

  /** 打开时间管理器页(基准时间编辑器,角色代入专属)。 */
  fun openBaseTime() {
    showBaseTime = true
  }

  fun closeBaseTime() {
    showBaseTime = false
  }

  /** 打开某角色的物品管理器,并把它名下的物品读进来。 */
  fun openItemManager(context: Context, friendId: String) {
    itemManagerFriendId = friendId
    showAddItem = false
    items.clear()
    items.addAll(ItemStore.load(context.applicationContext, friendId))
  }

  /** 关掉物品管理器页,连同它下面的添加表单。 */
  fun closeItemManager() {
    itemManagerFriendId = null
    showAddItem = false
    items.clear()
  }

  fun openAddItem() {
    showAddItem = true
  }

  fun closeAddItem() {
    showAddItem = false
  }

  /** 新增一件物品并落盘。 */
  fun addItem(context: Context, name: String, description: String) {
    val friendId = itemManagerFriendId ?: return
    items.add(Item(ItemStore.newId(), name, description))
    ItemStore.save(context.applicationContext, friendId, items)
  }

  /** 删除一件物品并落盘。 */
  fun deleteItem(context: Context, item: Item) {
    val friendId = itemManagerFriendId ?: return
    items.removeAll { it.id == item.id }
    ItemStore.save(context.applicationContext, friendId, items)
  }

  /** 打开某角色的空间管理器,并把它名下的空间拓扑读进来。 */
  fun openSpaceManager(context: Context, friendId: String) {
    val appContext = context.applicationContext
    spaceManagerFriendId = friendId
    showAddSpace = false
    // 当前会话正开着这个角色时**以内存那份为准**:导演指令 `<*地点名>` 与前置模型初始化
    // 都会往 [spaceManager] 里自动登记空间(并且会落盘),只读盘会看到一份旧清单。
    val topology = topologyOf(appContext, friendId)
    // 读完后回写一次:页面上后来的增删改都基于这一份,不会把自动登记的那些条目冲掉
    SpaceStore.save(appContext, friendId, topology)
    spaces.clear()
    spaces.addAll(topology)
    // 当前地点跟着世界状态走(它才是唯一写入口),这里只读一份用来显示
    currentSpaceName = WorldStore.load(appContext, friendId, System.currentTimeMillis()).location
  }

  /**
   * 某个角色当前的拓扑:[worldFriendId] 就是它时用内存那份([SpaceManager] 是运行时的真相,
   * 里面还含导演指令 / 前置模型自动登记的条目),否则读盘。
   */
  private fun topologyOf(context: Context, friendId: String): List<Space> =
    if (worldFriendId == friendId) spaceManager.topology()
    else SpaceStore.load(context, friendId)

  /** 关掉空间管理器页,连同它下面的添加表单。
   *
   * **不清 [spaces] / [currentSpaceName]**:退场动画期间页面还在组合里,
   * 清掉会让人看着一张空清单滑出去;下次 [openSpaceManager] 本来就会先清再读。
   */
  fun closeSpaceManager() {
    spaceManagerFriendId = null
    showAddSpace = false
  }

  fun openAddSpace() {
    showAddSpace = true
  }

  fun closeAddSpace() {
    showAddSpace = false
  }

  /**
   * 新增一个空间并落盘。
   *
   * 同名**不重复登记**(与 [SpaceManager.changeLocation] 同一个口径:名字就是空间的标识),
   * 名称为空白或已有同名时返回 false —— 调用方据此**不关页面**,否则用户把名字打错成已存在的名字时
   * 只会看到「点完成什么都没发生」。
   */
  fun addSpace(context: Context, name: String, description: String): Boolean {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return false
    if (spaces.any { it.name == trimmed }) return false
    spaces.add(Space(id = SpaceStore.newId(), name = trimmed, description = description.trim()))
    persistSpaces(context)
    return true
  }

  /** 从清单里删一个空间并落盘(**不动当前地点**,见 [SpaceManager.remove])。 */
  fun deleteSpace(context: Context, space: Space) {
    if (spaces.removeAll { it.id == space.id }) persistSpaces(context)
  }

  /** 改某个空间的随行人数(负数夹到零,与 [SpaceManager.updateFollowers] 一致)。 */
  fun changeSpaceFollowers(context: Context, space: Space, delta: Int) {
    val index = spaces.indexOfFirst { it.id == space.id }
    if (index < 0) return
    val next = (spaces[index].followers + delta).coerceAtLeast(0)
    if (next == spaces[index].followers) return
    spaces[index] = spaces[index].copy(followers = next)
    persistSpaces(context)
  }

  /**
   * 把某个空间设为当前地点。
   *
   * 地点**只写 [WorldStore]**(与聊天里的世界状态同一个 key):写两份必然打架 ——
   * 这里若另存一份,下一轮 `ensureWorld` 读回来的还是旧地点,顶栏与注入都看不见这次改动。
   * 当前会话正开着这个角色时,再把内存里那份一起搬过去,免得下一次注入还是旧地点。
   */
  fun setCurrentSpace(context: Context, space: Space) {
    val friendId = spaceManagerFriendId ?: return
    val appContext = context.applicationContext
    currentSpaceName = space.name
    // 会话正开着这个角色时以**内存里那份**为底:它可能比磁盘新(时间刷新会推进 hp / hunger)
    val sameFriend = worldFriendId == friendId
    val base = if (sameFriend) world ?: WorldStore.load(appContext, friendId, System.currentTimeMillis())
    else WorldStore.load(appContext, friendId, System.currentTimeMillis())
    val moved = base.at(space.name)
    WorldStore.save(appContext, friendId, moved)
    if (sameFriend) {
      world = moved.withTime(clockAuthority.snapshot())
      spaceManager.changeLocation(space.name)
    }
  }

  /**
   * 把空间清单写盘,并让**同一个角色**的聊天侧那份 [SpaceManager] 立刻跟上。
   *
   * 不同步的话,`worldForModel` 注入的拓扑还是打开管理器之前的那一份 —— 加完空间立刻发消息,
   * 模型看不到这个空间。
   */
  private fun persistSpaces(context: Context) {
    val friendId = spaceManagerFriendId ?: return
    SpaceStore.save(context.applicationContext, friendId, spaces)
    if (worldFriendId == friendId) {
      spaceManager = SpaceManager(spaces.toList(), currentSpaceName)
    }
  }

  /**
   * 保存角色身份(名称 / 性格 / 身份)。
   *
   * 通讯录与所有用到这个角色的会话一起改:会话里各存了一份对方信息,不同步的话
   * 聊天页标题、聊天信息页的名片以及下一轮请求体里的角色设定都还是旧的。
   */
  fun saveCharacter(
    context: Context,
    original: User,
    name: String,
    personality: String?,
    role: String?
  ) {
    // copy 只改这三项,唯一 ID / 模式 / 世界侧设定等其它字段原样保留
    updateCharacter(context, original) { it.copy(name = name, personality = personality, role = role) }
  }

  /**
   * 保存世界观四项(角色代入专属,**只本地保存**)。
   *
   * 四项全空的 [Worldview] 存成 null:老数据与「没填过」是同一种状态,不落一份空壳。
   */
  fun saveCharacterWorldview(context: Context, original: User, worldview: Worldview) {
    updateCharacter(context, original) { it.copy(worldview = worldview.takeIf { !worldview.isEmpty }) }
  }

  /** 保存背景(角色代入专属,只本地保存);清空后存 null。 */
  fun saveCharacterBackground(context: Context, original: User, background: String) {
    updateCharacter(context, original) { it.copy(background = background.trim().ifEmpty { null }) }
  }

  /**
   * 保存基准时间(角色信息页的时间管理器)。
   *
   * 改的是**已存在角色**:用 [BaseTime.mergeInto] 只换时间四项,地点 / 天气 / 倍率 / 暂停 /
   * 待注入的导演补丁全部留着(直接拿 [BaseTime.parse] 的结果整份覆盖会把它们静默抹掉),
   * 事务与快照也不动 —— 以前的时间记录还能回滚。
   * 解析在界面里就拦下了(看不懂时「完成」不可点);这里再兜一次,看不懂就什么都不写。
   */
  fun saveBaseTime(context: Context, friendId: String, text: String) {
    // 走统一入口:解析不过就什么都不写(与以前同一套纪律),改成了就只写账本
    // —— 基准时间是「开局时刻」,不拖当前虚拟时钟(它可能属于另一个会话)。
    unifiedTime(context.applicationContext, friendId).setBaseTime(text)
  }

  /**
   * 改一个角色的记录:通讯录里那一条 + 所有会话里存的对方快照一起换成 [transform] 的结果。
   *
   * 角色信息页的每个子页(身份 / 世界观 / 背景)都走这里,免得三处各写一遍同步逻辑;
   * 只改字段,不碰唯一 ID、扮演模式与聊天记录。
   */
  private fun updateCharacter(context: Context, original: User, transform: (User) -> User) {
    val appContext = context.applicationContext
    val updated = transform(original)
    val index = contacts.indexOfFirst { it.id == original.id }
    if (index >= 0) {
      contacts[index] = updated
      FriendsStore.save(appContext, contacts)
    }
    var touched = false
    chats.forEach { chat ->
      if (chat.friend.id == original.id) {
        chat.friend = updated
        touched = true
      }
    }
    if (touched) saveChats(appContext)
  }

  /**
   * 保存新角色:分配唯一 ID + 写盘 + 插到通讯录最前面。
   *
   * [baseTime] 非空表示给这个角色写一份初始时钟账本(程序设定的开局时刻),创建角色页的
   * 时间管理器与 [saveBaseTime] 共用这一层([BaseTime.seedLedger])。不传时账本从出厂默认值开始。
   * 它不是一次导演事务,所以账本里没有事务与快照 —— 从空日志开始。
   */
  fun addFriend(context: Context, friend: User, baseTime: ClockState? = null) {
    // 唯一 ID 在创建这一刻按顺序发下来,和昵称 / 创建时间 / 签名都无关;之后再改名、
    // 换签名、换头像都不会变(删掉再添加算一个新角色,会拿新号)
    val stored = if (friend.uid != null) friend
    else friend.copy(uid = UidStore.nextUid(context.applicationContext))
    contacts.add(0, stored)
    FriendsStore.save(context.applicationContext, contacts)
    if (baseTime != null) {
      unifiedTime(context.applicationContext, stored.id).seedBaseTime(baseTime)
    }
  }

  fun startChat(chat: Chat) {
    selectedMsgs.clear()
    currentChat = chat
    openModule = Module.Chat
  }

  /** 从联系人名片进入聊天;没有会话时新建一个空的。 */
  fun startChatWith(context: Context, user: User) {
    val chat = chats.firstOrNull { it.friend.id == user.id }
    if (chat != null) {
      startChat(chat)
    } else {
      val created = Chat(user, mutableStateListOf())
      // 首轮的系统输出(角色卡背景)在这里落地:只有会话第一次建起来时才有,
      // 之后再进这个聊天不会重复插一条
      created.msgs.addAll(openingMsgs(user))
      chats.add(created)
      saveChats(context)
      startChat(created)
    }
  }

  /**
   * 新会话开张时要先落的那几条**系统输出**。
   *
   * 目前只有一项:角色卡的「背景」——它是这个角色的开场,摆在对话最上面,居中显示。
   * 只在会话第一次建起来时调用一次,所以它**只出现在第 1 轮**;之后改背景也不会补插
   * (那是角色卡的静态设定,已经进了每一轮的 system,见 [ChatService.characterCard])。
   *
   * 它不是「谁说的话」的第三种可能:除了显示方式,它和一条普通用户消息没有区别 ——
   * 参与轮次分组、会被记忆总结吸收、能被删掉,也一样会在后续轮次里被「报文只带最近一轮」
   * 的淘汰规则刷掉。所以 [Msg.from] 用的是 [User.Me],只在 [Msg.system] 上做标记。
   *
   * 本体代入没有背景这一项([CharacterModule.BACKGROUND]),自然什么都不插。
   */
  private fun openingMsgs(user: User): List<Msg> {
    if (!user.roleplayMode.has(CharacterModule.BACKGROUND)) return emptyList()
    val background = user.background?.trim().orEmpty()
    if (background.isEmpty()) return emptyList()
    return listOf(Msg(User.Me, background, system = true).apply { read = true })
  }

  fun endChat() {
    selectedMsgs.clear()
    backProgress = 0f
    openModule = null
  }

  /**
   * 按对象身份清理:退出动画结束的瞬间若用户已重新进入同一会话,不能误清。
   *
   * 聊天页的退出动画跑完才走到这里。这期间用户完全可能又点开同一个会话——
   * 不加身份判断的话,那次点击打开的新页面会被上一轮的收尾动作一起关掉。
   */
  fun clearCurrentChatIf(target: Chat) {
    if (currentChat === target) currentChat = null
  }

  /** 进入多选并只选中这一条(长按菜单里的「多选」)。 */
  fun selectOnly(msg: Msg) {
    selectedMsgs.clear()
    selectedMsgs.add(msg)
  }

  /** 切换某条消息的勾选状态(按对象身份,内容相同的两条互不影响)。 */
  fun toggleSelect(msg: Msg) {
    val index = selectedMsgs.indexOfFirst { it === msg }
    if (index >= 0) selectedMsgs.removeAt(index) else selectedMsgs.add(msg)
  }

  /** 取消勾选,回到普通聊天界面。 */
  fun clearSelection() {
    selectedMsgs.clear()
  }

  /** 全选 / 取消全选(多选顶栏用):已经在全选状态就清空,否则把整个会话都勾上。 */
  fun toggleSelectAll(chat: Chat) {
    if (selectedMsgs.size == chat.msgs.size) {
      selectedMsgs.clear()
    } else {
      selectedMsgs.clear()
      selectedMsgs.addAll(chat.msgs)
    }
  }

  fun openChatInfo(chat: Chat) {
    chatInfoChat = chat
  }

  fun closeChatInfo() {
    chatInfoChat = null
    // 角色信息页(及其子页)是聊天信息页的下层,父页关了它也得收起来
    closeCharacterInfo()
  }

  /** 删除好友:通讯录和会话一起清掉。 */
  fun deleteFriend(context: Context, user: User) {
    val appContext = context.applicationContext
    // 先取消该好友的所有在途请求,避免删除后继续提交状态或回复。
    deliveries.values.filter { it.first.friend.id == user.id }.toList()
      .forEach { it.second.cancel() }
    contacts.removeAll { it.id == user.id }
    FriendsStore.save(appContext, contacts)
    chats.removeAll { it.friend.id == user.id }
    saveChats(appContext)
    // 记忆跟着角色走:角色没了,它的即时记忆也不该以孤儿条目的形式留在盘上
    MemoryStore.remove(appContext, user.id)
    // 新库(memory.db)里的微总结 / 大总结 / 滚动状态同样清掉 —— 它也是「跟着角色走」的数据。
    // 走仓库自己的后台作用域:用户删完角色可能立刻退出页面,这种清理不该被取消。
    MemoryRepository.clearAsync(appContext, user.id)
    summaryRoundPending.remove(user.id)
    // 时钟账本同理:删了角色就把它的时段状态与事务日志一起清掉
    // 时钟账本同样按角色存:删角色时一起清,走同一个落盘口
    clockPersistence(appContext).remove(user.id)
    // P0 —— 程序时钟的现实时间基准也跟着角色走
    ProgramClock.remove(appContext, user.id)
    // 物品目录也不会自己消失:不删的话这些条目会在备份里变成看不了也删不掉的孤儿
    ItemStore.remove(appContext, user.id)
    // 空间拓扑同样按角色存,一起清掉
    SpaceStore.remove(appContext, user.id)
    // 世界状态(地点 / 生命 / 饥饿)与「强制跳过」的水位也按角色存,一起清掉
    WorldStore.remove(appContext, user.id)
    com.reimei.intersect.data.world.TurnPipeline.create(appContext).remove(user.id)
    SummarySkipStore.clear(appContext, user.id)
    // 前置模型的上次分析水位也是「跟着角色走」的内存状态:留着它,下一个同 id 角色会继承旧水位
    preModelRound.remove(user.id)
    if (worldFriendId == user.id) {
      world = null
      worldFriendId = null
    }
    // 调试记录跟着角色走:角色没了,它的三张表(请求 / 管理事件 / 记忆写入)一起清掉,
    // 否则切换角色后还能在 Inspector 里翻到已经删掉的角色留下的聊天原文。
    // 这一步不受调试模式影响:清理动作必须在总闸关着时也照做。
    viewModelScope.launch(Dispatchers.IO) { Inspector.clearFriend(user.id) }
    if (inspectorFriendId == user.id) closeInspector()
    if (currentChat?.friend?.id == user.id) {
      backProgress = 0f
      openModule = null
      currentChat = null
    }
    chatInfoChat = null
    closeCharacterInfo()
  }

  fun onBackProgress(progress: Float) {
    backProgress = progress
  }

  fun cancelBack() {
    backProgress = 0f
  }

  /** 发一条文字消息并等对方的回复。发出去立刻写盘,重启后还在。 */
  fun send(context: Context, chat: Chat, text: String) {
    val content = text.trim()
    if (content.isEmpty()) return
    // 正在固化记忆:输入框已经禁用,这里再兜一层(输入法的回车也可能绕过按钮禁用)
    if (summaryState is SummaryState.Loading) return
    val appContext = context.applicationContext
    // 模块 3.2 前置拦截:导演控制台的尖括号指令(`<#30>` / `<*废弃医院>` ...)。
    // 命中就地执行 + 插一条 System 通知,不进网络、不花 token。
    val command = DirectorConsole.parse(content)
    if (command != null) {
      runConsoleCommand(appContext, chat, command)
      return
    }
    // 导演时间指令(`/time ...`):这是 T5.1 的入口,直接改时钟、不走网络。
    // 没挂 DevMode 门禁:时间推进是正常玩法能力之一,不是开发者工具。
    if (content.startsWith(DirectorParser.CMD_PREFIX)) {
      runDirectorTime(appContext, chat, content)
      return
    }
    // 模块 4.2:这一条发出去就是第 N 轮,N 是 20 的倍数时先把记忆固化掉再放行。
    // 用「已完成轮数 + 1」(=[MemoryPipeline.isBlockingRound])而不是已完成轮数:此刻用户
    // 这条消息还没落地,不算进 msgs,不 +1 的话 20 的倍数永远差一轮(永远轮不到触发)。
    if (MemoryPipeline.isBlockingRound(summaryRounds(chat).size) && apiKeyOf(chat) != null) {
      deliverAfterBlockingSummary(appContext, chat, content)
      return
    }
    deliver(appContext, chat, content)
  }

  /** [send] 的主体:落地用户消息 → 构造请求 → 落地回复。导演指令与阻塞总结不走这里。 */
  private fun deliver(appContext: Context, chat: Chat, content: String) {
    // P0 —— 按现实时间速率计时:发请求前先把现实里走过的时间补进剧情时钟(暂停 / 在等回复时不推)
    tickProgramClock(appContext, chat)
    // Self-insert 会话:时间管理器给每轮对话注入本地时间(精确到分钟)
    val injectTime = chat.friend.roleplayMode == RoleplayMode.SELF_INSERT
    val asked = Msg(User.Me, content, time = if (injectTime) TimeManager.nowDateTime() else null)
      .apply { read = true }
    chat.msgs.add(asked)
    saveChats(appContext)
    replyError = null
    // 请求在发出去的那一刻就把历史定下来:回复到的时候会话里可能已经多了别的消息
    val history = chat.msgs.toList()
    // 请求上下文在发出去的这一刻定下来:回来时可能已经换过 KEY 或切过会话
    val apiKey = apiKeyOf(chat)
    // 本体代入没有可管理的世界(见 [hasWorld]):物品 / 空间 / 剧情时钟 / 前置世界状态
    // 这一整条链路本轮都不参与 —— 时间就是系统(网络授时)时间,由 [SceneTime] 直接输出
    val withWorld = hasWorld(chat.friend)
    // 物品管理器:把这个会话对方名下的物品交给请求层,用户消息提到名称就注入名称与简介
    // (本体代入没有物品管理器,一件都不读)
    val items = if (withWorld) ItemStore.load(appContext, chat.friend.id) else emptyList()
    // 深度思考开关:与历史一样,在发出去的这一刻定下来(回来时可能已经切过了)
    val thinking = chat.thinking
    val stream = com.reimei.intersect.data.StreamingSetting.enabled && chat.friend.roleplayMode == RoleplayMode.AVATAR_BASED
    val turnId = java.util.UUID.randomUUID().toString()
    val preApiKey = preModelApiKey(chat)
    val preMode = PreModelConfig.mode
    // 时间子系统:轮次类型由这里(编排层)在构造请求时确定,不交给模型。
    // 普通轮只带稳定规则块(进 system);刚生成过新总结的这一轮算总结轮(时钟推进时段、
    // 吸收 pending 导演补丁,但**不再**往报文里塞一条总结消息);时钟里有 pending 导演补丁
    // 则改走导演事件轮(导演面板的 `<旧变更新>` 就在这一轮注入)。
    val atRound = MemoryRounds.group(history.filterNot { it.system }).size
    replyingCount++
    val deliveryJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
      try {
        deliveryMutex.withLock {
        if (chat.msgs.none { it === asked } || chats.none { it === chat }) return@withLock
        // 状态快照的两个数据源都在 memory.db 里(room 自己切线程,这里只等结果):
        // 元信息取 rolling_meta(没有行时用设置页那份播种),记忆取最新大总结 + 最近 3 条微总结。
        // 读库失败不让这一轮发不出去:降级成「没有记忆 + 设置页的元信息」照常请求。
        val repository = MemoryRepository.get(appContext)
        val liveMeta = MetaInfoStore.load(appContext, chat.friend.id)
        val baseMeta = runCatching { repository.loadMeta(chat.friend.id, liveMeta) }.getOrDefault(liveMeta)
        // 套时钟:本体代入用真实时间 / 角色代入用剧情时钟或手填值
        var metaInfo = SceneTime.applyTo(baseMeta, chat.friend.roleplayMode)
        val snapshot = runCatching { repository.loadSnapshot(chat.friend.id) }.getOrNull()
        // P1 动态记忆:用本轮输入去向量库捞相关的旧总结,单独成一条消息(见 ChatService)。
        // 全程兜底 —— 检索失败只是「这一轮没有动态记忆」,绝不影响发消息;
        // 与固定状态快照重复的正文不再重复注入(剔除)。
        val dynamicMemories: List<String> = if (content.isBlank()) emptyList() else runCatching {
          kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.reimei.intersect.search.EmbeddingEngine.init(appContext)
            com.reimei.intersect.search.DynamicMemoryRecall.recall(
              context = appContext,
              query = content,
              friendId = chat.friend.id,
              currentRound = atRound,
              excludeTexts = buildSet {
                snapshot?.nodeSummary?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                snapshot?.microSummaries?.forEach { text ->
                  text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
              },
            ).texts
          }
        }.getOrElse { emptyList() }
        // 用这个会话关联的 API KEY:模型、地址、KEY 都跟着它走;角色设定取自会话的对方
        // 世界状态(模块 2.3):节流后的身体/地点/物品/天气,已保证不含阿拉伯数字
        val pipeline = turnPipeline ?: com.reimei.intersect.data.world.TurnPipeline.create(appContext).also { turnPipeline = it }
        val friendId = chat.friend.id
        val currentWorld = refreshWorld(appContext, chat)
        // 损坏的前置状态不能阻断主模型,也不能以空状态覆盖损坏的数据。
        // 前置状态 / 剧情账本 / 世界状态是角色代入的三份落盘状态:本体代入一份都不读
        // (空账本与出厂世界只用于让下面的局部变量有值,永远不会被写回或注入)
        val turnBaseline = if (!withWorld) null else try { pipeline.load(friendId) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
          catch (e: Exception) { BugLog.log("前置模型", e); null }
        val clockBaseline = if (withWorld) clockPersistence(appContext).load(friendId)
          else com.reimei.intersect.data.time.ClockLedger()
        // P0 —— 角色代入的时间读剧情时钟(精确到分钟 + 带符号纪年),不再回落到手填值
        if (withWorld) {
          metaInfo = SceneTime.applyTo(
            metaInfo,
            chat.friend.roleplayMode,
            fiction = SceneTime.LedgerFictionClock(clockBaseline.state),
          )
        }
        val worldBaseline = if (withWorld) WorldStore.load(appContext, friendId, System.currentTimeMillis()) else currentWorld
        var turnState = (turnBaseline ?: com.reimei.intersect.data.world.TurnState()).let { it.copy(location = currentWorld.location, hp = currentWorld.hp, tags = baseMeta.buffs.toSet(), affinity = it.affinity + (friendId to baseMeta.favorability)) }
        var pendingTurn: com.reimei.intersect.data.world.TurnState? = null
        var pendingElapsed = 0
        var previewClockLedger = clockBaseline
        // 前置模型算的是「世界这一回合做了什么」(地点 / 任务 / 身体 / 好感增量):本体代入没有世界
        val shouldRunPre = withWorld && PreModelTrigger.shouldRun(preMode, PreModelConfig.intervalRounds, atRound, preModelRound[friendId], preApiKey != null)
        if (shouldRunPre && turnBaseline != null) {
          try {
            check(preApiKey != null) { "未配置前置模型 API KEY" }
            val known = SpaceStore.load(appContext, friendId).map { it.name }
            val prompt = PreModelEngine.turnPrompt(metaInfo.block(), turnState, known, content, ChatService.characterCard(chat.friend))
            val raw = ChatService.askTurn(preApiKey!!, friendId, prompt) { result, cancelled, elapsed ->
              runCatching {
                val call = UsagePlan.preModel(preApiKey, friendId, UsageCharacters.uidOf(appContext, friendId), com.reimei.intersect.data.DevApiClient.usageOf(result), elapsed)
                if (result is com.reimei.intersect.data.DevApiResult.Ok) UsageLog.record(appContext, call)
                else if (call.usage != null) UsageLog.record(appContext, call.copy(status = com.reimei.intersect.data.UsageStatus.ERROR))
                else com.reimei.intersect.data.UsageUnmetered.record(appContext, call.copy(status = com.reimei.intersect.data.UsageStatus.ERROR),
                  if (cancelled) com.reimei.intersect.data.pricing.MeteringStatus.CANCELLED else com.reimei.intersect.data.pricing.MeteringStatus.REQUEST_FAILED)
              }
            }
            if (chat.msgs.none { it === asked } || chats.none { it === chat }) return@launch
            val parsed = com.reimei.intersect.data.world.TurnPipeline.parse(raw.text.ifBlank { "{}" })
            if (parsed is com.reimei.intersect.data.world.TurnParseResult.Invalid) error("前置模型解析失败: ${parsed.reason}")
            val currentClock = clockPersistence(appContext).load(friendId).state
            check(clockPersistence(appContext).load(friendId) == clockBaseline && worldFriendId == friendId && world == currentWorld && WorldStore.load(appContext, friendId, System.currentTimeMillis()) == worldBaseline) { "前置分析期间状态已变化" }
            val worldMinute = currentClock.dateAnchor.toLong() * 1440L + currentClock.exactTime
            val proposal = (parsed as com.reimei.intersect.data.world.TurnParseResult.Valid).proposal
            require((proposal.addTags + proposal.removeTags).all { it in MetaInfo.BUFF_VOCAB }) { "标签不在词表中" }
            // Tasks run concurrently: finishing/skipping selected tasks consumes the longest remaining duration.
            val alreadyElapsed = turnState.lastWorldMinute?.let { (worldMinute - it).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt() } ?: 0
            val requiredMinutes = turnState.tasks.filter { it.id in proposal.complete || it.id in proposal.skip }
              .maxOfOrNull { (it.remainingMinutes - alreadyElapsed).coerceAtLeast(0) } ?: 0
            // 用与正式写入相同的指令在内存账本预演,包括倍率、跨日和导演补丁。
            val previewSession = ClockSession(clockBaseline)
            val advanceMinutes = if (requiredMinutes == 0) 0 else {
              kotlin.math.ceil(requiredMinutes / currentClock.rate).also {
                require(it.isFinite() && it <= Int.MAX_VALUE) { "任务耗时超出时钟范围" }
              }.toInt().coerceAtLeast(1)
            }
            if (advanceMinutes > 0) {
              check(previewSession.applyCommand(com.reimei.intersect.data.time.DirectorCommand.Advance(advanceMinutes), atRound = atRound).applied) { "无法预演时钟推进" }
            }
            val previewState = previewSession.state
            val previewMinute = previewState.dateAnchor.toLong() * 1440L + previewState.exactTime
            val elapsed = (previewMinute - worldMinute).also { require(it >= requiredMinutes && it <= Int.MAX_VALUE) { "时钟推进量不匹配任务耗时" } }.toInt()
            when (val applied = pipeline.settle(friendId, turnId, parsed, 0, known.toSet(), currentWorld, worldMinute, baseMeta.favorability, baseMeta.buffs.toSet(), preview = true)) {
              is com.reimei.intersect.data.world.TurnApplyResult.Applied -> {
                val existingIds = turnBaseline.tasks.map { it.id }.toSet()
                turnState = applied.state.copy(
                  tasks = applied.state.tasks.map { task ->
                    if (task.id in existingIds && task.status == com.reimei.intersect.data.world.TurnTaskStatus.ACTIVE)
                      task.copy(remainingMinutes = (task.remainingMinutes - elapsed).coerceAtLeast(0)) else task
                  },
                  lastWorldMinute = maxOf(turnBaseline.lastWorldMinute ?: worldMinute, worldMinute + elapsed),
                )
                pendingTurn = turnState
                pendingElapsed = advanceMinutes
                previewClockLedger = previewSession.ledger()
                val favor = turnState.affinity[friendId] ?: baseMeta.favorability
                metaInfo = metaInfo.copy(favorability = favor, buffs = turnState.tags.sorted())
              }
              is com.reimei.intersect.data.world.TurnApplyResult.Duplicate -> turnState = applied.state
              is com.reimei.intersect.data.world.TurnApplyResult.Rejected -> error("前置模型结算失败: ${applied.reason}")
            }
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            BugLog.log("前置模型", e)
            // 前置分析失败不阻断主模型;尽量使用已有权威状态继续。
            turnState = runCatching { pipeline.load(friendId) }.getOrDefault(turnState)
          }
        }
        if (withWorld) {
          // P0 —— 预演过的时钟(前置模型推进)才算最终时间;没预演时用盘上最新账本
          val clockNow = if (pendingTurn != null) previewClockLedger.state
            else clockPersistence(appContext).load(friendId).state
          metaInfo = SceneTime.applyTo(
            metaInfo,
            chat.friend.roleplayMode,
            fiction = SceneTime.LedgerFictionClock(clockNow),
          )
        } else {
          metaInfo = SceneTime.applyTo(metaInfo, chat.friend.roleplayMode)
        }
        val previewWorld = pendingTurn?.let {
          val weather = com.reimei.intersect.data.world.WeatherRotation.at(
            WEATHER_CONFIG,
            com.reimei.intersect.data.world.WeatherAnchor(-4_000_000_000_000L, friendId.hashCode().toLong()),
            previewClockLedger.state.let { clock -> clock.dateAnchor.toLong() * 1440L + clock.exactTime },
          ).weather
          restate(currentWorld.at(it.location), hp = it.hp, hunger = currentWorld.hunger)
            .copy(timeState = currentWorld.timeState.withWeather(weather))
        }
        // 世界状态块只有角色代入有(本体代入既没有地点、身体、随行,也没有物品目录)
        val worldText = if (!withWorld) null else listOfNotNull(runCatching {
          if (previewWorld != null) ContextInjector.inject(previewWorld, items, spaceManager.topology()) else worldForModel(appContext, chat)
        }.getOrNull(), PreModelEngine.turnStateText(turnState)).joinToString("\n\n")
        // 时间注入计划:本体代入没有剧情时钟可读,只留稳定的规则块(时间本身已由
        // [SceneTime] 按系统时钟写进状态快照),所以不加载账本、也不产生任何时间事实
        val finalTimePlan = if (!withWorld) TimeRounds.plan(event = TimeRounds.RoundEvent.NONE)
          else chatTimePlan(ClockSession(if (pendingTurn != null) previewClockLedger else clockPersistence(appContext).load(friendId)), summaryRoundPending.contains(friendId), atRound)
        val summaryRound = finalTimePlan.roundType == RoundType.SUMMARY
        val directorEventRound = finalTimePlan.roundType == RoundType.DIRECTOR_EVENT && finalTimePlan.hasTimeFact()
        var partialText = ""
        when (val result = ChatService.reply(apiKey, chat.friend, history, items, snapshot, finalTimePlan, metaInfo, worldText, thinking, stream, onNetworkCall = { response, cancelled, usage, elapsed ->
          runCatching {
            val success = response is com.reimei.intersect.data.DevApiResult.Ok && !cancelled
            val base = UsagePlan.chat(apiKey, chat.friend.id, chat.friend.uid, usage, elapsed, stream)
            val call = if (success) base else base.copy(status = com.reimei.intersect.data.UsageStatus.ERROR)
            if (success || usage != null) UsageLog.record(appContext, call)
            else com.reimei.intersect.data.UsageUnmetered.record(appContext, call, if (cancelled) com.reimei.intersect.data.pricing.MeteringStatus.CANCELLED else com.reimei.intersect.data.pricing.MeteringStatus.REQUEST_FAILED, if (cancelled) "请求已取消" else "请求失败")
          }
        }, dynamic = dynamicMemories) { text, thought ->
          withContext(Dispatchers.Main) {
            if (chat.msgs.any { it === asked } && chats.any { it === chat }) {
              partialText += text
              // 思考内容及未完成句子无法安全判断,不在流式阶段展示。
              val safeText = OutputGuard.safeStreamPrefix(partialText)
              streamingAnchor = asked
              chat.streamingMessage = safeText.takeIf { it.isNotBlank() }?.let { Msg(chat.friend, it) }
            }
          }
        }) {

          is ChatReply.Ok -> {
            // 这一轮提问还在对话里,回复才算数:等待期间用户可能已经删掉或回滚掉了它
            // (回滚的承诺是「回到那条之前」,把回复接到截断后的尾巴上就违背了这个承诺)
            if (chat.msgs.none { it === asked } || chats.none { it === chat }) return@launch
            // T6.2 / T6.3 后处理:模型自报时间就删掉那一句,复述系统标签就把标签洗掉。
            // 洗完之后一个字不剩 ⇒ 这条回复整个都是违规内容,丢弃并把原因告诉用户
            // (不重发请求:本工程的网络层不重试)。
            val guarded = OutputGuard.sanitize(result.text)
            if (guarded.hits.isNotEmpty()) {
              TimeLogs.log(
                category = com.reimei.intersect.data.time.TimeLogCategory.INJECT,
                message = "回复后处理:移除 ${guarded.hits.size} 处违规",
                context = mapOf(
                  "friend" to chat.friend.id,
                  "findings" to guarded.hits.joinToString(",") { it.finding.name },
                ),
              )
            }
            if (guarded.text.isBlank()) {
              replyError = "这条回复只包含报时或系统标签,已按时间规则移除"
              return@launch
            }
            // 先确认时钟写入成功,再提交预计算状态;主模型失败或回复被丢弃时不提交。
            pendingTurn?.let { pending ->
              try {
                val latestLiveMeta = MetaInfoStore.load(appContext, friendId)
                val latestMeta = repository.loadMeta(friendId, latestLiveMeta)
                if (chat.msgs.none { it === asked } || chats.none { it === chat }) return@launch
                if (turnBaseline == null || currentChat !== chat || worldFriendId != friendId || world != currentWorld ||
                  WorldStore.load(appContext, friendId, System.currentTimeMillis()) != worldBaseline ||
                  clockPersistence(appContext).load(friendId) != clockBaseline ||
                  latestLiveMeta != liveMeta || latestMeta != baseMeta || pipeline.load(friendId) != turnBaseline) {
                  error("状态已变化,无法提交预览")
                } else {
                  val timeOk = pendingElapsed == 0 || unifiedTime(appContext, friendId)
                    .advanceMinutes(pendingElapsed, atRound, TimeWriteSource.PRE_MODEL).applied
                  if (!timeOk) {
                    error("时钟推进失败,无法提交预览")
                  } else if (!pipeline.commitPreview(friendId, turnBaseline, pending)) {
                    error("状态提交失败,时钟可能已推进")
                  } else {
                    val favor = pending.affinity[friendId] ?: baseMeta.favorability
                    repository.applyTurnMeta(friendId, favor, pending.tags, seed = latestMeta)
                    preModelRound[friendId] = atRound
                    // 元信息写库可能挂起;回来后不能碰已切换的共享世界。
                    if (currentChat === chat && worldFriendId == friendId && world == currentWorld) {
                      val authoritative = refreshWorld(appContext, chat)
                      if (pending.location.isNotBlank()) spaceManager.changeLocation(pending.location)
                      world = restate(authoritative.at(pending.location), hp = pending.hp, hunger = authoritative.hunger)
                      persistWorld(appContext, chat)
                    } else {
                      error("元信息提交期间世界已变化,无法写入世界状态")
                    }
                  }
                }
              } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (e: Exception) {
                BugLog.log("前置模型", e)
                replyError = "预览提交失败,回复已丢弃;部分状态可能已保存:${e.message.orEmpty()}"
                return@launch
              }
            }
            if (chat.msgs.none { it === asked } || chats.none { it === chat }) return@launch
            // 记忆索引:这一轮「用户一句 + AI 一句」只记一份,挂在回复上。
            // 角色号跟着角色记录走(intersect 固定 0),我是固定 1;
            // 时间是这条记忆马上就要写进设备的秒级时间,所以现在就取
            val memory = MemoryStamp(
              characterUid = characterUidOf(appContext, chat),
              userUid = UidStore.ME_UID,
              storedAt = System.currentTimeMillis() / 1000L,
            )
            chat.streamingMessage = null
            chat.msgs.add(
              Msg(
                chat.friend,
                guarded.text,
                time = if (injectTime) TimeManager.nowDateTime() else null,
                memory = memory,
                // 思考过程:只在界面上折起来展示,不进请求体也不进记忆总结
                thinking = result.thinking.takeIf { it.isNotBlank() },
              ).apply { read = true }
            )
            saveChats(appContext)
            // 记忆流水线:轮数攒够 20 的倍数就在后台跑一次总结(独立请求,不阻塞这条回复)。
            // 旧 MemoryStore 不再写入 —— 新的 memory.db 是唯一写入方。
            // 分组口径必须与阻塞链路一致(跳过导演通知那类 system 消息),否则两套轮次编号会错位。
            val rounds = summaryRounds(chat)
            // 调试记录:把这一轮的记忆索引挂到本轮请求上(调试模式关着时内部直接跳过)。
            // requestId 由网络层带回,拿不到就说明调试记录没开,不写。
            val requestId = result.requestId
            if (requestId.isNotEmpty()) {
              withContext(Dispatchers.IO) {
                Inspector.recordMemoryWrite(
                  friendId = chat.friend.id,
                  requestId = requestId,
                  text = "第 ${rounds.size} 轮 · ${guarded.text.take(40)}",
                  characterUid = memory.characterUid,
                  userUid = memory.userUid,
                )
              }
            }
            summarizeMemory(appContext, chat, rounds)
            // 回合前置分析已在主模型请求前完成。
            // 总结轮成功发出去:推进 last_summary_period 并消费掉 pending 导演补丁
            // (T1.6 消费规则:补丁只被下一次总结吸收一次),账本落盘。
            // 这两步是程序基线写,同样走统一入口 —— 它们不改时间,虚拟时钟不会被拖走。
            if (summaryRound) {
              unifiedTime(appContext, chat.friend.id).markSummary(atRound = atRound)
              // 这一轮的新总结已经随快照发出去了,标记消费掉,下一轮回到普通轮
              summaryRoundPending.remove(chat.friend.id)
            } else if (directorEventRound) {
              // 导演面板的场景变更已经随这一轮注入过了:清掉变更明细(补丁本身留着等总结吸收),
              // 所以 `<旧变更新>` 只出现一次。请求失败时不清,下一轮还能再带上。
              unifiedTime(appContext, chat.friend.id).consumeSceneChanges(atRound = atRound)
            }
          }
          // 失败不写进聊天记录:原因属于这一轮请求的状态,不是谁说过的话
          is ChatReply.Fail -> replyError = result.message
        }
        }
      } finally {
        if (streamingAnchor === asked) {
          chat.streamingMessage = null
          streamingAnchor = null
        }
        deliveries.remove(asked)
        replyingCount--
      }
    }
    deliveries[asked] = chat to deliveryJob
    deliveryJob.start()
  }

  /** 清掉上一次请求的失败提示(用户重新发一条时也会自动清)。 */
  fun clearReplyError() {
    replyError = null
  }

  /** 清掉导演 / 时钟的提示行(点一下「知道了」)。 */
  fun clearClockNotice() {
    clockNotice = null
  }

  /**
   * 这一轮的注入计划(**编排层**的工作,不交给模型)。
   *
   * 优先级与 [TimeRounds.of] 一致:刚有新的微总结 ⇒ 总结轮;否则时钟里有 pending 导演补丁
   * ⇒ 导演事件轮;都没有 ⇒ 普通轮(只带稳定规则块)。
   *
   * 总结轮**不再带总结块与段落元数据**:记忆只走状态快照(见 [ChatService.snapshotBlock]),
   * 旧版「记忆总结块直接充当时间总结块」的特殊报文形态已废弃。轮次类型留下来只用于时钟记账
   * (`last_summary_period` 推进 + pending 导演补丁的消费时机)。
   */
  private fun chatTimePlan(
    session: ClockSession,
    summaryReady: Boolean,
    atRound: Int,
  ): InjectionPlan {
    val clock = session.state
    val event = TimeRounds.of(
      summaryReady = summaryReady,
      directorPatchPending = clock.pendingDirectorPatch != null,
    )
    return TimeRounds.plan(
      event = event,
      directorPatch = clock.pendingDirectorPatch,
      atRound = atRound,
    )
  }

  /**
   * T5.1–T5.5 导演时间指令入口:解析 → 执行 → 快照/事务日志 → 落盘,并把回显交给状态行。
   *
   * 不传网络、不碰 AI 输出:时钟只能由统一入口([UnifiedTimeAuthority])改。低置信说法一律
   * 不动时钟(T5.2)。执行成功后虚拟时钟会被同一个入口按同样的增量推走,两套时间不分叉。
   */
  fun runDirectorTime(context: Context, chat: Chat, text: String): String {
    // 本体代入没有剧情时钟(见 [hasWorld]):拨不动任何时间 —— 它的时间就是系统(网络授时)时间
    if (!hasWorld(chat.friend)) {
      val echo = "本体代入用的是系统时间,没有剧情时钟可以改:这条指令不生效"
      replyError = null
      clockNotice = echo
      return echo
    }
    val atRound = MemoryRounds.group(chat.msgs.filterNot { it.system }).size
    val result = unifiedTime(context.applicationContext, chat.friend.id).command(text, atRound = atRound)
    replyError = null
    clockNotice = result.echo
    return result.echo
  }

  // ── 模块 1–4:时间权威 · 世界状态 · 导演控制台 · 阻塞总结 ──

  /**
   * 当前会话的轮次。
   *
   * **跳过系统通知**:导演指令插进来的 `[导演模式:...]` 不是一轮对话,它若被算进轮数,
   * 20 轮的总结节奏会被这些提示推着提前。
   */
  private fun summaryRounds(chat: Chat): List<List<Msg>> =
    MemoryRounds.group(chat.msgs.filterNot { it.system })

  /** 装载(或切换)当前会话的世界状态:读盘 → 套时钟 → 挂两个管理器。 */
  private fun ensureWorld(context: Context, chat: Chat): WorldState {
    val friendId = chat.friend.id
    // 本体代入没有世界(见 [hasWorld]):不读 [WorldStore] / [ItemStore] / [SpaceStore],
    // 也不碰虚拟时钟,只回一份出厂状态给调用方 —— 那些调用点在同一个开关下本来就不会用它的值。
    if (!hasWorld(chat.friend)) return WorldState.initial(TimeState(System.currentTimeMillis()))
    world?.let { if (worldFriendId == friendId) return it }
    val stored = WorldStore.load(context, friendId, System.currentTimeMillis())
    clockAuthority.restore(stored.timeState)
    // restore 会把落盘的「暂停」原样接回来 —— 但本方法只在页面活跃时被调,
    // 所以立刻恢复:后台流逝的时间差被整段剔除(否则冷启动后时钟整场冻结,`<#30>` 静默失效)。
    clockAuthority.resume()
    itemManager = ItemManager(ItemStore.load(context, friendId))
    // 拓扑从盘上读(空间管理器页是它的写入口),当前地点跟着世界状态走
    spaceManager = SpaceManager(SpaceStore.load(context, friendId), stored.location)
    val fresh = stored.copy(timeState = clockAuthority.snapshot())
    world = fresh
    worldFriendId = friendId
    return fresh
  }

  /**
   * 模块 1.4 —— 时间驱动的状态刷新:节流门控放行时才重算 hp / hunger 与状态标签。
   *
   * 不足 0.1h(6 分钟)只同步时钟字段,不动数值 —— 这是「发一条消息不会把饥饿值抖一遍」的保证。
   */
  private fun refreshWorld(context: Context, chat: Chat): WorldState {
    // 本体代入:没有世界可刷新(天气本来也是从剧情时钟算的),整段跳过,不写盘
    if (!hasWorld(chat.friend)) return ensureWorld(context, chat)
    val current = ensureWorld(context, chat)
    // Weather is computed solely from the persisted scene clock, never from model output.
    val sceneClock = clockPersistence(context).load(chat.friend.id).state
    val minute = sceneClock.dateAnchor.toLong() * 1440L + sceneClock.exactTime
    val weather = com.reimei.intersect.data.world.WeatherRotation.at(
      WEATHER_CONFIG,
      com.reimei.intersect.data.world.WeatherAnchor(-4_000_000_000_000L, chat.friend.id.hashCode().toLong()),
      minute,
    ).weather
    clockAuthority.setWeather(weather)
    val snapshot = clockAuthority.snapshot()
    val last = current.timeState.currentTimeMillis
    if (!RefreshGate.canRefresh(snapshot.currentTimeMillis, last)) {
      val synced = current.copy(timeState = snapshot)
      world = synced
      return synced
    }
    val ticked = WorldTick.tick(current, snapshot.currentTimeMillis - last).copy(timeState = snapshot)
    world = ticked
    persistWorld(context, chat)
    return ticked
  }

  /** 世界状态与物品目录落盘。
   *
   * **物品不在这里写**:`items_<friendId>` 的唯一写入方是物品管理器页(`addItem` / `deleteItem`
   * 直接走 [ItemStore])。这里再用内存里的 `itemManager` 整份覆盖,会把用户刚在管理器里
   * 加的物品檫掉(两个写入口互不知情)。世界状态只有这一条写入路径,照旧写。
   */
  private fun persistWorld(context: Context, chat: Chat) {
    val state = world ?: return
    WorldStore.save(context, chat.friend.id, state)
  }

  /**
   * 模块 2.3 —— 注入给模型的世界状态块。
   *
   * 拼装走 [ContextInjector],那里做了两道「不许出现阿拉伯数字」的保险;
   * 返回 null 表示这次没有可注入的内容(异常时也不该让消息发不出去)。
   */
  fun worldForModel(context: Context, chat: Chat): String? {
    // 本体代入没有世界可注入(见 [hasWorld])
    if (!hasWorld(chat.friend)) return null
    val state = refreshWorld(context, chat)
    // 物品以**磁盘为准**(物品管理器页是唯一写入方),不要拿内存快照坐底 ——
    // 否则刚在管理器里加的物品会拿不到。
    val items = ItemStore.load(context, chat.friend.id)
    return ContextInjector.inject(state, items, spaceManager.topology())
  }

  // ── P1:前置模型的运行中提案(智能触发 / 每轮分析) ──

  /** 上一次前置分析跑到了第几轮(按角色),智能触发靠它。 */
  private val preModelRound = mutableMapOf<String, Int>()
  private var turnPipeline: com.reimei.intersect.data.world.TurnPipeline? = null

  /**
   * 前置模型这次用哪条 API KEY。
   *
   * 配了就用配置里指定的那条(可以给前置模型单独配一个便宜模型);没配就跟随会话 ——
   * 与主模型同一条,不另抄一份密钥。
   */
  private fun preModelApiKey(chat: Chat): ApiKey? =
    PreModelConfig.apiKeyId?.let { id -> apiKeys.firstOrNull { it.id == id } } ?: apiKeyOf(chat)

  /**
   * 模块 3.2 —— 执行一条导演指令。
   *
   * 只改本地状态(时钟 / 空间 / 世界状态 / 物品),**不碰网络**;执行完在消息列表里插一条
   * System 角色的通知(`[导演模式:地点变更为废弃医院]`),并把同样的文字交给状态行回显。
   *
   * P0:`<#30>` 的时间推进走统一入口 —— 与 `/time advance 30` 是同一条
   * [com.reimei.intersect.data.time.DirectorCommand.Advance],同样的事务、同样的补丁,
   * 并且把虚拟时钟按同样的增量推走。以前它只动虚拟时钟,剧情时钟一动不动。
   */
  fun runConsoleCommand(context: Context, chat: Chat, command: ConsoleCommand) {
    val appContext = context.applicationContext
    // 本体代入没有世界状态,也没有剧情时钟(见 [hasWorld]):`<#30>` / `<*地点>` / `<变量>`
    // 全都没有落点。与其回显「已推进」却什么都没变,不如说清为什么不生效。
    if (!hasWorld(chat.friend)) {
      replyError = null
      clockNotice = "本体代入用的是系统时间,没有世界状态可以改:这条指令不生效"
      return
    }
    val state = ensureWorld(appContext, chat)
    when (command) {
      is ConsoleCommand.AdvanceTime -> {
        val atRound = summaryRounds(chat).size
        unifiedTime(appContext, chat.friend.id).advanceMinutes(
          minutes = command.minutes,
          atRound = atRound,
          source = TimeWriteSource.CONSOLE_ADVANCE,
        )
      }
      is ConsoleCommand.ChangeLocation -> {
        spaceManager.changeLocation(command.name)
        world = state.at(command.name)
        // 目标空间不存在时 changeLocation 会自动登记一条 —— 它得跟着落盘,
        // 否则管理页打开后「当前地点有这个,清单里却什么都没有」
        SpaceStore.save(appContext, chat.friend.id, spaceManager.topology())
      }
      is ConsoleCommand.VarUpdate -> applyVarUpdate(state, command)
      // 引用物品只回显(物品本来就随关键词注入);手动调用角色是预留能力
      is ConsoleCommand.ReferenceItem -> Unit
      is ConsoleCommand.InvokeCharacter -> Unit
    }
    world = (world ?: state).withTime(clockAuthority.snapshot())
    persistWorld(appContext, chat)
    val notice = DirectorConsole.notice(command)
    chat.msgs.add(Msg(User.Me, notice, system = true).apply { read = true })
    saveChats(appContext)
    replyError = null
    clockNotice = notice
  }

  /**
   * 变量计算的落点:变量名认「生命/血量/hp」改 hp,认「饥饿/饱/hunger」改 hunger,
   * 其它名字只回显(不凭空造字段 —— 世界状态就那五个)。
   */
  private fun applyVarUpdate(state: WorldState, command: ConsoleCommand.VarUpdate) {
    val delta = command.value.toIntOrNull() ?: return
    val current = world ?: state
    val name = command.name.lowercase()
    when {
      name.contains("生命") || name.contains("血") || name == "hp" ->
        world = restate(current, hp = WorldState.clamp(current.hp + delta))

      name.contains("饥饿") || name.contains("饱") || name == "hunger" ->
        world = restate(current, hunger = WorldState.clamp(current.hunger + delta))

      else -> Unit
    }
  }

  /** 改完数值顺手把状态标签按新数值重算。 */
  private fun restate(state: WorldState, hp: Int = state.hp, hunger: Int = state.hunger): WorldState =
    state.copy(hp = hp, hunger = hunger, statusTags = SemanticMapper.tagsOf(hp, hunger))

  // ── 模块 4:阻塞式记忆总结 ──

  /** 拦下这一条消息,先固化记忆;失败就停在 [SummaryState.Error],不放行。 */
  private fun deliverAfterBlockingSummary(appContext: Context, chat: Chat, content: String) {
    pendingUserText = content
    pendingSummaryFriendId = chat.friend.id
    summaryState = SummaryState.Loading
    startBlockingSummary(appContext, chat)
  }

  /**
   * 真正的阻塞总结:成功 → 放行被拦的那条消息;失败 → 进 Error 态等用户选重试/跳过。
   *
   * 只有 [MemoryPipeline.BlockingOutcome.Committed] 才置「总结轮」标记:
   * 没有真写入却标成总结轮,会让下一轮 `markSummary` 推进 `last_summary_period`
   * 并吞掉 pending 导演补丁(场景变更一次也注入不出去)。
   */
  private fun startBlockingSummary(appContext: Context, chat: Chat) {
    val friendId = chat.friend.id
    viewModelScope.launch {
      try {
        val rounds = summaryRounds(chat)
        // 水位之后确实没有内容可总结时(已经总结过 / 刚强跳过),直接算成功放行
        val due = runCatching { MemoryPipeline.isBlockingDue(appContext, friendId, rounds) }
          .getOrDefault(true)
        if (!due) {
          finishBlocking(appContext, chat, committed = false)
          return@launch
        }
        val result = MemoryPipeline.executeBlockingSummaryOutcome(
          context = appContext,
          friendId = friendId,
          apiKey = apiKeyOf(chat),
          rounds = rounds,
          messageCount = { chat.msgs.size },
        )
        result.fold(
          onSuccess = { outcome ->
            finishBlocking(appContext, chat, outcome is MemoryPipeline.BlockingOutcome.Committed)
          },
          onFailure = { error ->
            summaryState = SummaryState.Error(
              error.message?.takeIf { it.isNotBlank() } ?: "记忆固化失败"
            )
          }
        )
      } catch (e: kotlinx.coroutines.CancellationException) {
        // 页面销毁把协程取消了:不能把输入栏永远锁在 Loading 态
        summaryState = SummaryState.Idle
        pendingUserText = null
        pendingSummaryFriendId = null
        throw e
      } catch (e: Exception) {
        // 任何没被包住的异常(包括以后的改动)也要落到 Error 态,不能把输入框永久锁死
        BugLog.log("总结", e)
        summaryState = SummaryState.Error(e.message?.takeIf { it.isNotBlank() } ?: "记忆固化失败")
      }
    }
  }

  /**
   * 固化结束:回到 Idle,并在**真的写入过新总结**时标记「有新总结待生效」,然后放行被拦的消息。
   */
  private fun finishBlocking(appContext: Context, chat: Chat, committed: Boolean) {
    summaryState = SummaryState.Idle
    if (committed) {
      summaryRoundPending.add(chat.friend.id)
      memoryVersion++
    }
    val text = pendingUserText
    pendingUserText = null
    pendingSummaryFriendId = null
    if (text != null) deliver(appContext, chat, text)
  }

  /** 失败弹窗的【重试】:再跑一次(被拦的消息还攥在 [pendingUserText] 里)。 */
  fun retryBlockingSummary(context: Context, chat: Chat) {
    // 弹窗只为「拦下它的那个会话」服务:换了会话就不接这个动作
    if (summaryState is SummaryState.Loading) return
    if (pendingSummaryFriendId != chat.friend.id) {
      summaryState = SummaryState.Idle
      return
    }
    summaryState = SummaryState.Loading
    startBlockingSummary(context.applicationContext, chat)
  }

  /**
   * 失败弹窗的【强制跳过】:把水位记到当前轮数(不再反复拦这一段),解锁 UI 并放行消息。
   *
   * 跳过只是流程状态,不往 memory.db 写假总结 —— 那会被当成真实记忆注入请求体。
   */
  fun forceSkipSummary(context: Context, chat: Chat) {
    val appContext = context.applicationContext
    val owned = pendingSummaryFriendId == chat.friend.id
    if (owned) SummarySkipStore.markSkipped(appContext, chat.friend.id, summaryRounds(chat).size)
    summaryState = SummaryState.Idle
    summaryRoundPending.remove(chat.friend.id)
    val text = if (owned) pendingUserText else null
    pendingUserText = null
    pendingSummaryFriendId = null
    if (text != null) deliver(appContext, chat, text)
  }

  // ── 模块 1.2 / 1.3:生命周期与时间回退 ──

  /**
   * 模块 1.3 —— 评估一次时间回退。
   *
   * 基准是**最后一条带记忆索引的消息**的落盘时刻(秒 → 毫秒):当前虚拟时刻比它晚 5 分钟以上
   * 就产生一个待确认事件,由页面弹窗问用户要不要拨回去。
   */
  fun evaluateRollback(context: Context, chat: Chat) {
    // 本体代入没有虚拟时钟(时间就是系统时间),也就没有「拨回去」这回事
    if (!hasWorld(chat.friend)) {
      rollbackEvent = null
      return
    }
    ensureWorld(context, chat)
    val lastMessageTime = chat.msgs.asReversed()
      .firstNotNullOfOrNull { it.memory?.storedAt?.times(1000L) } ?: return
    // 同一个事件只问一次(否则每次回前台都弹同一张窗)
    if (rollbackAsked == (chat.friend.id to lastMessageTime)) return
    val event = RollbackEvaluator.evaluate(clockAuthority.currentTimeMillis(), lastMessageTime)
    rollbackEvent = event
    if (event != null) rollbackAsked = chat.friend.id to lastMessageTime
  }

  fun dismissRollback() {
    rollbackEvent = null
  }

  /**
   * 用户确认回退:把虚拟时刻强制覆写为最后一条消息的时刻。
   *
   * 走统一入口时选的是「只动虚拟时钟」那条路:回退基准是消息的**真实落盘时刻**,
   * 它不在剧情日历上,不能拿去覆写正式时间状态(会凭空造出剧情时间)。
   */
  fun confirmRollback(context: Context, chat: Chat) {
    val event = rollbackEvent ?: return
    if (!hasWorld(chat.friend)) {
      rollbackEvent = null
      return
    }
    val appContext = context.applicationContext
    unifiedTime(appContext, chat.friend.id)
      .rewindVirtualTo(RollbackEvaluator.rollbackTarget(event))
    val state = ensureWorld(appContext, chat)
    world = state.withTime(clockAuthority.snapshot())
    persistWorld(appContext, chat)
    rollbackEvent = null
    clockNotice = "时间已回退到上一轮对话"
  }

  /** 模块 1.2 —— 进后台(Activity.onStop / 离开角色卡):冻结虚拟时间。 */
  fun onClockBackground(context: Context, chat: Chat?) {
    // 本体代入没有虚拟时钟可冻结:不进 prefs、不落盘
    if (chat != null && !hasWorld(chat.friend)) return
    clockBackground = true
    val appContext = context.applicationContext
    unifiedTime(appContext, chat?.friend?.id).pauseVirtual()
    // P0 —— 后台期间的现实时间不计入剧情时钟:把基准推到现在
    chat?.let { ProgramClock.markSync(appContext, it.friend.id, System.currentTimeMillis()) }
    val target = chat ?: return
    val state = world ?: return
    world = state.withTime(clockAuthority.snapshot())
    persistWorld(context, target)
  }

  /**
   * 模块 1.2 —— 回前台:恢复时钟并**剔除后台流逝的时间差**,然后按节流门控刷一次状态。
   * P0 —— 输入中的暂停不在这里解除:草稿还非空就继续保持暂停,清空时由 [setTyping] 恢复。
   */
  fun onClockForeground(context: Context, chat: Chat?) {
    // 本体代入:不恢复、不刷新、不评估回退(那一整套都是剧情时钟的)
    if (chat != null && !hasWorld(chat.friend)) return
    clockBackground = false
    val appContext = context.applicationContext
    if (!typingPaused) unifiedTime(appContext, chat?.friend?.id).resumeVirtual()
    // P0 —— 后台流逝的时间不计入:回前台先把基准推到现在
    chat?.let { ProgramClock.markSync(appContext, it.friend.id, System.currentTimeMillis()) }
    val target = chat ?: return
    if (world == null && worldFriendId == null) return
    if (worldFriendId != null && worldFriendId != target.friend.id) return
    world = world?.withTime(clockAuthority.snapshot())
    refreshWorld(context, target)
    evaluateRollback(context, target)
  }

  /** 时钟当前状态(UI / 导演面板 / 调试用)。精确时刻不进模型上下文。 */
  fun clockState(context: Context, friendId: String): ClockState =
    clockPersistence(context.applicationContext).load(friendId).state

  /**
   * 会话顶栏小条上的好感度。
   *
   * 权威来源是 memory.db 的 rolling_meta —— 20 轮总结会把 AI 写回的新状态并进那一行;
   * 还没有那一行(从没总结过 / 库被清过)时用设置页的播种值,与发消息时播种的一致。
   * **只读**:这里不替用户播种那一行(播种是发消息那条路的事)。
   */
  suspend fun favorability(context: Context, friendId: String): Int {
    val appContext = context.applicationContext
    val seed = MetaInfoStore.load(appContext, friendId)
    val row = runCatching { MemoryRepository.get(appContext).rollingMeta(friendId) }.getOrNull()
    return row?.favorability?.coerceIn(0, 100) ?: seed.favorability
  }

  /** 场景面板打开时的初始值:时间 / 地点 / 天气(取自当前时钟状态)。 */
  fun sceneDraft(context: Context, friendId: String): SceneDraft =
    SceneEditor.draftOf(clockState(context, friendId))

  /** 基准时间的人读文本(角色信息页那一行用):含纪年名与显式正负号。 */
  fun baseTimeLabel(context: Context, friendId: String): String =
    SceneCalendar.label(clockState(context, friendId))

  /**
   * 场景面板保存:时间 / 地点 / 天气一次落账(走统一入口 → [ClockSession.editScene] → `TimeAuthority`)。
   *
   * 返回 **null 表示保存成功**(包括「改成了原样、本来就没变化」这种情况:没有写时钟,
   * 也不会重注入);非 null 是失败原因(格式看不懂 / 字段太长),面板据此留在原地让用户改。
   *
   * 成功后下一轮的注入计划会变成导演事件轮,把 `<旧值变更新值>` 那几行发给模型,且只发一次。
   */
  fun saveScene(context: Context, chat: Chat, draft: SceneDraft): String? {
    // 场景(时间 / 地点 / 天气)是角色代入的世界字段:本体代入没有它们,入口也不会打开,
    // 这里再兜一层,免得别处误调后写进一份没人读的账本
    if (!hasWorld(chat.friend)) return "本体代入用的是系统时间,没有场景可以改"
    val atRound = MemoryRounds.group(chat.msgs.toList()).size
    val result = unifiedTime(context.applicationContext, chat.friend.id).editScene(draft, atRound = atRound)
    replyError = null
    clockNotice = result.echo
    return result.rejection
  }

  /**
   * 删除若干条消息并落盘。
   *
   * 按对象身份匹配(而不是 equals):两条内容相同、发送者相同的消息是各自独立的,
   * 删一条不该把另一条一起带走。
   */
  fun deleteMsgs(context: Context, chat: Chat, targets: Collection<Msg>) {
    if (targets.isEmpty()) return
    val identitySet = Collections.newSetFromMap(IdentityHashMap<Msg, Boolean>())
    identitySet.addAll(targets)
    val removed = chat.msgs.removeAll { msg -> identitySet.contains(msg) }
    if (removed) {
      cancelRemovedDeliveries(chat)
      saveChats(context)
      pruneSelection(chat)
      val rounds = MemoryRounds.group(chat.msgs.toList()).size
      // 消息少了,记忆层的轮数 / 覆盖轮次也跟着校正,不然「距下次总结」会一直停在 0
      MemoryStore.reconcile(context.applicationContext, chat.friend.id, rounds)
      // 新库同理:覆盖范围超出现有轮数的总结已经描述不了当前对话,必须一起裁掉
      MemoryRepository.trimBeyondAsync(context.applicationContext, chat.friend.id, rounds)
    }
  }

  /**
   * 回滚到某条**自己发的**消息之前:这条以及它之后的全部消息一起删掉,返回是否真的截断了。
   *
   * 只接受用户自己发的消息(界面也只对这类消息露出回滚入口):回滚的语义是
   * 「这句话我不发了,改一改重说」,所以调用方会把它的原文放回输入框。
   * 对方的消息没有这个语义,传进来也不会动任何数据。
   *
   * 按对象身份定位(不依赖 equals,内容相同的两条不会串),落盘后校正记忆层轮数:
   * 旧 MemoryStore 与新 memory.db(微/大总结)都按当前轮数裁剪,被删掉的那段剧情
   * 不会再被注入请求体。记忆索引、物品、通讯录不动 —— 回滚的是对话本身。
   */
  fun rollbackTo(context: Context, chat: Chat, msg: Msg): Boolean {
    if (msg.from != User.Me) return false
    // 系统输出(角色卡背景)没有「这句话我不发了」的语义:它不属于用户打的字,
    // 回滚到它之前会连开场一起抹掉,而输入框里也没有原文可以放回去
    if (msg.system) return false
    if (truncateAt(chat.msgs, msg) < 0) return false
    cancelRemovedDeliveries(chat)
    saveChats(context)
    pruneSelection(chat)
    val rounds = MemoryRounds.group(chat.msgs.toList()).size
    // 轮数变小了:不校正的话「距下次总结」会一直停在 0,已删掉的那段总结还会被注入
    MemoryStore.reconcile(context.applicationContext, chat.friend.id, rounds)
    // 新库的总结同样按轮次裁剪:否则回滚之后还会把已删掉的剧情注入,写水位也会卡住
    MemoryRepository.trimBeyondAsync(context.applicationContext, chat.friend.id, rounds)
    return true
  }

  /**
   * 把多选里指向「已经不在这个会话里」的引用清掉。
   *
   * 多选状态活在 ViewModel 里,删除/回滚之后那些对象已经离开会话:留着的话
   * 多选顶栏会一直显示、复制出来是空串、全选的 `size == msgs.size` 判断也会错位。
   */
  private fun pruneSelection(chat: Chat) {
    if (selectedMsgs.isEmpty()) return
    selectedMsgs.removeAll { picked -> chat.msgs.none { it === picked } }
  }

  /** 标记已读并落盘;没有未读时不写盘。 */
  fun read(context: Context, chat: Chat) {
    var changed = false
    for (msg in chat.msgs) {
      if (!msg.read) {
        msg.read = true
        changed = true
      }
    }
    if (changed) saveChats(context)
  }

  private companion object {
    /**
     * 压测注入一次最多多少轮(400 条消息)。
     *
     * 上限存在的意义只是别让 chat_store 里那份 JSON 无限膨胀 —— 超过这个量级,
     * 想测的总结链路早就测完了。
     */
    const val MAX_FAKE_ROUNDS = 200
  }
}
