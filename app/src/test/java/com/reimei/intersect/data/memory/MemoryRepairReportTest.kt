package com.reimei.intersect.data.memory

import com.reimei.intersect.data.PriceConfig
import com.reimei.intersect.data.Pricing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-U3 记忆修复报告的纯逻辑验收:状态机(重启对账 / 能不能再生成)、提示词的硬约束、
 * 报告输入的组成(只给总结正文、不带轮次编号)、费用估算口径(与修复同一套、输出走满上限)。
 *
 * 文件读写、发请求、状态 JSON 都在 [MemoryRepairReport] 的 Android 那一半,这里钉的是
 * 「不需要设备就能算错」的那一层。
 */
class MemoryRepairReportTest {

  private fun micro(from: Int, to: Int, text: String) = MicroSummaryEntity(
    friendId = "f1",
    fromRound = from,
    toRound = to,
    text = text,
    score = 60,
    createdAt = 1L,
  )

  private fun node(from: Int, to: Int, text: String) = NodeSummaryEntity(
    friendId = "f1",
    fromRound = from,
    toRound = to,
    text = text,
    createdAt = 1L,
  )

  private fun backup(micros: List<MicroSummaryEntity> = emptyList(), nodes: List<NodeSummaryEntity> = emptyList()) =
    MemoryRepair.Backup("f1", 1L, micros, nodes, null)

  // ── 状态机 ──

  @Test
  fun `重启时生成中拉回待处理 其它状态原样`() {
    assertEquals(
      MemoryRepairReport.Status.PENDING,
      MemoryRepairReport.Status.resetOnStart(MemoryRepairReport.Status.GENERATING),
    )
    listOf(
      MemoryRepairReport.Status.NONE,
      MemoryRepairReport.Status.PENDING,
      MemoryRepairReport.Status.DONE,
      MemoryRepairReport.Status.FAILED,
    ).forEach { status ->
      assertEquals(status, MemoryRepairReport.Status.resetOnStart(status))
    }
  }

  @Test
  fun `待处理与生成失败可以发起生成 其它不行`() {
    assertTrue(MemoryRepairReport.Status.canGenerate(MemoryRepairReport.Status.PENDING))
    assertTrue(MemoryRepairReport.Status.canGenerate(MemoryRepairReport.Status.FAILED))
    assertFalse(MemoryRepairReport.Status.canGenerate(MemoryRepairReport.Status.GENERATING))
    assertFalse(MemoryRepairReport.Status.canGenerate(MemoryRepairReport.Status.DONE))
    assertFalse(MemoryRepairReport.Status.canGenerate(MemoryRepairReport.Status.NONE))
  }

  @Test
  fun `待处理与生成中才算还欠着报告 此时快照受保护`() {
    assertTrue(MemoryRepairReport.Status.pending(MemoryRepairReport.Status.PENDING))
    assertTrue(MemoryRepairReport.Status.pending(MemoryRepairReport.Status.GENERATING))
    assertFalse(MemoryRepairReport.Status.pending(MemoryRepairReport.Status.DONE))
    assertFalse(MemoryRepairReport.Status.pending(MemoryRepairReport.Status.FAILED))
    assertFalse(MemoryRepairReport.Status.pending(MemoryRepairReport.Status.NONE))
  }

  @Test
  fun `状态对象只有有任务 id 且非 none 时才算有效`() {
    assertFalse(MemoryRepairReport.State().active)
    assertFalse(MemoryRepairReport.State(taskId = "t1", status = MemoryRepairReport.Status.NONE).active)
    assertTrue(MemoryRepairReport.State(taskId = "t1", status = MemoryRepairReport.Status.PENDING).active)
  }

  // ── 提示词硬约束 ──

  @Test
  fun `提示词要求大白话 并要求无变化写无需调整 拿不准写无法确认`() {
    val prompt = MemoryRepairReport.PROMPT
    assertTrue(prompt.contains("大白话"))
    assertTrue(prompt.contains("无需调整"))
    assertTrue(prompt.contains("无法确认"))
  }

  @Test
  fun `提示词禁止输出内部概念`() {
    val prompt = MemoryRepairReport.PROMPT
    listOf("权重", "token", "数据库", "表", "字段", "向量", "索引", "检索过程").forEach {
      assertTrue("提示词里必须点名禁止「$it」", prompt.contains(it))
    }
    assertTrue(prompt.contains("第几轮"))
    assertTrue(prompt.contains("编号"))
  }

  // ── 报告输入 ──

  @Test
  fun `报告输入只给前后两份总结正文 不带轮次编号`() {
    val before = backup(
      micros = listOf(micro(1, 20, "整理前微总结甲"), micro(21, 40, "整理前微总结乙")),
      nodes = listOf(node(1, 60, "整理前主线")),
    )
    val after = backup(
      micros = listOf(micro(1, 20, "整理后微总结甲")),
      nodes = listOf(node(1, 60, "整理后主线")),
    )
    val content = MemoryRepairReport.userContent(before, after)
    assertTrue(content.contains("【整理前的记忆】"))
    assertTrue(content.contains("【整理后的记忆】"))
    listOf("整理前微总结甲", "整理前微总结乙", "整理前主线", "整理后微总结甲", "整理后主线").forEach {
      assertTrue("缺了正文:$it", content.contains(it))
    }
    // 轮次区间一个字都不该进报告请求(模型只会照着说「第几轮」)
    assertFalse(content.contains("1-20"))
    assertFalse(content.contains("21-40"))
    assertFalse(content.contains("1-60"))
    assertFalse(content.contains("轮"))
  }

  @Test
  fun `空快照写无 不产生空段`() {
    val content = MemoryRepairReport.userContent(backup(), backup())
    assertEquals(2, Regex("(无)|\\(无\\)").findAll(content).count())
  }

  @Test
  fun `输入 token 随正文变长而增加 且始终为正`() {
    val small = MemoryRepairReport.inputTokens(backup(), backup())
    val big = MemoryRepairReport.inputTokens(
      backup(
        micros = listOf(micro(1, 20, "海".repeat(200))),
        nodes = listOf(node(1, 60, "浪".repeat(120))),
      ),
      backup(
        micros = listOf(micro(1, 20, "潮".repeat(200))),
      ),
    )
    assertTrue(small > 0)
    assertTrue(big > small)
  }

  @Test
  fun `修复前的输入估算按两份同样体量算`() {
    val one = MemoryRepairReport.estimatedInputTokens(listOf("海".repeat(100)))
    val two = MemoryRepairReport.estimatedInputTokens(listOf("海".repeat(100), "浪".repeat(100)))
    assertTrue(one > 0)
    assertTrue(two > one)
    // 空白正文与空列表同一口径(只有提示词与协议余量)
    assertEquals(
      MemoryRepairReport.estimatedInputTokens(emptyList()),
      MemoryRepairReport.estimatedInputTokens(listOf(" ", "")),
    )
  }

  // ── 费用估算 ──

  @Test
  fun `报告费与修复费同一口径 输出按 1024 token 上限算`() {
    assertEquals(1024, MemoryRepairReport.MAX_TOKENS)
    val config = PriceConfig()
    val price = Pricing.DEFAULT_PRICES.getValue("deepseek-flash")
    val inputTokens = 1500
    val expected = inputTokens / Pricing.TOKENS_PER_UNIT * price.input +
      MemoryRepairReport.MAX_TOKENS / Pricing.TOKENS_PER_UNIT * price.output
    assertEquals(expected, MemoryRepairReport.estimateCost(config, "deepseek-flash", inputTokens), 1e-12)
    assertTrue(MemoryRepairReport.estimateCost(config, "deepseek-flash", inputTokens) > 0.0)
    // 单价未知的模型算 0(与修复 / 统计页一致,不编价)
    assertEquals(0.0, MemoryRepairReport.estimateCost(config, "没听说过的模型", inputTokens), 0.0)
  }
}
