package com.reimei.intersect.data

/**
 * 各调用点该记成什么 —— 统计口径的唯一出处(纯数据,不碰数据库、不碰计价)。
 *
 * 为什么单拎出来:一次流水有六个字段要靠调用点交代(`key_group_id` / `model` / `provider_id` /
 * `character_id` / `model_role` / `latency_ms` / `is_stream`),散在各处就一定会漂 ——
 * 某处忘了传 provider,某处把控制台的角色卡也填上。集中到这里之后:
 *
 * 1. **口径可以单测**:同一把 KEY 前置模型与主模型是否会串账、诊断请求会不会混进角色账,
 *    都能用纯函数钉住(见 PreModelUsageTest / MemoryUsageTest);
 * 2. **调用点只交事实**:实际用了哪条 [ApiKey]、属于哪个 [User]、服务商回没回 usage。
 *    不落库、不折算金额 —— 那两步仍然只在 [UsageWriter] / [UsageLog] 里做。
 */
object UsagePlan {

  /**
   * 主模型(聊天):`model_role = chat`。
   *
   * [apiKey] 为 null 表示这次请求压根没发出去(缺配置),那种情况本来就没有 usage,
   * 流水也不会落;留着 null 只是让调用点少一层判空。
   */
  fun chat(
    apiKey: ApiKey?,
    friendId: String,
    characterUid: Long?,
    usage: ApiUsage?,
    latencyMs: Long?,
    isStream: Boolean,
    now: Long = System.currentTimeMillis(),
  ): UsageCall = UsageCall(
    timestamp = now,
    keyGroupId = apiKey?.id.orEmpty(),
    model = apiKey?.model.orEmpty(),
    chatWindowId = friendId,
    usage = usage,
    // 角色维度:这个会话的对方就是这次消耗归属的角色卡
    characterId = friendId,
    characterUid = characterUid,
    providerId = UsageProviders.idOf(apiKey?.url),
    modelRole = UsageModelRole.CHAT,
    latencyMs = latencyMs,
    isStream = isStream,
  )

  /**
   * 前置模型(回合前置分析):`model_role = pre_model`。
   *
   * 密钥组 / 模型 / 服务商取自**前置模型实际用的那条配置** —— 它可以和主模型是同一条 KEY:
   * 同一个 `key_group_id` 下靠 `model_role` 分开统计,谁也不并进谁。
   *
   * 前置模型不做流式(见 [com.reimei.intersect.data.world.PreModelEngine]),`is_stream` 恒为 false。
   */
  fun preModel(
    apiKey: ApiKey,
    friendId: String,
    characterUid: Long?,
    usage: ApiUsage?,
    latencyMs: Long?,
    now: Long = System.currentTimeMillis(),
  ): UsageCall = UsageCall(
    timestamp = now,
    keyGroupId = apiKey.id,
    model = apiKey.model,
    chatWindowId = friendId,
    usage = usage,
    characterId = friendId,
    characterUid = characterUid,
    providerId = UsageProviders.idOf(apiKey.url),
    modelRole = UsageModelRole.PRE_MODEL,
    latencyMs = latencyMs,
    isStream = false,
  )

  /**
   * 开发者控制台手动发出的调试请求:`model_role = dev`。
   *
   * 控制台没有「角色卡」也没有「会话」:它是一次次手改请求体的实验,所以
   * - `character_id` / `character_uid` 一律留空 —— 否则这笔调试开销会被算到某个角色头上;
   * - `chat_window_id` 固定为伪窗口 [UsageSchema.WINDOW_DEVELOPER_CONSOLE],
   *   统计页据此把它单列出来,不并进任何真实会话,也不冒充主聊天;
   * - `key_group_id` 沿用同一个伪窗口名(控制台的配置是按服务商存的,不是某一条保存的 KEY)。
   *
   * [usage] 为 null 表示这次没拿到服务商回执的用量 —— 调用方据此走未计量事件,绝不记 0 token。
   * [status] 照实传 [UsageStatus.SUCCESS] / [UsageStatus.ERROR]:失败或取消但已拿到真实 usage 的
   * 请求按错误状态保留那笔真实消耗。
   */
  fun devConsole(
    endpoint: String,
    model: String,
    usage: ApiUsage?,
    latencyMs: Long?,
    isStream: Boolean,
    status: String = UsageStatus.SUCCESS,
    now: Long = System.currentTimeMillis(),
  ): UsageCall = UsageCall(
    timestamp = now,
    keyGroupId = UsageSchema.WINDOW_DEVELOPER_CONSOLE,
    model = model,
    chatWindowId = UsageSchema.WINDOW_DEVELOPER_CONSOLE,
    usage = usage,
    characterId = null,
    characterUid = null,
    conversationId = null,
    providerId = UsageProviders.idOf(endpoint),
    modelRole = UsageModelRole.DEV_CONSOLE,
    status = status,
    latencyMs = latencyMs,
    isStream = isStream,
  )

  /**
   * 记忆总结:每一次实际请求各一条,`model_role = memory`。
   *
   * [usages] 是这次总结里**真的发生过**的那几次请求的用量(第一次总结 + 可能的二次压缩)。
   * 一次请求一条流水 —— 数量必须等于实际发出的请求次数,漏一个就是少记一笔钱,
   * 合并成一个合计则是「一次请求记成两条 / 两次请求记成一条」的另一半错。
   *
   * usage 为空的请求不会出现在这里(不编 token 数),所以返回的条数只会 ≤ 请求次数。
   */
  fun memory(
    apiKey: ApiKey,
    friendId: String,
    characterUid: Long?,
    usages: List<ApiUsage>,
    now: Long = System.currentTimeMillis(),
  ): List<UsageCall> = usages.map { usage ->
    UsageCall(
      timestamp = now,
      keyGroupId = apiKey.id,
      model = apiKey.model,
      chatWindowId = friendId,
      usage = usage,
      // 记忆总结是替这个角色花的钱:角色维度照实记,模型角色标成记忆
      characterId = friendId,
      characterUid = characterUid,
      providerId = UsageProviders.idOf(apiKey.url),
      modelRole = UsageModelRole.MEMORY,
      isStream = false,
    )
  }

  /**
   * API 诊断(「测试连接」):`model_role = diagnostic`。
   *
   * 它真发了一次 chat/completions(要花几 token),但它**不是**任何角色的消费:
   * - `character_id` 留空,否则这笔调试消耗会被算到某个角色头上;
   * - `chat_window_id` 也留空 —— 它不属于任何会话;
   * - [keyGroupId] 是正在测试的那条配置的 id(新建还没保存时为空串 = 未记录)。
   *
   * 结果如何都记:这是唯一一处「失败也落流水」的口径 —— 因为诊断请求的意义就是告诉你链路通不通,
   * 而它无论通不通都已经发出去了;不过没有 usage 时仍然不落库(见 [UsageCall] 的记录策略)。
   */
  fun diagnostic(
    keyGroupId: String?,
    model: String,
    url: String,
    usage: ApiUsage?,
    latencyMs: Long?,
    now: Long = System.currentTimeMillis(),
  ): UsageCall = UsageCall(
    timestamp = now,
    keyGroupId = keyGroupId.orEmpty(),
    model = model,
    chatWindowId = "",
    usage = usage,
    characterId = null,
    characterUid = null,
    providerId = UsageProviders.idOf(url),
    modelRole = UsageModelRole.DIAGNOSTIC,
    latencyMs = latencyMs,
    isStream = false,
  )
}
