package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 流式响应里的 usage 处理规则([StreamUsage])。
 *
 * 这一块的三个判断都很容易写错、而且错了之后**看不出来**:
 * 1. 终止判定:`[DONE]` 是唯一「说完了」的信号。把半途的帧当成结束,回复会静默截断;
 *    反过来永远认不出结束,一次请求就会一直挂在读取超时上;
 * 2. usage 合并:OpenAI 兼容接口把 usage 单独放在倒数第二帧(`choices` 为空),
 *    各家又会重复给 / 只给一次,合错了要么把真值抹成 null,要么把 0 当成真值记进账单;
 * 3. `stream_options` 被拒的判定:只认 4xx 且错误文本里点了这个参数的名字 ——
 *    判宽了会把鉴权失败、额度不足也重发一次,那是白花钱。
 *
 * 这些都刻意抽成纯函数(不碰网络、不碰 org.json),所以能在 JVM 单测里直接盯。
 */
class StreamingUsageTest {

  private val usage = ApiUsage(
    promptTokens = 1_000,
    completionTokens = 200,
    cachedTokens = 0,
    totalTokens = 1_200,
  )

  @Test
  fun `DONE 是唯一终止标记且容忍前后空白`() {
    assertTrue(StreamUsage.isDone("[DONE]"))
    assertTrue(StreamUsage.isDone("  [DONE]  "))
    assertTrue(StreamUsage.isDone("\n[DONE]\n"))
  }

  @Test
  fun `普通帧与空帧都不是终止标记`() {
    assertFalse(StreamUsage.isDone(""))
    assertFalse(StreamUsage.isDone(" "))
    assertFalse(StreamUsage.isDone("{\"choices\":[{\"delta\":{\"content\":\"完\"}}]}"))
    // 只是个巧合的正文内容,不能当成结束
    assertFalse(StreamUsage.isDone("DONE"))
    assertFalse(StreamUsage.isDone("[done]"))
  }

  @Test
  fun `后到的 usage 覆盖先到的`() {
    val later = usage.copy(completionTokens = 400, totalTokens = 1_400)
    assertEquals(later, StreamUsage.merge(usage, later))
  }

  @Test
  fun `空帧不会抹掉已有的 usage`() {
    // 末帧(choices 为空、没有 usage)在后面到 —— 真值不能被它清掉
    assertEquals(usage, StreamUsage.merge(usage, null))
    assertEquals(usage, StreamUsage.merge(usage, incoming = null))
  }

  @Test
  fun `先来空帧后到真值仍然记得住`() {
    assertEquals(usage, StreamUsage.merge(null, usage))
  }

  @Test
  fun `从没收到 usage 就一直是 null`() {
    // 关键口径:拿不到就是 null,不能补成 0 token 的假 usage
    assertNull(StreamUsage.merge(null, null))
  }

  @Test
  fun `服务商因不认 stream_options 而回 400 时才判定可重发`() {
    assertTrue(
      StreamUsage.rejectsStreamOptions(
        400,
        "Unrecognized request argument supplied: stream_options",
      )
    )
    assertTrue(
      StreamUsage.rejectsStreamOptions(422, "unknown parameter: stream_options.include_usage")
    )
    assertTrue(StreamUsage.rejectsStreamOptions(400, "INVALID_ARGUMENT: include_usage"))
  }

  @Test
  fun `鉴权与额度类错误不重发`() {
    // 4xx 但不是参数问题:重发只会白花一次钱
    assertFalse(StreamUsage.rejectsStreamOptions(401, "Invalid API key"))
    assertFalse(StreamUsage.rejectsStreamOptions(402, "Insufficient balance"))
    assertFalse(StreamUsage.rejectsStreamOptions(429, "rate limit exceeded"))
    // 提到了 stream_options 但不是 4xx(例如网关 500):重发解决不了
    assertFalse(StreamUsage.rejectsStreamOptions(500, "upstream error: stream_options not supported"))
    assertFalse(StreamUsage.rejectsStreamOptions(0, "stream_options"))
  }

  @Test
  fun `合并后的 usage 交给计价时口径与普通请求一致`() {
    // 流式与非流式只有「怎么拿到 usage」不同,拿到之后怎么算钱必须是同一套
    val price = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
    val merged = StreamUsage.merge(null, usage)
    val chat = UsageCall(
      timestamp = 1_704_164_645_000L,
      keyGroupId = "key_1",
      model = "deepseek-chat",
      chatWindowId = "friend_a",
      usage = merged,
      characterId = "friend_a",
      modelRole = UsageModelRole.CHAT,
      latencyMs = 3_000L,
      isStream = true,
    )
    val entry = UsageWriter.build(chat, price)!!
    // 1000 输入 × 2 + 200 输出 × 8 = 0.002 + 0.0016 元
    assertEquals(0.0036, entry.estimatedAmount, 1e-9)
    assertEquals(1, entry.isStream)
    assertEquals(1_200, entry.totalTokens)
  }

  @Test
  fun `流式拿不到 usage 时不落流水`() {
    val chat = UsageCall(
      timestamp = 1L,
      keyGroupId = "key_1",
      model = "deepseek-chat",
      chatWindowId = "friend_a",
      usage = StreamUsage.merge(null, null),
      modelRole = UsageModelRole.CHAT,
      isStream = true,
    )
    assertNull(UsageWriter.build(chat, ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)))
  }

  // ── usage 归一(apiUsageOf):流式末帧与非流式响应共用同一套解释规则 ──

  @Test
  fun `一个 token 数都没有时判定为没给 usage`() {
    // "usage": {} 或不含数字的 usage:这次消耗无法计量,不能当 0 消耗记
    assertNull(
      apiUsageOf(
        prompt = null,
        completion = null,
        cachedOpenAi = null,
        cachedDeepSeek = null,
        total = null,
        cacheWrite = null,
        reasoning = null,
      )
    )
  }

  @Test
  fun `缺 total 时用 prompt 加 completion 求和`() {
    val normalized = apiUsageOf(
      prompt = 1_000,
      completion = 200,
      cachedOpenAi = null,
      cachedDeepSeek = null,
      total = null,
      cacheWrite = null,
      reasoning = null,
    )!!
    assertEquals(1_200, normalized.totalTokens)
  }

  @Test
  fun `两种缓存命中写法都认 且不超过输入总数`() {
    val openAi = apiUsageOf(1_000, 200, cachedOpenAi = 400, cachedDeepSeek = null, total = 1_200, cacheWrite = null, reasoning = null)!!
    assertEquals(400, openAi.cachedTokens)
    val deepSeek = apiUsageOf(1_000, 200, cachedOpenAi = null, cachedDeepSeek = 300, total = 1_200, cacheWrite = null, reasoning = null)!!
    assertEquals(300, deepSeek.cachedTokens)
    // 服务商给错(缓存数比输入还多):夹回输入总数,否则计价会出现负的输入费
    val broken = apiUsageOf(100, 10, cachedOpenAi = 900, cachedDeepSeek = null, total = 110, cacheWrite = null, reasoning = null)!!
    assertEquals(100, broken.cachedTokens)
  }

  @Test
  fun `显式给的 0 保持为 0`() {
    val normalized = apiUsageOf(1_000, 0, cachedOpenAi = 0, cachedDeepSeek = null, total = 1_000, cacheWrite = 0, reasoning = 0)!!
    assertEquals(0, normalized.completionTokens)
    assertEquals(1_000, normalized.totalTokens)
    assertEquals(0, normalized.reasoningTokens)
  }

  @Test
  fun `缓存写入与推理 token 照实记录`() {
    val normalized = apiUsageOf(1_000, 200, cachedOpenAi = null, cachedDeepSeek = null, total = 1_200, cacheWrite = 500, reasoning = 150)!!
    assertEquals(500, normalized.cacheWriteTokens)
    assertEquals(150, normalized.reasoningTokens)
  }
}
