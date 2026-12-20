package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 记忆总结的记账口径([UsagePlan.memory] + [MemorySummaryResult.Ok.usages])。
 *
 * 记忆这条链路最容易出的错不是「漏记一次」而是**次数算错**:
 * - 一次总结最多发两次请求(第一次总结 + 超长时的二次压缩),两次都要落流水;
 * - 合并成一条 = 两次请求记成一次;
 * - 只记第一次 = 二次压缩的钱凭空消失。
 *
 * 所以这里盯的是「条数 == 实际请求次数」与「每条各自独立」,而不是金额算得对不对
 * (那是 [UsageWriterTest] 的事)。
 */
class MemoryUsageTest {

  private val apiKey = ApiKey(
    id = "key_mem",
    name = "记忆",
    model = "deepseek-chat",
    url = "https://api.deepseek.com/v1",
    key = "sk-mem",
  )

  /** 第一次总结的用量。 */
  private val first = ApiUsage(
    promptTokens = 3_000,
    completionTokens = 500,
    cachedTokens = 0,
    totalTokens = 3_500,
  )

  /** 二次压缩的用量:输入短、输出更短,与第一次必须能分辨。 */
  private val second = ApiUsage(
    promptTokens = 800,
    completionTokens = 200,
    cachedTokens = 0,
    totalTokens = 1_000,
  )

  @Test
  fun `两次请求记两条流水`() {
    val calls = UsagePlan.memory(apiKey, "friend_a", 9L, listOf(first, second))
    assertEquals(2, calls.size)
    // 逐条对应,不是合并成一个合计
    assertEquals(listOf(first, second), calls.map { it.usage })
  }

  @Test
  fun `一次请求只记一条`() {
    val calls = UsagePlan.memory(apiKey, "friend_a", 9L, listOf(first))
    assertEquals(1, calls.size)
    assertEquals(first, calls.single().usage)
  }

  @Test
  fun `没有 usage 时一条都不记`() {
    // 服务商没回 usage(或压根没发出请求):不编 token、不写 0 元假账
    assertTrue(UsagePlan.memory(apiKey, "friend_a", 9L, emptyList()).isEmpty())
  }

  @Test
  fun `记忆流水标 memory 角色且归属这个角色`() {
    val call = UsagePlan.memory(apiKey, "friend_a", 9L, listOf(first)).single()
    assertEquals(UsageModelRole.MEMORY, call.modelRole)
    assertEquals("key_mem", call.keyGroupId)
    assertEquals("deepseek-chat", call.model)
    assertEquals("api.deepseek.com", call.providerId)
    // 记忆是替这个角色花的钱:角色维度照实记,但会话窗口也照实填
    assertEquals("friend_a", call.characterId)
    assertEquals(9L, call.characterUid)
    assertEquals("friend_a", call.chatWindowId)
    // 记忆总结不做流式
    assertEquals(false, call.isStream)
    // 记忆这条链路没有延迟口径,不能被随手填成 0
    assertNull(call.latencyMs)
  }

  @Test
  fun `记忆与记忆修复是两个角色 不会并账`() {
    // 重建记忆走 MEMORY_REPAIR:同一把 KEY 下两种角色必须分开,否则「总结花多少」与
    // 「重建花多少」就混成一条了
    assertNotEquals(UsageModelRole.MEMORY, UsageModelRole.MEMORY_REPAIR)
  }

  @Test
  fun `两条流水各自独立计价`() {
    val price = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
    val calls = UsagePlan.memory(apiKey, "friend_a", 9L, listOf(first, second))
    val entries = calls.map { UsageWriter.build(it, price)!! }
    // 3000×2 + 500×8 = 0.006 + 0.004 = 0.010 元
    assertEquals(0.010, entries[0].estimatedAmount, 1e-9)
    // 800×2 + 200×8 = 0.0016 + 0.0016 = 0.0032 元
    assertEquals(0.0032, entries[1].estimatedAmount, 1e-9)
    // 合并成一条再算会得到 0.010 + 0.0032 = 0.0132 —— 金额看着一样,但请求次数被吃掉了,
    // 所以条数必须分开(上面已断言 count),这里再确认两条的 token 数没有被加到一起
    assertEquals(3_500, entries[0].totalTokens)
    assertEquals(1_000, entries[1].totalTokens)
  }

  @Test
  fun `总结结果默认只带第一次的用量`() {
    // 老调用方按单个 usage 字段看;新调用方按 usages 逐条落
    val ok = MemorySummaryResult.Ok(text = "记忆正文", actualTokens = 120, usage = first)
    assertEquals(listOf(first), ok.usages)

    val both = MemorySummaryResult.Ok(
      text = "记忆正文",
      actualTokens = 120,
      usage = first,
      usages = listOf(first, second),
    )
    assertEquals(2, both.usages.size)
    // 兼容字段仍然只指第一次,不会被悄悄改成「合计」
    assertEquals(first, both.usage)
  }

  @Test
  fun `总结失败时没有任何用量可记`() {
    val fail = MemorySummaryResult.Fail("接口地址不对")
    assertEquals("接口地址不对", fail.message)
    // Fail 里没有 usage/ usages 字段 —— 失败请求不落流水是编译期就保证的
    assertTrue(fail !is MemorySummaryResult.Ok)
  }
}
