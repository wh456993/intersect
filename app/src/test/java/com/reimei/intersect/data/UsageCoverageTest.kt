package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 调用点覆盖表([UsagePlan] 的四个入口 + 角色常量)。
 *
 * 阶段 2 的验收标准里有一条最难用眼睛检查的:「每个实际发出去的请求最多记一条流水,
 * 而且不许串到别的账上」。这里把它拆成三个能跑断言的性质:
 *
 * 1. **角色唯一**:七个角色常量两两不同 —— 否则两路消耗会被同一把 KEY 并进一行;
 * 2. **入口对角**:`chat` / `preModel` / `memory` / `diagnostic` 各自只能产出自己那个角色,
 *    任何一个入口标错角色,统计页上就会多出一笔来历不明的消耗;
 * 3. **旁路安全**:写库抛异常时 [UsageWriter.write] 只返回 false —— 统计坏了不能让聊天崩。
 *
 * 开发者控制台(`DEV_CONSOLE`)与记忆修复(`MEMORY_REPAIR`)不是 [UsagePlan] 的入口
 * (它们记在各自的页面 / 批处理里),但它们的角色同样要在这张表里登记,不可与别人撞车。
 */
class UsageCoverageTest {

  private val usage = ApiUsage(
    promptTokens = 1_000,
    completionTokens = 200,
    cachedTokens = 100,
    totalTokens = 1_200,
  )

  private val apiKey = ApiKey(
    id = "key_1",
    name = "唯一的 KEY",
    model = "deepseek-chat",
    url = "https://api.deepseek.com/v1",
    key = "sk-1",
  )

  /** 覆盖表:所有会落流水的角色。缺一个都算漏了口径。 */
  private val roles = listOf(
    UsageModelRole.CHAT,
    UsageModelRole.MEMORY,
    UsageModelRole.MEMORY_REPAIR,
    UsageModelRole.DEV_CONSOLE,
    UsageModelRole.PRE_MODEL,
    UsageModelRole.DIAGNOSTIC,
    UsageModelRole.UNKNOWN,
  )

  @Test
  fun `七个角色两两不同`() {
    assertEquals(roles.size, roles.toSet().size)
    // 空串 / 大小写变体都不该悄悄混进来
    roles.forEach { role ->
      assertTrue(role.isNotBlank())
      assertEquals(role, role.trim())
      assertEquals(role, role.lowercase())
    }
  }

  @Test
  fun `每个入口只产出自己的角色`() {
    val chat = UsagePlan.chat(apiKey, "friend_a", 1L, usage, 500L, isStream = true)
    val pre = UsagePlan.preModel(apiKey, "friend_a", 1L, usage, 400L)
    val memory = UsagePlan.memory(apiKey, "friend_a", 1L, listOf(usage)).single()
    val diagnostic = UsagePlan.diagnostic("key_1", "deepseek-chat", "https://api.deepseek.com/v1", usage, 300L)

    assertEquals(UsageModelRole.CHAT, chat.modelRole)
    assertEquals(UsageModelRole.PRE_MODEL, pre.modelRole)
    assertEquals(UsageModelRole.MEMORY, memory.modelRole)
    assertEquals(UsageModelRole.DIAGNOSTIC, diagnostic.modelRole)

    // 四个入口同一把 KEY、同一份 usage:四条流水,角色各不相同 —— 谁也并不到谁头上
    val all = listOf(chat, pre, memory, diagnostic)
    assertEquals(4, all.size)
    assertEquals(4, all.map { it.modelRole }.toSet().size)
    // 密钥组相同是因为用户就是共用一条 KEY;分开统计完全靠角色
    assertEquals(1, all.map { it.keyGroupId }.toSet().size)
  }

  @Test
  fun `诊断请求不混进任何角色的账`() {
    val call = UsagePlan.diagnostic("key_1", "deepseek-chat", "https://api.deepseek.com/v1", usage, 300L)
    // 不是角色消费:角色维度与窗口维度都必须留空
    assertNull(call.characterId)
    assertNull(call.characterUid)
    assertEquals("", call.chatWindowId)
    assertEquals(UsageModelRole.DIAGNOSTIC, call.modelRole)
    // 仍然是成功计费的流水(诊断请求本身也花了 token)
    assertEquals(UsageStatus.SUCCESS, call.status)
    assertEquals("api.deepseek.com", call.providerId)
    assertEquals(300L, call.latencyMs)
    // 诊断不走流式
    assertEquals(false, call.isStream)
  }

  @Test
  fun `还没保存的新配置测试连接时密钥组留空`() {
    // 新建 KEY 时还没有 id:留空 = 未记录,不拿 URL 之类的东西去冒充
    val call = UsagePlan.diagnostic(null, "gpt-4o-mini", "https://api.openai.com/v1", usage, 100L)
    assertEquals("", call.keyGroupId)
    assertEquals("api.openai.com", call.providerId)
  }

  @Test
  fun `每个调用点的流水都能定型成一行`() {
    val price = ModelPrice(input = 1.0, cacheRead = 0.1, output = 2.0)
    val calls = listOf(
      UsagePlan.chat(apiKey, "friend_a", 1L, usage, 500L, isStream = true),
      UsagePlan.preModel(apiKey, "friend_a", 1L, usage, 400L),
      UsagePlan.memory(apiKey, "friend_a", 1L, listOf(usage)).single(),
      UsagePlan.diagnostic("key_1", "deepseek-chat", "https://api.deepseek.com/v1", usage, 300L),
    )
    calls.forEach { call ->
      val entry = UsageWriter.build(call, price)
      assertTrue("角色 ${call.modelRole} 的流水没能定型", entry != null)
      assertEquals(call.modelRole, entry!!.modelRole)
      assertEquals(1_200, entry.totalTokens)
      // 缓存写入 / 推理 token 只从服务商 usage 取:这里都是 0,不是猜出来的
      assertEquals(0, entry.cacheWriteTokens)
      assertEquals(0, entry.reasoningTokens)
    }
  }

  @Test
  fun `拿不到 usage 的调用点一条都不写`() {
    val price = ModelPrice(input = 1.0, cacheRead = 0.1, output = 2.0)
    val calls = listOf(
      UsagePlan.chat(apiKey, "friend_a", 1L, null, 500L, isStream = false),
      UsagePlan.preModel(apiKey, "friend_a", 1L, null, 400L),
      UsagePlan.diagnostic("key_1", "deepseek-chat", "https://api.deepseek.com/v1", null, 300L),
    )
    var inserted = 0
    calls.forEach { call ->
      val wrote = UsageWriter.write(UsageWriter.build(call, price)) { inserted++ }
      assertFalse("角色 ${call.modelRole} 没有 usage 却写了流水", wrote)
    }
    assertEquals(0, inserted)
    assertTrue(UsagePlan.memory(apiKey, "friend_a", 1L, emptyList()).isEmpty())
  }

  @Test
  fun `写库失败只返回 false 不向外抛`() {
    val entry = UsageWriter.build(UsagePlan.chat(apiKey, "friend_a", 1L, usage, 500L, isStream = true), ModelPrice(1.0, 0.1, 2.0))!!
    // 统计是旁路:磁盘满 / 库损坏都只让这次记账失败,不能把聊天主流程带走
    assertFalse(UsageWriter.write(entry) { throw IllegalStateException("disk full") })
    // 正常 sink 时返回 true,并且只写一次(一次请求一条流水)
    var count = 0
    assertTrue(UsageWriter.write(entry) { count++ })
    assertEquals(1, count)
    // entry 为 null(没有 usage)时连 sink 都不碰
    assertFalse(UsageWriter.write(null) { count++ })
    assertEquals(1, count)
  }

  @Test
  fun `历史流水缺失的角色记 unknown 而不是猜成 chat`() {
    // 迁移过来的老数据没有 model_role:默认值必须是 unknown,让「不知道」保持可见
    val legacy = UsageCall(
      timestamp = 1_704_164_645_000L,
      keyGroupId = "key_old",
      model = "old-model",
      chatWindowId = "friend_old",
      usage = usage,
    )
    assertEquals(UsageModelRole.UNKNOWN, legacy.modelRole)
    assertEquals(UsageStatus.SUCCESS, legacy.status)
    // 角色卡 / 会话 / 服务商这些当时没记的字段一律留空,不填默认名字
    assertNull(legacy.characterId)
    assertNull(legacy.characterUid)
    assertNull(legacy.conversationId)
    assertNull(legacy.providerId)
    assertNull(legacy.latencyMs)
    assertNull(legacy.isStream)
  }
}
