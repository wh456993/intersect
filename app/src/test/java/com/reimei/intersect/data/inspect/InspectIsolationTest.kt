package com.reimei.intersect.data.inspect

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * C6 第一组契约:**按角色卡隔离**。
 *
 * 三条不变式:
 * 1. 没有 friend_id 的读写根本调不出来(接口上就没有无参方法);
 * 2. A 角色的 request_id 通过 B 角色的查询拿不到(dao 与 repository 两层都要拦);
 * 3. 跨角色导出必须抛错,而不是导出一个空文件让人以为成功了。
 */
class InspectIsolationTest {

  @get:Rule
  val temp = TemporaryFolder()

  private fun repo(): InspectorRepository = InspectorRepository(FileInspectDao(temp.newFolder()))

  @Test
  fun `A 角色的 request_id 不能通过 B 角色的查询拿到`() {
    val repository = repo()
    val mine = repository.recordRequest("friend_A", "model-a", "payload-a", "response-a")
    repository.recordRequest("friend_B", "model-b", "payload-b", "response-b")

    // A 自己能查到
    assertEquals(mine.requestId, repository.detail("friend_A", mine.requestId)?.request?.requestId)

    // B 用同一个 request_id 查:详情 / 列表 / 底层 dao 都拿不到
    assertNull(repository.detail("friend_B", mine.requestId))
    assertTrue(repository.requests("friend_B").none { it.requestId == mine.requestId })
    assertNull(repository.detail("friend_B", mine.requestId)?.request)
    assertEquals(1, repository.counts("friend_B").requests)
    assertEquals(1, repository.counts("friend_A").requests)
  }

  @Test
  fun `friend_id 为空时一切读写都被拒绝`() {
    val repository = repo()
    assertThrows(IllegalArgumentException::class.java) { repository.requests("") }
    assertThrows(IllegalArgumentException::class.java) {
      repository.recordRequest("  ", "model", "payload")
    }
    assertThrows(IllegalArgumentException::class.java) { repository.counts("") }
    assertThrows(IllegalArgumentException::class.java) { repository.exportFriend("") }
  }

  @Test
  fun `写入时 friend_id 与目标不一致的记录会被拒绝`() {
    val dao = FileInspectDao(temp.newFolder())
    val foreign = InspectRequest(
      requestId = "req_foreign",
      friendId = "friend_A",
      createdAt = 1L,
      requestPayload = "x",
    )
    assertThrows(IllegalArgumentException::class.java) {
      dao.insertRequest("friend_B", foreign)
    }
    // 被拒绝之后 B 名下一个字节都没写进去
    assertEquals(InspectCounts(), dao.counts("friend_B"))
  }

  @Test
  fun `导出跨角色 request_id 会被拒绝`() {
    val repository = repo()
    val mine = repository.recordRequest("friend_A", "model-a", "payload-a", "response-a")
    assertThrows(IllegalArgumentException::class.java) {
      repository.exportRequest("friend_B", mine.requestId)
    }
    // 自己的当然能导
    val exported = repository.exportRequest("friend_A", mine.requestId)
    assertTrue(exported.contains(mine.requestId))
    assertTrue(exported.startsWith("{\"type\":\"request\""))
  }

  @Test
  fun `记忆写入不能挂到别的角色的请求上`() {
    val repository = repo()
    val mine = repository.recordRequest("friend_A", "model-a", "payload-a", "response-a")
    // B 想往 A 的 request_id 上挂记忆写入:返回 null,不落盘
    assertNull(repository.recordMemoryWrite("friend_B", mine.requestId, "偷挂", 1L, 2L))
    assertEquals(0, repository.counts("friend_B").memoryWrites)
    assertEquals(0, repository.counts("friend_A").memoryWrites)

    // 挂在自己的请求上就正常
    val write = repository.recordMemoryWrite("friend_A", mine.requestId, "第 1 轮", 3L, 0L)
    assertEquals(mine.requestId, write?.requestId)
    assertEquals(1, repository.counts("friend_A").memoryWrites)
  }

  @Test
  fun `两个角色的目录互不相同`() {
    val root = temp.newFolder()
    val dao = FileInspectDao(root)
    dao.insertRequest("friend_A", InspectRequest("req_a", "friend_A", 1L, requestPayload = "a"))
    dao.insertRequest("friend_B", InspectRequest("req_b", "friend_B", 2L, requestPayload = "b"))
    val dirs = root.listFiles()?.map { it.name }?.sorted().orEmpty()
    assertEquals(2, dirs.size)
    assertNotEquals(dirs[0], dirs[1])
    assertEquals(listOf("friend_A", "friend_B"), dao.friends())
    // 每个角色的文件里只该有自己那一行
    val files = root.walkTopDown().filter { it.isFile && it.name == "requests.jsonl" }.toList()
    assertEquals(2, files.size)
    assertTrue(files.all { file -> File(file.parentFile, "id.txt").readText().trim().let { it == "friend_A" || it == "friend_B" } })
  }
}
