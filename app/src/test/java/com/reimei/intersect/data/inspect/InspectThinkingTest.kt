package com.reimei.intersect.data.inspect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 调试记录里的**思考链**要留档。
 *
 * 以前 `InspectRequest` 只存正文:推理模型的思考过程在调试记录里完全看不到,
 * 只能去翻原始响应 JSON。这里钉住四件事:
 * 1. 写进去的思考链能原样读回来(经过一趟 JSONL 编解码);
 * 2. 没给思考链时落盘是空串;
 * 3. 老记录(没有 `thinking` 字段)读回来是空串,不抛错;
 * 4. 导出里带着思考链原文,换行不被改写。
 */
class InspectThinkingTest {

  @get:Rule
  val temp = TemporaryFolder()

  private fun repo(): InspectorRepository = InspectorRepository(FileInspectDao(temp.newFolder()))

  @Test
  fun `思考链与正文分开存,读回来都在`() {
    val repository = repo()
    val record = repository.recordRequest(
      friendId = "friend_A",
      model = "deepseek-v4-pro",
      requestPayload = """{"model":"deepseek-v4-pro","thinking":{"type":"enabled"}}""",
      responseText = "他抬头看了你一眼。",
      thinkingText = "先想清楚他为什么这么问,再决定要不要抬眼。",
    )

    val read = repository.detail("friend_A", record.requestId)?.request
    assertEquals("他抬头看了你一眼。", read?.responseText)
    assertEquals("先想清楚他为什么这么问,再决定要不要抬眼。", read?.thinkingText)
  }

  @Test
  fun `没给思考链时落盘是空串`() {
    val repository = repo()
    val record = repository.recordRequest("friend_A", "qwen-max", "{}", "嗯。")
    val read = repository.detail("friend_A", record.requestId)?.request
    assertEquals("", read?.thinkingText)
  }

  @Test
  fun `老记录没有 thinking 字段时读回空串`() {
    val legacy = InspectCodec.encodeRequest(
      InspectRequest(
        requestId = "req_legacy",
        friendId = "friend_A",
        createdAt = 1L,
        requestPayload = "{}",
        responseText = "旧的一轮",
      )
    )
    // 模拟思考链上线前写下的那一行:把 thinking 字段摘掉
    val withoutThinking = legacy.replace(Regex(",\"thinking\":\"[^\"]*\""), "")

    val decoded = InspectCodec.decodeRequest(withoutThinking)
    assertEquals("旧的一轮", decoded?.responseText)
    assertEquals("", decoded?.thinkingText)
  }

  @Test
  fun `导出里带着思考链原文`() {
    val repository = repo()
    val thinking = "第一句想法\n第二句想法"
    repository.recordRequest(
      friendId = "friend_A",
      model = "deepseek-v4-pro",
      requestPayload = "{}",
      responseText = "正文",
      thinkingText = thinking,
    )

    val jsonl = repository.exportFriend("friend_A")
    assertTrue(jsonl, jsonl.contains("\"thinking\""))
    val requestLine = jsonl.lines().firstOrNull { it.contains("\"requestId\"") }
    assertNotNull("导出里应该有请求那一行", requestLine)
    // 解码回来要与原文一致:换行在 JSONL 里是 \n,读回来仍是换行
    assertEquals(thinking, InspectCodec.decodeRequest(requestLine!!)?.thinkingText)
  }
}
