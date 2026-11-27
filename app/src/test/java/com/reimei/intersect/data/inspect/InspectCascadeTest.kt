package com.reimei.intersect.data.inspect

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * C6 第二组契约:**删除角色时的级联清理**与清空的三档范围。
 *
 * 关键断言是「删 A 之后 B 一条都不少」——级联清理最容易出的错就是顺手把整张表清了。
 */
class InspectCascadeTest {

  @get:Rule
  val temp = TemporaryFolder()

  private fun repo(): InspectorRepository = InspectorRepository(FileInspectDao(temp.newFolder()))

  /** 给一个角色造齐三张表的数据。 */
  private fun seed(repository: InspectorRepository, friendId: String): List<InspectRequest> {
    val first = repository.recordRequest(friendId, "model", "payload-1", "response-1")
    val second = repository.recordRequest(friendId, "model", "payload-2", "response-2")
    repository.recordMemoryWrite(friendId, first.requestId, "第 1 轮", 3L, 0L)
    repository.logEvent(friendId, "inject", "测试事件", requestId = second.requestId)
    return listOf(first, second)
  }

  @Test
  fun `删除角色后该 friend_id 三表记录为 0 且其他角色不受影响`() {
    val repository = repo()
    seed(repository, "friend_A")
    seed(repository, "friend_B")
    assertEquals(InspectCounts(2, 1, 1), repository.counts("friend_A"))
    assertEquals(InspectCounts(2, 1, 1), repository.counts("friend_B"))

    repository.clearFriend("friend_A")

    assertEquals(InspectCounts(0, 0, 0), repository.counts("friend_A"))
    assertEquals(InspectCounts(2, 1, 1), repository.counts("friend_B"))
    assertFalse(repository.friends().contains("friend_A"))
    assertTrue(repository.friends().contains("friend_B"))
    // 删完之后 B 的记录仍然打得开(没有被级联清理由误伤)
    assertNotNull(repository.detail("friend_B", repository.requests("friend_B").first().requestId))
  }

  @Test
  fun `清空单轮只删这一轮 连事件与记忆写入一起走`() {
    val repository = repo()
    val records = seed(repository, "friend_A")
    val target = records.first()

    assertEquals(1, repository.clear(InspectClearScope.ROUND, friendId = "friend_A", requestId = target.requestId))

    assertNull(repository.detail("friend_A", target.requestId))
    val rest = repository.requests("friend_A")
    assertEquals(1, rest.size)
    assertEquals(records[1].requestId, rest.first().requestId)
    // 这一轮的记忆写入跟着删掉了,别的轮次的事件还在
    assertEquals(InspectCounts(1, 1, 0), repository.counts("friend_A"))
  }

  @Test
  fun `清空单角色不动别的角色`() {
    val repository = repo()
    seed(repository, "friend_A")
    seed(repository, "friend_B")
    repository.clear(InspectClearScope.FRIEND, friendId = "friend_A")
    assertEquals(0, repository.counts("friend_A").total)
    assertTrue(repository.counts("friend_B").total > 0)
  }

  @Test
  fun `清空全部会清掉所有角色`() {
    val repository = repo()
    seed(repository, "friend_A")
    seed(repository, "friend_B")
    assertEquals(2, repository.clear(InspectClearScope.ALL))
    assertEquals(0, repository.counts("friend_A").total)
    assertEquals(0, repository.counts("friend_B").total)
    assertTrue(repository.friends().isEmpty())
  }

  @Test
  fun `删除角色的目录不会留下孤儿文件`() {
    val root = temp.newFolder()
    val dao = FileInspectDao(root)
    val repository = InspectorRepository(dao)
    seed(repository, "friend_A")
    repository.clearFriend("friend_A")
    // 根目录下应该一个子目录都不剩(A 的那份被整体删掉)
    assertTrue(root.listFiles().orEmpty().none { it.isDirectory })
    assertEquals(InspectCounts(), dao.counts("friend_A"))
  }

  @Test
  fun `注入的假轮次带 manual_inject 标记且导出可见`() {
    val repository = repo()
    val injected = repository.injectRound("friend_A", roundIndex = 1)
    assertEquals(InspectSource.MANUAL_INJECT, injected.source)

    val exported = repository.exportFriend("friend_A")
    assertTrue(exported.contains("manual_inject"))
    assertTrue(exported.contains(injected.requestId))
    // 注入事件也一并写下来了
    assertEquals(1, repository.counts("friend_A").events)
  }

  @Test
  fun `导出的 JSONL 每行都带 type 字段`() {
    val repository = repo()
    seed(repository, "friend_A")
    val lines = repository.exportFriend("friend_A").lines().filter { it.isNotBlank() }
    assertTrue(lines.isNotEmpty())
    assertTrue(lines.all { it.startsWith("{\"type\":\"") })
    assertTrue(lines.any { it.startsWith("{\"type\":\"request\"") })
    assertTrue(lines.any { it.startsWith("{\"type\":\"event\"") })
    assertTrue(lines.any { it.startsWith("{\"type\":\"memory_write\"") })
  }
}
