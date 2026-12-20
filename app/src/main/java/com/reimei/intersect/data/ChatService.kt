package com.reimei.intersect.data

import com.reimei.intersect.data.memory.MemoryRepository
import com.reimei.intersect.data.memory.MemorySnapshot
import com.reimei.intersect.data.time.InjectSegment
import com.reimei.intersect.data.time.InjectionPlan
import com.reimei.intersect.data.time.TimeRounds
import com.reimei.intersect.data.time.TimeRules
import com.reimei.intersect.search.DynamicMemory
import org.json.JSONArray
import org.json.JSONObject

/** 一次对话请求的结果;[message] 在成功时是模型回复的正文,失败时是给用户看的原因。 */
sealed class ChatReply {
  /**
   * [usage] 是这次调用的用量(服务商没回时为 null);成功即计费,由调用方落流水。
   *
   * [requestId] 是这一轮在 Inspector 里的记录 id(调试记录关着时为空串):
   * 调用方要靠它把紧跟其后的记忆索引写入挂到同一轮请求上。
   */
  data class Ok(
    val text: String,
    val usage: ApiUsage? = null,
    val requestId: String = "",
    /**
     * 模型这一轮给的思考过程(`reasoning_content`)。空串表示没有 / 没开思考。
     *
     * 它只用来在气泡里折叠展示:不进请求体([ChatService.messages] 只拿 [text]),
     * 也不进记忆总结 —— 思考过程不是谁说过的话,不该被当成对话历史。
     */
    val thinking: String = "",
  ) : ChatReply()

  data class Fail(val message: String) : ChatReply()
}

/**
 * 一次性请求([ChatService.askTurn] / [ChatService.askOnce])的结果。
 *
 * 这两个入口以前只把正文交出去,用量就跟着丢失了 —— 前置模型的消耗因此从来没进过统计。
 * [usage] 为 null 表示服务商没回 usage:调用方应当跳过流水(不编 token 数、不记 0 元假账),
 * [latencyMs] 是这一次请求的真实耗时,直接进统计的 `latency_ms`。
 */
data class AskReply(
  val text: String,
  val usage: ApiUsage?,
  val latencyMs: Long,
)

/**
 * 请求体里的一条消息:role + content。
 *
 * 单独抽出来是为了让「消息顺序与注入规则」变成可以直接单测的纯数据:
 * [ChatService.messages] 只决定顺序与内容,把 JSON 那一步留给 [ChatService.payload]。
 */
data class ChatMessage(val role: String, val content: String)

/**
 * 聊天页发消息时的对话请求,报文按**分段组装模型**拼:静态前缀稳定、动态状态独立成条。
 *
 * 报文结构严格且唯一(3 条或 4 条,首轮对话少一条 assistant):
 *
 * | # | role | 内容 | 稳定性 |
 * |---|---|---|---|
 * | 1 | `system` | 设定卡 + 行为 / 状态 / 记忆 / 时间规则 | **逐字节恒定** |
 * | 2 | `user` | 状态快照:元信息(rolling_meta)+ 记忆库(大总结 + 微总结) | 每轮可变 |
 * | 3 | `assistant` | 历史里的**最近一轮**角色回复 | 可变 |
 * | 4 | `user` | 用户本轮输入(带 `[时间]` 前缀与物品信息) | 可变 |
 *
 * 三条纪律:
 * 1. `system` 里**不许**出现时间戳、随机数、token 数或任何随轮次变化的内容 ——
 *    内容稳定,服务商的前缀缓存才有机会命中;会变的状态一律走第 2 条。
 * 2. 记忆不再单独成条:`node_summary` / `micro_summary` 只作为状态快照的一部分出现,
 *    旧版「记忆总结块直接充当时间总结块」的特殊报文形态已废弃。
 * 3. 时间子系统的旁路注入(临时时间事实 / 导演事件)仍然保留,但**并进状态快照那一条**,
 *    报文条数不变:它们和快照一样是「系统注入的事实」,不是谁说的话。
 *
 * 走的是 [DevApiClient](HttpURLConnection,OpenAI 兼容协议),和 API KEY 管理页的
 * 「测试连接」「拉取模型」同一条链路,不再引新的网络库。
 */
object ChatService {
  /**
   * 请求体的采样温度:模板里固定 0.7。
   *
   * 总结请求另有一套(0.3,见 [com.reimei.intersect.data.memory.MicroSummarizer.TEMPERATURE]) —— 总结要稳,扮演要活。
   */
  const val TEMPERATURE = 0.7

  /** 静态设定卡的开场白(模板第一行)。 */
  const val CARD_INTRO = "请严格按照以下设定进行角色扮演:"

  /** 状态快照里的记忆库小节标题。 */
  const val MEMORY_SECTION = "【记忆库】"

  /** 记忆库里「主线大总结」的小标题。 */
  const val NODE_SECTION = "[主线大总结]"

  /** 记忆库里「近期微总结」的小标题。 */
  const val MICRO_SECTION = "[近期微总结]"

  /**
   * 角色扮演的行为规则(常量):报文第 1 条的【行为规则】段。
   *
   * 措辞固定、不含任何动态内容,和其余三段规则一样逐字节稳定。
   */
  val BEHAVIOR_RULES: String = listOf(
    "【行为规则】",
    "1. 始终保持角色的性格、身份和语言风格。",
    "2. 根据角色关系及当前情境自然调整态度和行为。",
    "3. 不得无故脱离角色,不得主动提及自己是AI或语言模型。",
    "4. 不得擅自改变已经确立的背景、经历及世界规则。",
    "5. 通过语言、动作、神态和心理活动表现角色。",
  ).joinToString("\n")

  /**
   * 静态设定卡的前半 —— 报文第 1 条的【角色设定】与【世界观】两段。
   *
   * 只写用户填过的东西:名称总是有,性格 / 身份 / 背景没填就**整行省略**,世界观一项没填就
   * **整段省略**(模板约定「未出现的行 = 该字段未登记」)。整卡每轮一字不改:内容稳定,
   * 服务商的前缀缓存才有机会命中 —— 会变的状态走 [snapshotBlock],不进这里。
   *
   * 世界观与背景是角色代入专属字段([User.worldview] / [User.background]):本体代入时它们
   * 恒为 null,所以卡片自然只剩角色设定。
   */
  fun characterCard(friend: User): String = buildString {
    append(CARD_INTRO)
    append("\n\n【角色设定】")
    append("\n名称:").append(friend.name.trim().ifEmpty { "对方" })
    friend.personality?.trim().takeIf { !it.isNullOrEmpty() }?.let { append("\n性格:").append(it) }
    friend.role?.trim().takeIf { !it.isNullOrEmpty() }?.let { append("\n身份:").append(it) }
    friend.background?.trim().takeIf { !it.isNullOrEmpty() }?.let { append("\n背景:").append(it) }
    worldviewSection(friend.worldview)?.let { append("\n\n").append(it) }
  }

  /** 世界观四项:填过一项才出段,一项都没填时整段省略(返回 null)。 */
  private fun worldviewSection(worldview: Worldview?): String? {
    val filled = worldview?.takeIf { !it.isEmpty } ?: return null
    val lines = Worldview.LABELS.zip(filled.parts).mapNotNull { (label, value) ->
      value?.trim()?.takeIf { it.isNotEmpty() }?.let { "$label:$it" }
    }
    if (lines.isEmpty()) return null
    return "【世界观】\n" + lines.joinToString("\n")
  }

  /**
   * 同上,但直接给三项字段 —— 开发者控制台的角色设定不走通讯录,也用它拼。
   *
   * 控制台的报文是另一套(它自己拼历史与角色卡),所以这里保持简版的「你是X。身份:...」,
   * 不要把它改成模板卡:改了会连带改变控制台的报文形状。
   */
  fun systemPrompt(name: String, role: String?, personality: String?): String {
    val nameText = name.trim()
    val roleText = role?.trim().orEmpty()
    val personalityText = personality?.trim().orEmpty()
    return buildString {
      append("你是")
      append(nameText.ifEmpty { "对方" })
      if (roleText.isNotEmpty()) {
        append("。身份:")
        append(roleText)
      }
      if (personalityText.isNotEmpty()) {
        append("。性格:")
        append(personalityText)
      }
      append("。")
    }
  }

  /**
   * 这一轮请求的 system 内容:设定卡 + 行为规则 + 状态规则 + 记忆规则 + 时间规则。
   *
   * 五段全是常量(设定卡没改就逐字节稳定),内容稳定 —— 服务商的前缀缓存才有机会命中。
   * 记忆、状态与时间事实都不放在 system 里:它们会变,而 system 要逐字节不动。
   *
   * 时间计划不再影响这里:【时间规则】是模板固定的一段,恒在末尾(规则块本身没有动态时间,
   * 见 [com.reimei.intersect.data.time.TimeRules])。
   */
  fun systemWithMemory(friend: User): String = buildString {
    append(characterCard(friend))
    append("\n\n").append(BEHAVIOR_RULES)
    append("\n\n").append(MetaInfo.RULES)
    append("\n\n").append(MemoryInject.RULES)
    append("\n\n").append(TimeRules.RULES_TEXT)
  }

  /**
   * 状态快照 —— 报文第 2 条 user 的正文,按固定顺序拼:
   *
   * 1. 元信息块(来自 memory.db 的 rolling_meta,见 [MetaInfo.block],**只有名词没有数字**);
   * 2. 记忆库:最新 1 条大总结 + 最近 3 条微总结([memoryBlock]);
   * 3. 时间旁路块(临时时间事实 / 导演事件)与世界状态。
   *
   * 快照开头不再加任何标注行:它就是一块纯数据,「这段不是用户发言」的约束由 system 里的
   * 【状态规则】负责 —— 少两行固定文本,报文更短,前缀也更稳。
   *
   * [time] 里的旁路块追加在最后 —— 它们和快照一样是系统注入的事实,
   * 合进同一条才不破坏「报文只有 3~4 条」这个结构。
   *
   * 物品小节**不放这里**:物品仍按原做法扫关键词拼到用户话尾(见 [injectItems])。
   */
  fun snapshotBlock(
    meta: MetaInfo,
    memory: MemorySnapshot? = null,
    time: InjectionPlan? = null,
    world: String? = null,
  ): String = buildString {
    append(meta.block())
    val memoryText = memoryBlock(memory)
    if (memoryText.isNotEmpty()) {
      append("\n\n").append(MEMORY_SECTION).append('\n').append(memoryText)
    }
    // 时间旁路注入:规则块已在 system 里(messageBlocks 会把它过滤掉),
    // 这里只会有临时时间事实 / 导演事件这类动态块。
    //
    // 记忆总结相关的分段(SUMMARY / SUMMARY_META)在这里被丢掉:那是记忆内容与它的段落元数据,
    // 现在只有 memory.db 一条来源,再让它们成段就会与快照里的记忆重复 ——
    // 这条过滤就是「记忆总结块不再充当时间总结块」在装配层的落点。
    time?.let { plan ->
      TimeRounds.messageBlocks(plan)
        .filter { !it.isEmpty && it.segment != InjectSegment.SUMMARY && it.segment != InjectSegment.SUMMARY_META }
        .forEach { block -> append("\n\n").append(block.text) }
    }
    // 世界状态(模块 2.3):同样是系统注入的事实,合进快照这一条,不额外多一条消息。
    // 它在拼装时已经保证「不含阿拉伯数字」([com.reimei.intersect.data.world.ContextInjector]),
    // 所以模型不会把它当成可以复述的数值。
    world?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\n").append(it) }
  }

  /**
   * 动态记忆块(P1):按本轮输入从向量库召回的旧总结,拼成**独立一条** user 消息的正文。
   *
   * 与 [snapshotBlock] 的关系:状态快照是固定的(最新 1 大总结 + 最近 3 微总结,永远一样);
   * 这一块是**按这一轮的话检索出来的**,可能每轮都不同 —— 所以它不能混进快照,也不能进
   * system:那两处必须逐字节稳定,前缀缓存才有机会命中。位置固定:快照之后、当前提问之前。
   *
   * 没有召回时返回空串,调用方据此整条省略(报文回到原来的 3~4 条)。
   */
  fun dynamicMemoryBlock(items: List<String>): String = DynamicMemory.blockTexts(items)

  /**
   * 记忆库小节的正文:大总结在前、微总结在后(都是第三人称的「角色过去经历」)。
   *
   * 微总结按**时间顺序**编号:[memory] 里给的是新 → 旧,这里反过来,否则模型会把最新的
   * 一段当成最早的,剧情容易倒着走。
   *
   * 没有记忆时返回空串,调用方据此整节省略 —— 不要留一个空标题给模型。
   */
  fun memoryBlock(memory: MemorySnapshot?): String {
    if (memory == null || memory.isEmpty) return ""
    val parts = mutableListOf<String>()
    memory.nodeSummary.trim().takeIf { it.isNotEmpty() }
      ?.let { parts += "$NODE_SECTION\n$it" }
    val micros = memory.microSummaries
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .take(MemoryRepository.SNAPSHOT_MICRO_COUNT)
      .reversed()
    if (micros.isNotEmpty()) {
      parts += MICRO_SECTION + "\n" + micros.mapIndexed { index, text -> "${index + 1}. $text" }.joinToString("\n")
    }
    return parts.joinToString("\n\n")
  }

  /**
   * 请求体:模型 + 温度 + 分段消息 + 非流式。
   *
   * [history] 末尾必须是刚发出去的那条(用户消息);[memory] 为 null 表示这个角色还没有记忆库;
   * [meta] 应当已经过 [SceneTime.applyTo](时间由时钟决定,不由用户手填)。
   */
  fun payload(
    model: String,
    friend: User,
    history: List<Msg>,
    items: List<Item> = emptyList(),
    memory: MemorySnapshot? = null,
    time: InjectionPlan? = null,
    meta: MetaInfo = MetaInfo.empty(friend.id),
    /** 世界状态块(模块 2.3 的 [com.reimei.intersect.data.world.ContextInjector] 输出,不含阿拉伯数字);null 表示不注入。 */
    world: String? = null,
    /**
     * 这个会话的「深度思考」开关(附件面板里的那一项)。
     *
     * 打开与关闭都按服务商的写法落到请求体上(见 [ThinkingToggle]):有的家关闭时是写「关」
     * (DeepSeek / MiMo 的 `disabled`,不写的话思考型号会默认思考),有的家是把这个参数删掉
     * (千问的 `off = null`)。地址或模型认不出是哪家时一个字都不写。
     */
    thinking: Boolean = false,
    /** 接口地址:模型名认不出是哪家时,靠它把服务商认出来(见 [ThinkingToggle.specFor])。 */
    url: String = "",
    stream: Boolean = false,
    /**
     * 流式时是否要求服务商在末帧回 usage(`stream_options.include_usage`)。
     *
     * 只有流式才有这个东西:非流式响应的 usage 本来就在正文里,多写一个 `stream_options`
     * 反而会让一部分服务商(不认这个参数的网关)直接回 400。
     * 服务商不支持时由 [reply] 去掉它重发一次 —— 少记一笔消耗,总好过让整轮对话失败。
     */
    includeUsage: Boolean = false,
    /**
     * 动态记忆(P1):本轮按用户输入检索出来的旧总结正文(已按条数 / 字数 / token 预算裁好,
     * 见 [DynamicMemory])。空列表 = 这一轮没有动态记忆,报文与以前一字不差。
     *
     * 只影响 [messages] 里那**一条**独立消息,不进 system、不进状态快照 ——
     * 那两处要逐字节稳定(前缀缓存)。
     */
    dynamic: List<String> = emptyList(),
  ): String {
    val messages = JSONArray()
    messages(friend, history, items, memory, time, meta, world, dynamic).forEach { message ->
      messages.put(JSONObject().put("role", message.role).put("content", message.content))
    }
    val root = JSONObject()
      .put("model", model)
      .put("temperature", TEMPERATURE)
      .put("messages", messages)
      .put("stream", stream)
    if (stream && includeUsage) {
      root.put("stream_options", JSONObject().put("include_usage", true))
    }
    // 深度思考按服务商的写法落到请求体上。
    ThinkingToggle.apply(root, model, url, thinking)
    return root.toString()
  }

  /**
   * [payload] 的消息序列本身(纯数据,不碰 JSON)。
   *
   * 顺序就是分段模型:**system → 状态快照 → 最近一轮回复 → 当前输入**。
   * 单独抽成函数是为了让这个契约能被单元测试直接钉住(见 ChatServiceSegmentPayloadTest)。
   *
   * 只注入**最近一轮**角色回复是模板的规定:更早的对话由记忆库摘要负责(见 [snapshotBlock]),
   * 不再把未总结的原文整段塞进请求体。
   */
  fun messages(
    friend: User,
    history: List<Msg>,
    items: List<Item> = emptyList(),
    memory: MemorySnapshot? = null,
    time: InjectionPlan? = null,
    meta: MetaInfo = MetaInfo.empty(friend.id),
    world: String? = null,
    /**
     * 动态记忆(P1):独立成一条消息,放在**固定状态快照之后、当前提问之前**。
     *
     * 为什么独立成条而不是并进快照:[snapshotBlock] 里那部分(元信息 + 最新 1 大总结 +
     * 最近 3 微总结)是每轮都一样的固定快照,并进去就变成了「每轮都变」,前缀缓存会失效;
     * 单独一条则只影响它自己的字节数。system 与固定快照因此逐字节不变(单测钉住)。
     */
    dynamic: List<String> = emptyList(),
  ): List<ChatMessage> {
    val out = mutableListOf<ChatMessage>()
    out += ChatMessage("system", systemWithMemory(friend))

    // 当前输入单列出来:它必须排在快照与最近一轮回复之后
    val current = history.lastOrNull()?.takeIf { it.from.id == User.Me.id }
    val past = if (current == null) history else history.dropLast(1)

    out += ChatMessage("user", snapshotBlock(meta, memory, time, world))

    // 动态记忆:紧接在固定快照之后、最近一轮回复与当前提问之前。没有召回就不发这一条
    val dynamicText = dynamicMemoryBlock(dynamic)
    if (dynamicText.isNotEmpty()) out += ChatMessage("user", dynamicText)

    // 历史只留最近一轮角色回复(模板的 {{历史对话_最近一轮AI回复}});首轮对话时整条省略
    past.lastOrNull { it.from.id != User.Me.id }
      ?.let { out += ChatMessage("assistant", contentOf(it, items)) }

    current?.let { out += ChatMessage("user", contentOf(it, items)) }
    return out
  }

  /** 一条消息的正文:用户消息先过物品注入,Self-insert 会话带上时间。 */
  private fun contentOf(msg: Msg, items: List<Item>): String {
    val text = if (msg.from.id == User.Me.id) injectItems(msg.text, items) else msg.text
    return msg.time?.let { "[$it] $text" } ?: text
  }

  /**
   * 物品注入:扫描用户这句话里出现的物品名称,把命中的物品(名称 + 简介)拼到话尾。
   *
   * 名称用 [SublimeFuzzy] 模糊匹配:不必一字不差地连续出现,忽略大小写、允许中间隔着
   * 空格或标点(如「药 水」仍算「药水」),让关键词扫描比原来的 `contains` 更宽容。
   * 只在用户消息上做:物品是用户带着的东西,不该塞进对方的回复里。简介留空的物品只带名称。
   *
   * 主聊天与开发者控制台共用这一份:两边拼出来的物品段落必须一字不差。
   */
  fun injectItems(text: String, items: List<Item>): String {
    val matched = items.filter { it.name.isNotBlank() && SublimeFuzzy.matches(it.name, text) }
    if (matched.isEmpty()) return text
    val block = matched.joinToString("\n") { item ->
      if (item.description.isBlank()) "「${item.name}」" else "「${item.name}」:${item.description}"
    }
    return "$text\n\n[物品] $block"
  }

  /**
   * 把这个会话目前的消息交出去,换回一条回复。
   *
   * [friend] 是会话的对方:它的名称 / 身份 / 性格 / 世界观 / 背景决定这一轮的角色设定。
   * [memory] 是这个角色从 memory.db 读出的状态快照(最新大总结 + 最近 3 条微总结)。
   * [meta] 是这个角色的即时元信息(**已套好时间**):决定快照里的状态名词。
   * 参数缺一项就直说缺哪项,不发一个注定失败的请求。
   */
  /**
   * 一次性自由 prompt 请求(模块 2.4 [com.reimei.intersect.data.world.PreModelEngine] 用它跑回合前置分析)。
   *
   * 与 [reply] 的区别:不带角色卡 / 记忆 / 时间注入,只有一条 user 消息、温度可指定;
   * 失败抛异常(调用方据此降级),不写聊天记录、不记调试记录。
   *
   * 返回值把 usage 与耗时一起带回去:前置模型可以跟主模型共用同一条 KEY,
   * 消耗必须**分开记**(调用方按 [UsageModelRole.PRE_MODEL] 落流水)。
   */
  suspend fun askTurn(apiKey: ApiKey, friendId: String, prompt: String, onCall: (DevApiResult?, Boolean, Long) -> Unit = { _, _, _ -> }): AskReply {
    require(apiKey.model.isNotBlank() && apiKey.key.isNotBlank() && ApiKey.isUrlOk(apiKey.url)) { "前置模型 API 配置无效" }
    val payload = OpenAiProtocol.singleUserPayload(
      model = apiKey.model,
      url = apiKey.url,
      prompt = prompt,
      temperature = com.reimei.intersect.data.world.PreModelEngine.TEMPERATURE,
    )
    val start = System.currentTimeMillis()
    val result = DevApiClient.chat(apiKey = apiKey.key, payload = payload, endpoint = ApiProbe.chatEndpoint(apiKey.url),
      onRequestCancelled = { onCall(null, true, System.currentTimeMillis() - start) },
      onRequestResult = { onCall(it, false, System.currentTimeMillis() - start) })
    val elapsed = System.currentTimeMillis() - start
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      com.reimei.intersect.data.inspect.Inspector.recordRequest(
        friendId = friendId, model = apiKey.model, requestPayload = payload,
        responseText = if (result is DevApiResult.Ok) result.text else "",
        thinkingText = if (result is DevApiResult.Ok) result.reasoning else "",
        errorText = if (result is DevApiResult.Fail) result.message else "",
        elapsedMs = elapsed,
      )
    }
    return when (result) {
      is DevApiResult.Ok -> AskReply(result.text, result.usage, elapsed)
      is DevApiResult.Fail -> throw IllegalStateException(result.message)
    }
  }

  suspend fun askOnce(apiKey: ApiKey, prompt: String, temperature: Double): AskReply? {
    val payload = OpenAiProtocol.singleUserPayload(
      model = apiKey.model,
      url = apiKey.url,
      prompt = prompt,
      temperature = temperature,
    )
    val start = System.currentTimeMillis()
    return when (
      val result = DevApiClient.chat(
        apiKey = apiKey.key,
        payload = payload,
        endpoint = ApiProbe.chatEndpoint(apiKey.url),
      )
    ) {
      is DevApiResult.Ok -> AskReply(result.text, result.usage, System.currentTimeMillis() - start)
      is DevApiResult.Fail -> null
    }
  }

  suspend fun reply(
    apiKey: ApiKey?,
    friend: User,
    history: List<Msg>,
    items: List<Item> = emptyList(),
    memory: MemorySnapshot? = null,
    time: InjectionPlan? = null,
    meta: MetaInfo = MetaInfo.empty(friend.id),
    world: String? = null,
    /** 这个会话的「深度思考」开关(见 [payload])。 */
    thinking: Boolean = false,
    stream: Boolean = false,
    /** P1 动态记忆(本轮按输入召回的旧总结正文);空列表 = 这一轮没有,见 [messages]。 */
    dynamic: List<String> = emptyList(),
    onNetworkFailure: (Boolean) -> Unit = {},
    onNetworkCall: (DevApiResult?, Boolean, ApiUsage?, Long) -> Unit = { _, _, _, _ -> },
    onDelta: suspend (String, String) -> Unit = { _, _ -> },
  ): ChatReply {
    if (apiKey == null) {
      return ChatReply.Fail("还没有注册 API KEY,先去「我 → API KEY 管理」添加一条")
    }
    if (apiKey.model.isBlank()) {
      return ChatReply.Fail("这条 API KEY 没有填模型名,先在 API KEY 里选一个模型")
    }
    if (!ApiKey.isUrlOk(apiKey.url)) {
      return ChatReply.Fail("这条 API KEY 的接口地址不对,要以 http:// 或 https:// 开头")
    }
    if (apiKey.key.isBlank()) {
      return ChatReply.Fail("这条 API KEY 没有填 KEY")
    }
    if (history.isEmpty()) return ChatReply.Fail("没有可以发送的内容")

    // 黑匣子:请求发出去之前先落一行「发了什么规格的请求」(正文与 KEY 都不进日志)
    BugLog.log(
      "网络",
      "→ POST ${ApiProbe.chatEndpoint(apiKey.url)} · model=${apiKey.model} · " +
        "深度思考=${if (thinking) "开" else "关"}" +
        "(${ThinkingToggle.describe(apiKey.model, apiKey.url, thinking)}) · " +
        "历史 ${history.size} 条 · 记忆 ${if (memory == null || memory.isEmpty) "无" else "有"} · " +
        "动态记忆 ${dynamic.size} 条"
    )

    // 报文先拼出来再发:调试记录要存的就是这一份「最终发出去的原文」,不是重拼一遍
    val endpoint = ApiProbe.chatEndpoint(apiKey.url)
    fun buildPayload(includeUsage: Boolean) = payload(
      model = apiKey.model,
      friend = friend,
      history = history,
      items = items,
      memory = memory,
      time = time,
      meta = meta,
      world = world,
      thinking = thinking,
      url = apiKey.url,
      stream = stream,
      // 流式请求默认要求服务商回 usage:没有它这次消耗就等于没记账(见 [StreamUsage])
      includeUsage = includeUsage,
      dynamic = dynamic,
    )
    var requestPayload = buildPayload(stream)
    val startedAt = System.currentTimeMillis()
    // 每次物理请求在 IO 终态同步发布,包括降级前的失败;返回投递被取消也不会丢账。
    suspend fun request(body: String): DevApiResult {
      val start = System.currentTimeMillis()
      fun publish(result: DevApiResult?, cancelled: Boolean, usage: ApiUsage?) {
        runCatching { onNetworkCall(result, cancelled, usage, System.currentTimeMillis() - start) }
        if (cancelled || result is DevApiResult.Fail) runCatching { onNetworkFailure(cancelled) }
      }
      return if (stream) DevApiClient.chatStream(apiKey.key, body, endpoint,
        onRequestResult = { publish(it, false, DevApiClient.usageOf(it)) },
        onCancelledUsage = { publish(null, true, it) }, onDelta = onDelta)
      else DevApiClient.chat(apiKey = apiKey.key, payload = body, endpoint = endpoint,
        onRequestResult = { publish(it, false, DevApiClient.usageOf(it)) },
        onRequestCancelled = { publish(null, true, null) })
    }
    var result = request(requestPayload)
    // 有服务商不认 stream_options,回了 400:去掉这个参数重发一次。
    // 统计是旁路功能,不能因为它让整轮对话失败 —— 宁可这次少记一笔,也不能让用户发不出话。
    // (走到这里说明一个 token 都还没生成,不会重复计费。)
    if (stream && result is DevApiResult.Fail && StreamUsage.rejectsStreamOptions(result.statusCode, result.message)) {
      BugLog.log("网络", "! 服务商不接受 stream_options,已去掉该参数重发一次 · model=${apiKey.model}")
      requestPayload = buildPayload(false)
      result = request(requestPayload)
    }
    // 调试记录(Inspector):调试模式关着时 record 内部直接返回 null,盘上不会多一个字节。
    // 写盘是同步的,放到 IO 线程;失败也只吞掉,绝不能影响这一轮对话。
    val elapsed = System.currentTimeMillis() - startedAt
    val record = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      com.reimei.intersect.data.inspect.Inspector.recordRequest(
        friendId = friend.id,
        model = apiKey.model,
        requestPayload = requestPayload,
        responseText = if (result is DevApiResult.Ok) result.text else "",
        // 思考链也存一份:调试记录里只看得到正文的话,推理模型的思考过程等于没留档
        thinkingText = if (result is DevApiResult.Ok) result.reasoning else "",
        errorText = if (result is DevApiResult.Fail) result.message else "",
        elapsedMs = elapsed,
      )
    }
    AppLog.log(
      com.reimei.intersect.data.log.LogLevel.DEBUG,
      "Chat",
      "记录一轮调试数据: ${if (record == null) "调试模式未开,已跳过" else record.requestId}"
    )
    // 黑匣子:只记「发了什么规格的请求、回没回」—— 不记 KEY,也不记对话正文
    when (result) {
      is DevApiResult.Ok -> {
        BugLog.log(
          "网络",
          "← 成功 ${result.statusCode} · ${result.text.length} 字 · model=${apiKey.model}"
        )
        // usage 缺失要留痕:不编 token 数、不记假流水,但也不能悄无声息 ——
        // 否则「这段时间统计里怎么没这笔钱」无从排查。带上请求规模,便于事后估算。
        if (result.usage == null) {
          BugLog.log(
            "统计",
            "! 服务商未返回 usage:本次消耗无法计量(不记流水) · model=${apiKey.model} · " +
              "流式=${if (stream) "是" else "否"} · 回复 ${result.text.length} 字"
          )
        }
        // 常规日志(INFO):只记规格与耗时,不写正文;正文在详细通道 / Inspector 里
        AppLog.info(
          "网络",
          "← 成功 ${result.statusCode} · ${result.text.length} 字 · model=${apiKey.model} · ${elapsed}ms"
        )
      }

      is DevApiResult.Fail -> {
        BugLog.log(
          "网络",
          "← 失败 ${result.statusCode} · model=${apiKey.model} · ${result.message}"
        )
        AppLog.error(
          "网络",
          "← 失败 ${result.statusCode} · model=${apiKey.model} · ${result.message}"
        )
      }
    }
    return when (result) {
      // 用量随回复一起带回去:只有调用方知道这次请求属于哪个密钥组、哪个聊天窗口
      is DevApiResult.Ok -> ChatReply.Ok(
        text = result.text,
        usage = result.usage,
        requestId = record?.requestId.orEmpty(),
        // 正文为空、只剩思考过程时 text 就是那段思考:这种情况不再把它重复算一份思考内容
        thinking = result.reasoning.takeIf { it.isNotBlank() && it != result.text }.orEmpty(),
      )
      is DevApiResult.Fail -> ChatReply.Fail(failureText(result, thinking))
    }
  }

  /**
   * 失败原因文案。
   *
   * 两处加分:
   * 1. statusCode 为 0 表示连响应都没拿到(连不上 / 超时),这时 message 是底层异常;
   * 2. 开着深度思考却回 400、且错误里提到了思考参数 —— 十有八九是「这个模型不支持思考参数」
   *    (如千问系列里只有部分型号支持 `enable_thinking`)。用户不一定想得到去关那个开关,
   *    所以直接把办法写在原因里。
   */
  private fun failureText(result: DevApiResult.Fail, thinking: Boolean): String {
    val base =
      if (result.statusCode == 0) "请求没有发出去:${result.message}" else result.message
    val mentionsParam = result.message.contains("thinking", ignoreCase = true)
    return if (thinking && result.statusCode == 400 && mentionsParam) {
      "$base\n(当前模型可能不支持深度思考,可以在输入框附件面板里把它关掉再试)"
    } else {
      base
    }
  }
}
