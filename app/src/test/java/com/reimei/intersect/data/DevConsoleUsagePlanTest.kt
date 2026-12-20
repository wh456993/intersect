package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 控制台请求的记账口径([UsagePlan.devConsole])。
 *
 * 控制台没有角色卡也没有会话:一次手改请求体的实验**不能**把开销算到某个角色头上,也不能并进
 * 任何真实会话。所以这里钉住的是:
 * - `chat_window_id` 与 `key_group_id` 都固定在 `开发者控制台` 这个伪窗口上;
 * - `character_id` / `character_uid` / `conversation_id` 一律留空;
 * - `model_role = dev`,`provider_id` 从**实际请求的端点**里取;
 * - `usage` 为 null 时就是 null(不编 0 token),失败 / 取消照实记 [UsageStatus.ERROR]。
 */
class DevConsoleUsagePlanTest {

  private val usage = ApiUsage(
    promptTokens = 800,
    completionTokens = 200,
    cachedTokens = 0,
    totalTokens = 1_000,
  )

  private val endpoint = "https://api.example.com/v1/chat/completions"

  @Test
  fun `控制台的消耗归到开发者控制台伪窗口`() {
    val call = UsagePlan.devConsole(
      endpoint = endpoint,
      model = "deepseek-chat",
      usage = usage,
      latencyMs = 812L,
      isStream = true,
      status = UsageStatus.SUCCESS,
      now = 1_700_000_000_000L,
    )
    assertEquals(UsageSchema.WINDOW_DEVELOPER_CONSOLE, call.keyGroupId)
    assertEquals(UsageSchema.WINDOW_DEVELOPER_CONSOLE, call.chatWindowId)
    assertEquals("deepseek-chat", call.model)
    assertEquals("api.example.com", call.providerId)
    assertEquals(UsageModelRole.DEV_CONSOLE, call.modelRole)
    assertEquals(UsageStatus.SUCCESS, call.status)
    assertEquals(812L, call.latencyMs)
    assertEquals(true, call.isStream)
    assertEquals(1_700_000_000_000L, call.timestamp)
    assertEquals(usage, call.usage)
  }

  @Test
  fun `控制台的账不落到任何角色或会话上`() {
    val call = UsagePlan.devConsole(
      endpoint = endpoint,
      model = "deepseek-chat",
      usage = usage,
      latencyMs = 100L,
      isStream = false,
    )
    assertNull(call.characterId)
    assertNull(call.characterUid)
    assertNull(call.conversationId)
    assertFalse(call.modelRole == UsageModelRole.CHAT)
    assertFalse(call.modelRole == UsageModelRole.MEMORY)
  }

  @Test
  fun `没拿到 usage 时保持 null 不编零`() {
    val call = UsagePlan.devConsole(
      endpoint = endpoint,
      model = "deepseek-chat",
      usage = null,
      latencyMs = 300L,
      isStream = true,
    )
    assertNull(call.usage)
  }

  @Test
  fun `失败或取消但有 usage 时照实记成错误状态`() {
    val call = UsagePlan.devConsole(
      endpoint = endpoint,
      model = "deepseek-chat",
      usage = usage,
      latencyMs = 1_500L,
      isStream = true,
      status = UsageStatus.ERROR,
    )
    assertEquals(UsageStatus.ERROR, call.status)
    // 状态是失败,但服务商真的回了 usage —— 那笔真实消耗要和状态一起留下来
    assertEquals(usage, call.usage)
    assertTrue(call.latencyMs == 1_500L)
  }

  @Test
  fun `端点解析不出域名时服务商留空`() {
    val call = UsagePlan.devConsole(
      endpoint = "",
      model = "deepseek-chat",
      usage = null,
      latencyMs = null,
      isStream = false,
    )
    assertEquals("", call.providerId)
    assertNull(call.latencyMs)
  }
}
