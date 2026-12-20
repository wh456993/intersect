package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 前置模型的记账口径([UsagePlan.preModel])。
 *
 * 这里盯的是一个很容易出错、又很难在真机上看出来的约定:
 * 前置模型可以**跟主模型共用同一条 KEY**。那种情况下两条流水会拥有完全相同的
 * `key_group_id` / `model` / `provider_id`,唯一能把它们分开的就是 `model_role` ——
 * 一旦哪个调用点忘了标角色(或标成 chat),前置模型的消耗就会静默并进主模型的账里,
 * 统计页上「聊天花了多少」直接失真。
 */
class PreModelUsageTest {
  private val usage = ApiUsage(
    promptTokens = 1_200,
    completionTokens = 300,
    cachedTokens = 0,
    totalTokens = 1_500,
  )

  /** 主模型用的配置。 */
  private val mainKey = ApiKey(
    id = "key_main",
    name = "主模型",
    model = "deepseek-chat",
    url = "https://api.deepseek.com/v1",
    key = "sk-main",
  )

  /** 单独给前置模型配的一条便宜模型。 */
  private val cheapKey = ApiKey(
    id = "key_cheap",
    name = "前置模型",
    model = "deepseek-flash",
    url = "https://api.deepseek.com/v1",
    key = "sk-cheap",
  )

  @Test
  fun `前置模型记成 pre_model 角色而不是 chat`() {
    val call = UsagePlan.preModel(cheapKey, "friend_a", 7L, usage, 900L)
    assertEquals(UsageModelRole.PRE_MODEL, call.modelRole)
    assertTrue(call.modelRole != UsageModelRole.CHAT)
  }

  @Test
  fun `前置模型的密钥组 模型 服务商都取自它自己那条配置`() {
    val call = UsagePlan.preModel(cheapKey, "friend_a", 7L, usage, 900L)
    assertEquals("key_cheap", call.keyGroupId)
    assertEquals("deepseek-flash", call.model)
    assertEquals("api.deepseek.com", call.providerId)
    // 前置模型不做流式(见 PreModelEngine):这个字段不能靠调用点随手填
    assertEquals(false, call.isStream)
    assertEquals(900L, call.latencyMs)
  }

  @Test
  fun `共用同一条 KEY 时前置与主模型靠角色区分`() {
    // 同一个 ApiKey 既跑主模型又跑前置:两条流水的 key_group_id 必须相同,靠 model_role 分开
    val chat = UsagePlan.chat(cheapKey, "friend_a", 7L, usage, 1_000L, isStream = true)
    val pre = UsagePlan.preModel(cheapKey, "friend_a", 7L, usage, 900L)
    assertEquals(chat.keyGroupId, pre.keyGroupId)
    assertEquals(chat.model, pre.model)
    assertTrue(chat.modelRole != pre.modelRole)
    assertEquals(UsageModelRole.CHAT, chat.modelRole)
    assertEquals(UsageModelRole.PRE_MODEL, pre.modelRole)
  }

  @Test
  fun `前置模型拿不到 usage 时不落流水`() {
    val call = UsagePlan.preModel(cheapKey, "friend_a", 7L, usage = null, latencyMs = 900L)
    // 记录策略:没有 usage 就不算账 —— 不编 token 数、不写 0 元假账
    assertNull(UsageWriter.build(call, ModelPrice(input = 1.0, cacheRead = 0.1, output = 2.0)))
  }

  @Test
  fun `前置模型的金额只算它自己那次请求`() {
    val price = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
    val entry = UsageWriter.build(UsagePlan.preModel(cheapKey, "friend_a", 7L, usage, 900L), price)!!
    // 1200 输入(无缓存命中) × 2 + 300 输出 × 8 = 0.0024 + 0.0024 元
    assertEquals(0.0048, entry.estimatedAmount, 1e-9)
    assertEquals(UsageModelRole.PRE_MODEL, entry.modelRole)
    assertEquals(1_500, entry.totalTokens)
  }

  @Test
  fun `主模型没有 apiKey 时角色仍是 chat 且密钥组留空`() {
    val call = UsagePlan.chat(null, "friend_a", null, usage, 100L, isStream = false)
    assertEquals(UsageModelRole.CHAT, call.modelRole)
    assertEquals("", call.keyGroupId)
    assertEquals("", call.model)
    // 角色卡维度:会话对方就是这次消耗归属的角色
    assertEquals("friend_a", call.characterId)
  }

  @Test
  fun `前置模型的有效配置校验与其他入口同口径`() {
    // 空 KEY / 空模型 / 非 http(s) 地址都不该发出请求(那些请求注定失败,更无从记账)
    assertFalse(ApiKey.isUrlOk(""))
    assertTrue(ApiKey.isUrlOk("https://api.deepseek.com/v1"))
  }
}
