package com.reimei.intersect.search

import com.reimei.intersect.data.TokenEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1 动态记忆「取数与裁切」的纯逻辑验收:最多 3 条、每条 240 字、总预算 1024 token
 * (超出按最低分优先砍)、去重、剔除与固定快照重复的正文、注入块里没有内部元信息。
 */
class DynamicMemoryTest {

  private fun pick(uid: String, text: String, score: Double, source: String = "memory_micro") =
    DynamicMemory.Pick(uid = uid, text = text, score = score, source = source)

  @Test
  fun `最多取三条 按分数从高到低`() {
    val input = (1..5).map { pick("u$it", "第 $it 条记忆正文", score = it * 0.1) }
    val picked = DynamicMemory.select(input)
    assertEquals(3, picked.size)
    assertEquals(listOf("u5", "u4", "u3"), picked.map { it.uid })
  }

  @Test
  fun `每条最多 240 字 超出截断`() {
    val long = "海".repeat(300)
    val picked = DynamicMemory.select(listOf(pick("u1", long, 0.9)))
    val text = picked.single().text
    assertEquals(DynamicMemory.MAX_CHARS + 3, text.length) // 240 字 + 省略号 "..."
    assertTrue(text.endsWith("..."))
    assertFalse(text.contains("海".repeat(241)))
  }

  @Test
  fun `空正文与重复正文被剔除`() {
    val picked = DynamicMemory.select(
      listOf(
        pick("a", "   ", 0.9),
        pick("b", "同一段正文", 0.8),
        pick("c", " 同一段正文 ", 0.7),
        pick("d", "另一段正文", 0.6),
      )
    )
    assertEquals(listOf("b", "d"), picked.map { it.uid })
  }

  @Test
  fun `与固定快照重复的正文不注入`() {
    val picked = DynamicMemory.select(
      listOf(
        pick("a", "已经在快照里的一条", 0.9),
        pick("b", "快照里没有的一条", 0.8),
      ),
      excludedTexts = setOf(" 已经在快照里的一条 "),
    )
    assertEquals(listOf("b"), picked.map { it.uid })
  }

  @Test
  fun `超出 token 预算时按最低分优先砍`() {
    val body = "海".repeat(100) // 每条约 100 token
    val input = listOf(
      pick("top", body, 0.9),
      pick("mid", "浪".repeat(100), 0.5),
      pick("low", "潮".repeat(100), 0.1),
    )
    // 预算 150:只装得下一条(100 + 标题与编号)
    val picked = DynamicMemory.select(input, budget = 150)
    assertEquals(listOf("top"), picked.map { it.uid })
    // 预算 1024(默认)时三条都装得下
    assertEquals(3, DynamicMemory.select(input).size)
  }

  @Test
  fun `预算不够时整条砍掉 不切半条`() {
    val picked = DynamicMemory.select(
      listOf(pick("a", "海".repeat(100), 0.9), pick("b", "浪".repeat(100), 0.5)),
      budget = 150,
    )
    assertEquals(1, picked.size)
    assertTrue(picked.single().text.length == 100)
  }

  @Test
  fun `注入块是编号列表且不含内部元信息`() {
    val block = DynamicMemory.block(
      listOf(
        pick("MIC|f1|1-20", "约好明天去看海", 0.97),
        pick("NOD|f1|1-60", "两人关系更近了", 0.62, source = "memory_node"),
      )
    )
    assertTrue(block.startsWith(DynamicMemory.SECTION_TITLE))
    assertTrue(block.contains("1. 约好明天去看海"))
    assertTrue(block.contains("2. 两人关系更近了"))
    // 不带 uid、分数、来源、轮次
    assertFalse(block.contains("MIC|"))
    assertFalse(block.contains("NOD|"))
    assertFalse(block.contains("0.97"))
    assertFalse(block.contains("memory_"))
    assertFalse(block.contains("轮"))
  }

  @Test
  fun `空输入返回空块`() {
    assertEquals("", DynamicMemory.block(emptyList<DynamicMemory.Pick>()))
    assertEquals("", DynamicMemory.blockTexts(listOf("  ", "")))
    assertTrue(DynamicMemory.select(emptyList()).isEmpty())
    assertTrue(DynamicMemory.select(listOf(pick("a", "正文", 0.9)), maxItems = 0).isEmpty())
  }

  @Test
  fun `默认预算为 1024 token 且三条满长正文不会超预算`() {
    assertEquals(1024, DynamicMemory.TOKEN_BUDGET)
    // 三条正文必须彼此不同,否则会被去重逻辑(正确行为)合成一条
    val tail = listOf('海', '浪', '潮')
    val full = (1..3).map {
      pick("u$it", "山".repeat(DynamicMemory.MAX_CHARS - 1) + tail[it - 1], 0.9 - it * 0.1)
    }
    val picked = DynamicMemory.select(full)
    assertEquals(3, picked.size)
    assertTrue(TokenEstimator.estimate(DynamicMemory.block(picked)) <= DynamicMemory.TOKEN_BUDGET)
  }
}
