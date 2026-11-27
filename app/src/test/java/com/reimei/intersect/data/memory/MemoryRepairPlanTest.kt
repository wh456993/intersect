package com.reimei.intersect.data.memory

import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.PriceConfig
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 记忆修复的纯逻辑契约:分批计划、输入量估算、价格估算。
 *
 * 不做的事:数据库、文件、网络都在 [MemoryRepair] 的 suspend 部分(要 Context / 真机),
 * 这里只钉「不需要 Android 就能错」的那一层 —— 分批边界、次数、估价口径。
 */
class MemoryRepairPlanTest {

  private val role = User(id = "friend_1", name = "角色", avatar = 0)

  /** 造 [rounds] 轮完整对话(每条用户消息后面跟一条角色回复)。 */
  private fun messages(rounds: Int): List<Msg> =
    (1..rounds).flatMap { listOf(Msg(User.Me, "用户第 $it 句"), Msg(role, "角色第 $it 句")) }

  @Test
  fun `没有轮次时没有计划`() {
    assertNull(MemoryRepair.plan(emptyList()))
    // 只有系统消息(角色卡背景)也算没有轮次
    assertNull(MemoryRepair.plan(listOf(Msg(User.Me, "背景", system = true))))
  }

  @Test
  fun `不足一轮的批次也照算`() {
    val plan = requireNotNull(MemoryRepair.plan(messages(19)))
    assertEquals(19, plan.totalRounds)
    assertEquals(1, plan.batches.size)
    assertEquals(1, plan.batches.single().fromRound)
    assertEquals(19, plan.batches.single().toRound)
    // 一条微总结凑不出大总结(要 3 条)
    assertEquals(0, plan.nodes.size)
    assertEquals(1, plan.calls)
  }

  @Test
  fun `按 MICRO_EVERY_ROUNDS 分批并按 MICRO_PER_NODE 压大总结`() {
    val every = MemoryPipeline.MICRO_EVERY_ROUNDS
    val per = MemoryPipeline.MICRO_PER_NODE

    val one = requireNotNull(MemoryRepair.plan(messages(every)))
    assertEquals(1, one.batches.size)
    assertEquals(0, one.nodes.size)
    assertEquals(1, one.calls)

    val three = requireNotNull(MemoryRepair.plan(messages(every * per)))
    assertEquals(3, three.batches.size)
    assertEquals(listOf(1, every + 1, every * 2 + 1), three.batches.map { it.fromRound })
    assertEquals(listOf(every, every * 2, every * 3), three.batches.map { it.toRound })
    assertEquals(1, three.nodes.size)
    assertEquals(1, three.nodes.single().fromRound)
    assertEquals(every * per, three.nodes.single().toRound)
    assertEquals(4, three.calls)

    // 4 批 → 只压 1 条大总结(剩下 1 批留着,与实时流水线一致:不够 3 条不硬凑)
    val four = requireNotNull(MemoryRepair.plan(messages(every * 4 - 1)))
    assertEquals(4, four.batches.size)
    assertEquals(19, four.batches.last().count)
    assertEquals(1, four.nodes.size)
    assertEquals(5, four.calls)
  }

  @Test
  fun `系统消息不计入轮次`() {
    val withSystem = listOf(
      Msg(User.Me, "背景", system = true),
      Msg(User.Me, "你好"),
      Msg(role, "在"),
      Msg(User.Me, "通知", system = true),
    )
    val plan = requireNotNull(MemoryRepair.plan(withSystem))
    assertEquals(1, plan.totalRounds)
  }

  @Test
  fun `输出上限等于各次请求的 max_tokens 之和`() {
    val plan = requireNotNull(MemoryRepair.plan(messages(MemoryPipeline.MICRO_EVERY_ROUNDS * 3), maxTokens = 250))
    val microOut = MicroSummarizer.requestMaxTokens(250)
    assertEquals(microOut * 3 + MemoryRepairDraft.NODE_REQUEST_MAX_TOKENS, plan.outputTokens)
    assertTrue("输入估算应当为正数", plan.inputTokens > 0)
  }

  @Test
  fun `正文上限被夹在允许区间内`() {
    assertEquals(MicroSummarizer.MIN_TOKENS, requireNotNull(MemoryRepair.plan(messages(3), maxTokens = 1)).maxTokens)
    assertEquals(MicroSummarizer.MAX_TOKENS, requireNotNull(MemoryRepair.plan(messages(3), maxTokens = 99_999)).maxTokens)
  }

  @Test
  fun `估价按单价折算且未知模型为零`() {
    val plan = requireNotNull(MemoryRepair.plan(messages(MemoryPipeline.MICRO_EVERY_ROUNDS * 3)))
    val config = PriceConfig()
    val price = Pricing.DEFAULT_PRICES.getValue("deepseek-flash")
    val expected = plan.inputTokens / Pricing.TOKENS_PER_UNIT * price.input +
      plan.outputTokens / Pricing.TOKENS_PER_UNIT * price.output
    assertEquals(expected, MemoryRepair.estimateCost(config, "deepseek-flash", plan), 1e-12)
    assertTrue(MemoryRepair.estimateCost(config, "deepseek-flash", plan) > 0.0)
    // 单价未知的模型算出来是 0:与统计页一致,不编价
    assertEquals(0.0, MemoryRepair.estimateCost(config, "没听说过的模型", plan), 0.0)
  }
}
