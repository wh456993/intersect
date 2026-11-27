package com.reimei.intersect.data.memory

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 记忆修复的备份文件格式:写出去再读回来必须一模一样,损坏的文件必须读不出来(而不是读出半套)。 */
@RunWith(AndroidJUnit4::class)
class MemoryRepairBackupTest {

  private fun micro(from: Int, to: Int, text: String = "第 $from-$to 轮的微总结") = MicroSummaryEntity(
    id = from.toLong(),
    friendId = "friend_1",
    fromRound = from,
    toRound = to,
    text = text,
    score = 71,
    createdAt = 1_700_000_000L,
  )

  private fun node(from: Int, to: Int) = NodeSummaryEntity(
    id = 9,
    friendId = "friend_1",
    fromRound = from,
    toRound = to,
    text = "第 $from-$to 轮的主线",
    createdAt = 1_700_000_100L,
  )

  private fun rolling() = RollingMetaEntity(
    friendId = "friend_1",
    favorability = 62,
    health = 88,
    hunger = 30,
    timeText = "2026.5.6 8:22",
    location = "书房",
    others = "{\"relationship\":\"朋友\"}",
    updatedAt = 1_700_000_200L,
  )

  @Test
  fun 备份能原样写出去再读回来() {
    val backup = MemoryRepair.Backup(
      friendId = "friend_1",
      createdAt = 1_700_000_300L,
      micros = listOf(micro(1, 20), micro(21, 40)),
      nodes = listOf(node(1, 60)),
      rolling = rolling(),
    )
    val restored = MemoryRepair.fromJson(JSONObject(MemoryRepair.toJson(backup).toString()))
    assertNotNull(restored)
    restored!!
    assertEquals(backup.friendId, restored.friendId)
    assertEquals(backup.createdAt, restored.createdAt)
    assertEquals(listOf(1, 21), restored.micros.map { it.fromRound })
    assertEquals(listOf(20, 40), restored.micros.map { it.toRound })
    assertEquals(listOf(71, 71), restored.micros.map { it.score })
    assertEquals("第 1-20 轮的微总结", restored.micros.first().text)
    assertEquals(60, restored.nodes.single().toRound)
    assertEquals(62, restored.rolling?.favorability)
    assertEquals("书房", restored.rolling?.location)
  }

  @Test
  fun 没有滚动状态的备份也是合法备份() {
    val backup = MemoryRepair.Backup("friend_1", 1L, listOf(micro(1, 20)), emptyList(), null)
    val restored = MemoryRepair.fromJson(JSONObject(MemoryRepair.toJson(backup).toString()))
    assertNotNull(restored)
    assertNull(restored!!.rolling)
    assertTrue(restored.nodes.isEmpty())
  }

  @Test
  fun 缺角色ID或正文为空的行不算备份内容() {
    assertNull(MemoryRepair.fromJson(JSONObject("{}")))
    assertNull(MemoryRepair.fromJson(JSONObject("{\"friendId\":\"\"}")))
    val noBody = JSONObject(
      "{\"friendId\":\"friend_1\",\"micros\":[{\"fromRound\":1,\"toRound\":20,\"text\":\"  \"}]," +
        "\"nodes\":[{\"fromRound\":1,\"toRound\":60,\"text\":\"主线\"}]}"
    )
    val backup = requireNotNull(MemoryRepair.fromJson(noBody))
    assertTrue(backup.micros.isEmpty())
    assertEquals(1, backup.nodes.size)
  }
}
