package com.reimei.intersect.data.memory

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.reimei.intersect.data.MemoryRounds
import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryRepairDraftTest {
  @Test fun acceptsOnlyCompleteMatchingDraft() {
    assertEquals(MemoryRepairDraft.Draft("事件", 2), MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2}", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":1}", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2} trailing", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"  \",\"covered_rounds\":2}", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":\"2\"}", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2}", 0))
  }

  @Test fun rejectsNonStandardJsonAndDuplicatesAtAnyDepth() {
    val invalid = listOf(
      "{'summary':'x','covered_rounds':2}",
      "{summary:\"x\",\"covered_rounds\":2}",
      "{\"summary\":\"x\",\"covered_rounds\":2,}",
      "{/*comment*/\"summary\":\"x\",\"covered_rounds\":2}",
      "{\"summary\":\"x\",\"covered_rounds\":02}",
      "{\"summary\":\"x\",\"covered_rounds\":2.0}",
      "{\"summary\":\"x\n y\",\"covered_rounds\":2}",
      "{\"summary\":\"x\\q\",\"covered_rounds\":2}",
      "{\"summary\":\"x\",\"summary\":\"y\",\"covered_rounds\":2}",
      "{\"summary\":\"x\",\"covered_rounds\":2,\"covered_\\u0072ounds\":2}",
      "{\"summary\":\"x\",\"covered_rounds\":2,\"extra\":{\"a\":1,\"a\":2}}",
      "{\"summary\":\"x\",\"covered_rounds\":2,\"extra\":[1,]}",
    )
    invalid.forEach { assertNull(it, MemoryRepairDraft.parse(it, 2)) }
    assertEquals(MemoryRepairDraft.Draft("x\ny", 2), MemoryRepairDraft.parse("{\"summary\":\"x\\ny\",\"covered_rounds\":2,\"extra\":{\"a\":[true,null,1.5]}}", 2))
  }

  @Test fun keepsOptionalScoreAndStripsCodeFence() {
    // 评分可选:没给就用默认值(与大总结那一段共用同一套 schema)
    assertEquals(MemoryRepairDraft.Draft("事件", 2), MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2}", 2))
    assertEquals(MemoryRepairDraft.Draft("事件", 2, 80), MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2,\"score\":80}", 2))
    // 越界评分夹回 0~100,不因为评分不可信就把整段记忆作废
    assertEquals(100, requireNotNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2,\"score\":250}", 2)).score)
    // 模型套了代码块围栏:剥掉后仍是纯 JSON 才收
    assertEquals(MemoryRepairDraft.Draft("事件", 2), MemoryRepairDraft.parse("```json\n{\"summary\":\"事件\",\"covered_rounds\":2}\n```", 2))
    // 评分写成字符串 / 小数一律作废
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2,\"score\":\"80\"}", 2))
    assertNull(MemoryRepairDraft.parse("{\"summary\":\"事件\",\"covered_rounds\":2,\"score\":8.0}", 2))
  }

  @Test fun systemMessagesNeverContributeToRoundsOrHistory() {
    val messages = listOf(Msg(User.Me, "背景", system = true), Msg(User.Me, "你好"), Msg(User.Me, "通知", system = true))
    val rounds = MemoryRepairDraft.summaryRounds(messages)
    assertEquals(1, rounds.size)
    assertEquals(listOf(messages[1]), rounds.single())
    assertEquals("第 1 轮\n用户:你好", MemoryRounds.texts(rounds).single())
    assertEquals(emptyList<List<Msg>>(), MemoryRepairDraft.summaryRounds(messages.filter { it.system }))
  }
}
