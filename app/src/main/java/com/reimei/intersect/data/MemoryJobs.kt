package com.reimei.intersect.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 总结任务的调度:同一个角色同时只允许一次总结在跑。
 *
 * 为什么单独拿出来:
 * 1. **单飞** —— 自动触发(每 20 轮,在 [com.reimei.intersect.MainViewModel] 里)与手动触发
 *    (记忆库的开发者面板)是两条入口,用户在总结进行中反复点「手动总结」、或者刚攒够轮数就
 *    切进记忆库点一下,都不能发出两个并行的请求:那会拿同一批轮次生成两条重复记忆,
 *    覆盖轮次还会互相打架。
 * 2. **不随页面消失** —— 任务挂在自己的 [scope] 上而不是记忆库页的 rememberCoroutineScope:
 *    用户点完手动总结就返回,请求不该被静默取消(既可能已经计费,又什么都没留下)。
 *
 * [running] 是 Compose 状态:记忆库页读它来把按钮置灰并显示「总结中」。
 */
object MemoryJobs {
  // 与 DevConsolePage 的私有 DEV_CONSOLE_ID 一致;只用这个保留 ID 判定用量归属。
  private const val DEV_CONSOLE_ID = "dev-console"
  private val running = mutableStateListOf<String>()

  /** 总结任务不随任何页面销毁:用一个独立的作用域,主线程上跑(只有网络那一段在 IO)。 */
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  fun isRunning(friendId: String): Boolean = running.contains(friendId)

  /**
   * 启动一次总结,不等待结果。
   *
   * [rounds] 是这个角色的全部轮次(见 [MemoryRounds.group]):这里自己切出「还没总结的那一段」
   * 里**最早的** [ImmediateMemoryState.SUMMARY_EVERY] 轮 —— 从最早的开始补,任何一轮都不会被跳过;
   * 注入侧则永远保留最近的未总结原文(见 [ChatService.payload]),两头各管一头。
   *
   * [onFinish] 在主线程回调(成功 / 失败 / 被丢弃都有结果,已在跑时不会回调)。
   * 返回 false 表示这次没有启动(已经在跑,或者根本没有可总结的轮次)。
   */
  fun launch(
    context: Context,
    friendId: String,
    apiKey: ApiKey?,
    state: ImmediateMemoryState,
    rounds: List<List<Msg>>,
    onFinish: (MemorySummaryResult?) -> Unit = {},
  ): Boolean {
    if (isRunning(friendId)) return false
    val aligned = state.aligned(rounds.size)
    val start = aligned.coveredRounds
    val targets = rounds.drop(start).take(ImmediateMemoryState.SUMMARY_EVERY)
    if (targets.isEmpty()) return false
    // 任务可能比调用方的页面活得久:只拿 application context,别把 Activity 带着一起引用
    val appContext = context.applicationContext
    running.add(friendId)
    scope.launch {
      val result = try {
        run(appContext, friendId, apiKey, aligned, start, targets)
      } finally {
        running.remove(friendId)
      }
      onFinish(result)
    }
    return true
  }

  /** 真正发请求、落盘的那一段。 */
  private suspend fun run(
    context: Context,
    friendId: String,
    apiKey: ApiKey?,
    state: ImmediateMemoryState,
    start: Int,
    targets: List<List<Msg>>,
  ): MemorySummaryResult {
    val firstNumber = start + 1
    val result = MemorySummarizer.summarize(
      apiKey = apiKey,
      rounds = MemoryRounds.texts(targets, firstNumber),
      targetTokens = state.targetTokens,
      // 总结规则:这个角色自己的聊天页 → 附件 → 记忆设置里可以改成自己的版本。
      // 必须带 friendId:提示词是按角色存的,传错就变成「拿别人的口径写这段记忆」。
      template = MemoryPromptStore.template(context, friendId),
      // 元信息:这一批对话结束时的状态。AI 据此在记忆正文里写状态变化,并按剧情决定 buff 词条
      meta = effectiveMeta(context, friendId),
      onCall = { response, cancelled ->
        runCatching {
          val key = apiKey ?: return@runCatching
          val isDevConsole = friendId == DEV_CONSOLE_ID
          val call = UsageCall(
            timestamp = System.currentTimeMillis(), keyGroupId = key.id, model = key.model,
            chatWindowId = if (isDevConsole) UsageSchema.WINDOW_DEVELOPER_CONSOLE else friendId,
            characterId = if (isDevConsole) null else friendId,
            characterUid = if (isDevConsole) null else UsageCharacters.uidOf(context, friendId),
            providerId = UsageProviders.idOf(key.url),
            modelRole = if (isDevConsole) UsageModelRole.DEV_CONSOLE else UsageModelRole.MEMORY,
            usage = DevApiClient.usageOf(response), isStream = false,
            status = if (response is DevApiResult.Ok) UsageStatus.SUCCESS else UsageStatus.ERROR,
          )
          if (response is DevApiResult.Ok || call.usage != null) UsageLog.record(context, call)
          else UsageUnmetered.record(context, call,
            if (cancelled) com.reimei.intersect.data.pricing.MeteringStatus.CANCELLED
            else com.reimei.intersect.data.pricing.MeteringStatus.REQUEST_FAILED)
        }
      },
    )
    // 请求期间用户可能清空过记忆、也可能删了消息或回滚过(reconcile 同样刷新纪元):
    // 这之后回来的**成功**结果不能把盘上的状态盖回去。
    // 真失败不在此列 —— 它的原因比「作废」更值得记下来,走下面的分支照常入库。
    val epochChanged = MemoryStore.load(context, friendId).clearedAt != state.clearedAt
    if (epochChanged && result is MemorySummaryResult.Ok) {
      // 结果作废要说出来:否则界面报「总结完成」而盘上什么都没写,用户会以为攒下的记忆丢了。
      // 走 Fail 这条既有通道,面板上能看到原因,也能一键重试。
      val message = "本轮总结期间删过消息或回滚过,结果已作废"
      MemoryStore.recordError(context, friendId, message)
      return MemorySummaryResult.Fail(message)
    }
    when (result) {
      is MemorySummaryResult.Ok -> {
        MemoryStore.addSummary(
          context,
          friendId,
          ImmediateMemory(
            id = ImmediateMemory.newId(),
            fromRound = firstNumber,
            toRound = firstNumber + targets.size - 1,
            createdAt = TimeManager.nowSecond(),
            targetTokens = state.targetTokens,
            actualTokens = result.actualTokens,
            text = result.text,
          ),
        )
      }

      is MemorySummaryResult.Fail -> MemoryStore.recordError(context, friendId, result.message)
    }
    return result
  }

  /**
   * 总结要用的元信息:**套好时钟**的那一份(本体代入走真实时间,角色代入走剧情时钟 / 手填值)。
   *
   * 扮演模式得从角色记录里查 —— 总结有两条入口(自动触发 / 记忆库页手动),它们手上只有 friendId;
   * 开发者控制台挂在保留 id 上,查不到就按角色代入算。
   */
  private fun effectiveMeta(context: Context, friendId: String): MetaInfo {
    val mode = FriendsStore.load(context).firstOrNull { it.id == friendId }?.roleplayMode
      ?: RoleplayMode.AVATAR_BASED
    // P0 —— 角色代入的时间读剧情时钟账本(与发消息那条路同一口径)
    val clock = com.reimei.intersect.data.time.ClockStore.load(context, friendId).state
    return SceneTime.applyTo(
      MetaInfoStore.load(context, friendId),
      mode,
      fiction = SceneTime.LedgerFictionClock(clock),
    )
  }
}
