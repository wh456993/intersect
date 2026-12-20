package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 统计写入的唯一入口([UsageWriter])的单元测试。
 *
 * 盯住两件事:
 * 1. **金额口径**:`cost`(旧列)、`estimated_*`(统一估算)、`original_* / fx_rate`(原始币种)
 *    三组数必须能对上,而且 `cost` 与 v1 的 [Pricing.costInCny] 完全一致 —— 否则老统计页的数字会飘;
 * 2. **绝不抛异常**:计价也好、落库也好,任何一步出错都只能返回 false,不能把异常扔回聊天主流程。
 */
class UsageWriterTest {
  private val price = ModelPrice(input = 2.0, cacheRead = 0.5, output = 8.0)
  private val usdPrice = ModelPrice(
    input = 1.0,
    cacheRead = 0.1,
    output = 2.0,
    currency = Pricing.CURRENCY_USD,
  )

  /** 100 万输入(其中 40 万命中缓存)、50 万输出。 */
  private val usage = ApiUsage(
    promptTokens = 1_000_000,
    completionTokens = 500_000,
    cachedTokens = 400_000,
    totalTokens = 1_500_000,
  )

  private fun call(
    usage: ApiUsage? = this.usage,
    characterId: String? = "friend_a",
    characterUid: Long? = 3L,
    providerId: String? = UsageProviders.idOf("https://api.deepseek.com/v1"),
    modelRole: String = UsageModelRole.CHAT,
    latencyMs: Long? = 1_200L,
    isStream: Boolean? = false,
  ) = UsageCall(
    timestamp = 1_704_164_645_000L,
    keyGroupId = "key_1",
    model = "deepseek-flash",
    chatWindowId = "friend_a",
    usage = usage,
    characterId = characterId,
    characterUid = characterUid,
    providerId = providerId,
    modelRole = modelRole,
    latencyMs = latencyMs,
    isStream = isStream,
  )

  @Test
  fun `人民币模型的三组金额互相自洽`() {
    val entry = UsageWriter.build(call(), price)!!
    // (100万-40万)*2 + 40万*0.5 + 50万*8 = 1.2 + 0.2 + 4.0 = 5.4 元
    assertEquals(5.4, entry.originalAmount!!, 1e-9)
    assertEquals(Pricing.CURRENCY_CNY, entry.originalCurrency)
    assertEquals(1.0, entry.fxRate!!, 1e-9)
    assertEquals(5.4, entry.estimatedAmount, 1e-9)
    assertEquals(Pricing.CURRENCY_CNY, entry.estimatedCurrency)
  }

  @Test
  fun `cost 与旧口径完全一致`() {
    val entry = UsageWriter.build(call(), price)!!
    val legacy = Pricing.costInCny(
      price = price,
      promptTokens = usage.promptTokens,
      cachedTokens = usage.cachedTokens,
      completionTokens = usage.completionTokens,
    )
    assertEquals(legacy, entry.cost, 1e-12)
    assertEquals(legacy, entry.estimatedAmount, 1e-12)
  }

  @Test
  fun `美元模型记录原始金额与换算汇率`() {
    val entry = UsageWriter.build(call(), usdPrice, usdToCny = 7.5)!!
    // (60万*1 + 40万*0.1 + 50万*2) / 100万 = 0.6 + 0.04 + 1.0 = 1.64 美元
    assertEquals(1.64, entry.originalAmount!!, 1e-9)
    assertEquals(Pricing.CURRENCY_USD, entry.originalCurrency)
    assertEquals(7.5, entry.fxRate!!, 1e-9)
    assertEquals(1.64 * 7.5, entry.estimatedAmount, 1e-9)
    assertEquals(1.64 * 7.5, entry.cost, 1e-9)
    assertEquals(Pricing.CURRENCY_CNY, entry.estimatedCurrency)
  }

  @Test
  fun `未知单价的模型金额为零而不是瞎猜`() {
    val entry = UsageWriter.build(call(), Pricing.UNKNOWN_PRICE)!!
    assertEquals(0.0, entry.cost, 0.0)
    assertEquals(0.0, entry.estimatedAmount, 0.0)
    assertEquals(0.0, entry.originalAmount!!, 0.0)
    assertEquals(Pricing.CURRENCY_CNY, entry.estimatedCurrency)
  }

  @Test
  fun `缓存数比输入总量还大时不会算出负费用`() {
    val odd = ApiUsage(
      promptTokens = 1_000,
      completionTokens = 0,
      cachedTokens = 5_000,
      totalTokens = 1_000,
    )
    val entry = UsageWriter.build(call(usage = odd), price)!!
    assertEquals(1_000, entry.cachedTokens) // 收敛到输入总量
    // 全部按缓存价:1000 * 0.5 / 100万
    assertEquals(0.0005, entry.cost, 1e-12)
    assertTrue(entry.cost >= 0.0)
  }

  @Test
  fun `缓存写入与推理 token 只记录不计费`() {
    val base = UsageWriter.build(call(), price)!!
    val withExtras = ApiUsage(
      promptTokens = usage.promptTokens,
      completionTokens = usage.completionTokens,
      cachedTokens = usage.cachedTokens,
      totalTokens = usage.totalTokens,
      cacheWriteTokens = 123_456,
      reasoningTokens = 7_890,
    )
    val extra = UsageWriter.build(call(usage = withExtras), price)!!
    assertEquals(base.cost, extra.cost, 0.0)
    assertEquals(123_456, extra.cacheWriteTokens)
    assertEquals(7_890, extra.reasoningTokens)
  }

  @Test
  fun `没有 usage 就不落假流水`() {
    assertNull(UsageWriter.build(call(usage = null), price))
    assertFalse(UsageWriter.write(null) { error("不该被调用") })
  }

  @Test
  fun `落库成功时返回 true`() {
    val entry = UsageWriter.build(call(), price)!!
    var received: UsageEntry? = null
    assertTrue(UsageWriter.write(entry) { received = it })
    assertEquals(entry, received)
  }

  @Test
  fun `落库抛异常时不向调用方抛出`() {
    val entry = UsageWriter.build(call(), price)!!
    val ok = UsageWriter.write(entry) { throw IllegalStateException("磁盘满了") }
    assertFalse(ok)
  }

  @Test
  fun `流式标记与延迟为空时不伪造`() {
    val unknown = UsageWriter.build(call(latencyMs = null, isStream = null), price)!!
    assertNull(unknown.latencyMs)
    assertNull(unknown.isStream)

    val streaming = UsageWriter.build(call(latencyMs = 900L, isStream = true), price)!!
    assertEquals(900L, streaming.latencyMs)
    assertEquals(1, streaming.isStream)

    val notStreaming = UsageWriter.build(call(isStream = false), price)!!
    assertEquals(0, notStreaming.isStream)

    // 负值视为无意义,按未记录处理
    assertNull(UsageWriter.build(call(latencyMs = -5L), price)!!.latencyMs)
  }

  @Test
  fun `缺省的角色与会话字段是空串而不是编出来的值`() {
    val entry = UsageWriter.build(
      call(characterId = null, characterUid = null, providerId = null),
      price,
    )!!
    assertEquals("", entry.characterId)
    assertNull(entry.characterUid)
    assertEquals("", entry.conversationId)
    assertEquals("", entry.providerId)
  }

  @Test
  fun `新流水的状态与模型角色照实写`() {
    val entry = UsageWriter.build(
      call(modelRole = UsageModelRole.MEMORY_REPAIR),
      price,
    )!!
    assertEquals(UsageModelRole.MEMORY_REPAIR, entry.modelRole)
    assertEquals(UsageStatus.SUCCESS, entry.status)
  }

  @Test
  fun `服务商标识按域名取,取不到就留空`() {
    assertEquals("api.deepseek.com", UsageProviders.idOf("https://api.deepseek.com/v1"))
    assertEquals("dashscope.aliyuncs.com", UsageProviders.idOf("https://DashScope.aliyuncs.com/compatible-mode/v1"))
    assertEquals("", UsageProviders.idOf(""))
    assertEquals("", UsageProviders.idOf(null))
    assertEquals("", UsageProviders.idOf("不是一个地址"))
  }
}
