package com.reimei.intersect.data

import com.reimei.intersect.data.memory.MemorySnapshot
import com.reimei.intersect.search.DynamicMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1 动态记忆在报文里的**位置与稳定性契约**:
 *
 * 1. 动态记忆是**独立一条** user 消息,放在固定状态快照之后、当前提问之前;
 * 2. system 与固定状态快照在「有 / 无动态记忆」两种情况下**逐字节相同**(前缀缓存的前提);
 * 3. 没有动态记忆(空列表 / 全是空串)时报文与加这一路之前一字不差。
 */
class ChatServiceDynamicMemoryTest {
  private val friend = User("friend_1", "小明", 0, role = "程序员", personality = "话少")
  private val memory = MemorySnapshot(
    nodeSummary = "两人从码头一路走到镇口,约定天亮前离开。",
    microSummaries = listOf("第 41-60 轮的微总结", "第 21-40 轮的微总结", "第 1-20 轮的微总结"),
  )

  private fun me(text: String) = Msg(User.Me, text)
  private fun other(text: String) = Msg(friend, text)

  private fun rounds(n: Int): List<Msg> = buildList {
    for (i in 1..n) {
      add(me("第 $i 句"))
      add(other("回 $i"))
    }
  }

  @Test
  fun `动态记忆独立成条 排在快照之后与当前提问之前`() {
    val messages = ChatService.messages(
      friend,
      rounds(2) + me("明天去看海吗"),
      memory = memory,
      dynamic = listOf("去年夏天约定过一起去看海", "她怕水,但从没说过"),
    )
    assertEquals(listOf("system", "user", "user", "assistant", "user"), messages.map { it.role })
    // 第 2 条仍是固定状态快照(记忆库小节在它里面)
    assertTrue(messages[1].content.contains(ChatService.MEMORY_SECTION))
    // 第 3 条是动态记忆
    assertTrue(messages[2].content.startsWith(DynamicMemory.SECTION_TITLE))
    assertTrue(messages[2].content.contains("1. 去年夏天约定过一起去看海"))
    assertTrue(messages[2].content.contains("2. 她怕水,但从没说过"))
    // 动态记忆不混进快照,也不混进当前提问
    assertFalse(messages[1].content.contains("去年夏天约定过"))
    assertEquals("明天去看海吗", messages.last().content)
  }

  @Test
  fun `system 与固定状态快照逐字节不变`() {
    val without = ChatService.messages(friend, rounds(2) + me("在吗"), memory = memory)
    val with = ChatService.messages(
      friend,
      rounds(2) + me("在吗"),
      memory = memory,
      dynamic = listOf("一段召回的旧记忆"),
    )
    assertEquals(without[0].content, with[0].content)
    assertEquals(without[1].content, with[1].content)
    assertEquals(without.size + 1, with.size)
  }

  @Test
  fun `没有动态记忆时报文与原来一字不差`() {
    val base = ChatService.messages(friend, rounds(2) + me("在吗"), memory = memory)
    assertEquals(base, ChatService.messages(friend, rounds(2) + me("在吗"), memory = memory, dynamic = emptyList()))
    assertEquals(base, ChatService.messages(friend, rounds(2) + me("在吗"), memory = memory, dynamic = listOf("  ", "")))
  }

  @Test
  fun `首轮对话也会带上动态记忆且没有 assistant 那条`() {
    val messages = ChatService.messages(
      friend,
      listOf(me("你好")),
      memory = memory,
      dynamic = listOf("她上一段剧情里在等一个人"),
    )
    assertEquals(listOf("system", "user", "user", "user"), messages.map { it.role })
    assertTrue(messages[2].content.startsWith(DynamicMemory.SECTION_TITLE))
    assertEquals("你好", messages.last().content)
  }

  @Test
  fun `动态记忆块与用户发言不串行`() {
    val block = ChatService.dynamicMemoryBlock(listOf("一", "二"))
    assertEquals("${DynamicMemory.SECTION_TITLE}\n1. 一\n2. 二", block)
    assertEquals("", ChatService.dynamicMemoryBlock(emptyList()))
  }
}
