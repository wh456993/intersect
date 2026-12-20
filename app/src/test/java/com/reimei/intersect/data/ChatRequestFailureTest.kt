package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.MeteringStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests only: no network request or application database is opened. */
class ChatRequestFailureTest {
  private val friend = User("friend_1", "小明", 0)
  private val valid = ApiKey("key_1", "test", "model", "https://example.com/v1", "secret-key")
  private val history = listOf(Msg(User.Me, "你好"))

  @Test
  fun `本地校验失败不产生网络失败记录`() = runBlocking {
    val cases = listOf(
      Triple(null, history, "还没有注册 API KEY,先去「我 → API KEY 管理」添加一条"),
      Triple(valid.copy(model = "  "), history, "这条 API KEY 没有填模型名,先在 API KEY 里选一个模型"),
      Triple(valid.copy(url = "invalid"), history, "这条 API KEY 的接口地址不对,要以 http:// 或 https:// 开头"),
      Triple(valid.copy(key = " "), history, "这条 API KEY 没有填 KEY"),
      Triple(valid, emptyList(), "没有可以发送的内容"),
    )
    for ((key, messages, expected) in cases) {
      val failures = mutableListOf<Boolean>()
      val result = ChatService.reply(key, friend, messages, onNetworkFailure = { failures.add(it) })
      assertEquals(ChatReply.Fail(expected), result)
      assertTrue(failures.isEmpty())
    }
  }

  @Test
  fun `失败事件保留请求身份及错误状态且截断原因`() {
    val call = UsageCall(
      timestamp = 123L, keyGroupId = "key_1", model = "model", chatWindowId = "window",
      usage = null, characterId = "friend_1", conversationId = "conversation",
      providerId = "example.com", modelRole = UsageModelRole.CHAT, status = UsageStatus.ERROR,
    )
    val event = UsageUnmetered.eventOf(call, MeteringStatus.REQUEST_FAILED, "错".repeat(201))
    assertEquals(UnmeteredEvent(
      timestamp = 123L, status = MeteringStatus.REQUEST_FAILED, reason = "错".repeat(200),
      keyGroupId = "key_1", providerId = "example.com", model = "model",
      modelRole = UsageModelRole.CHAT, characterId = "friend_1", conversationId = "conversation",
      chatWindowId = "window", requestStatus = UsageStatus.ERROR,
    ), event)
  }

  @Test
  fun `取消事件保留取消状态和缺失身份`() {
    val call = UsageCall(123L, "key", "model", "window", null, status = UsageStatus.ERROR)
    val event = UsageUnmetered.eventOf(call, MeteringStatus.CANCELLED, "请求已取消")
    assertEquals(MeteringStatus.CANCELLED, event.status)
    assertEquals("请求已取消", event.reason)
    assertEquals(UsageStatus.ERROR, event.requestStatus)
    assertEquals("", event.providerId)
    assertEquals("", event.characterId)
    assertEquals("", event.conversationId)
  }
}
