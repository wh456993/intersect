package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 控制台响应捕获的判定与 usage 取值。
 *
 * [consoleCaptureFlags] 决定界面怎么标注这次响应:
 * - `truncated`:没读到 EOF(撞上 1 MiB 上限 / 读失败)或解码不是合法 UTF-8;
 * - `rawExact`:读到 EOF、解码无损,**并且**没有在 SSE 的 `[DONE]` 处主动截停。
 *
 * 最后一条最容易弄反:主动截停说明流的尾巴根本没读,那就不能算「完整原文」。
 * 拿不到 usage 时也不许编 0([DevApiClient.usageOf] 返回 null)。
 */
class DevConsoleCaptureTest {

  @Test
  fun `读到 EOF 且解码无损时才算完整原文`() {
    assertEquals(
      true to false,
      consoleCaptureFlags(eof = true, incomplete = false, invalidUtf8 = false, stopped = false),
    )
  }

  @Test
  fun `撞上字节上限或读失败算截断`() {
    assertEquals(
      false to true,
      consoleCaptureFlags(eof = false, incomplete = true, invalidUtf8 = false, stopped = false),
    )
  }

  @Test
  fun `解码不是合法 UTF-8 也算截断`() {
    assertEquals(
      false to true,
      consoleCaptureFlags(eof = true, incomplete = false, invalidUtf8 = true, stopped = false),
    )
  }

  @Test
  fun `SSE 在终止标记处主动截停时不算完整原文`() {
    // 没有报错、没有截断标记,但尾巴没读 —— rawExact 必须是 false
    assertEquals(
      false to false,
      consoleCaptureFlags(eof = true, incomplete = false, invalidUtf8 = false, stopped = true),
    )
  }

  @Test
  fun `截停时若同时发生截断仍按截断报`() {
    assertEquals(
      false to true,
      consoleCaptureFlags(eof = false, incomplete = true, invalidUtf8 = false, stopped = true),
    )
  }

  @Test
  fun `没读到 EOF 又没报错时不冒充完整`() {
    assertEquals(
      false to false,
      consoleCaptureFlags(eof = false, incomplete = false, invalidUtf8 = false, stopped = false),
    )
  }

  @Test
  fun `没有请求结果时不编 usage`() {
    assertNull(DevApiClient.usageOf(null))
  }

  @Test
  fun `成功结果带上服务商回的 usage`() {
    val usage = ApiUsage(
      promptTokens = 120,
      completionTokens = 30,
      cachedTokens = 0,
      totalTokens = 150,
    )
    val result = DevApiResult.Ok(text = "hi", statusCode = 200, raw = "{}", usage = usage)
    assertSame(usage, DevApiClient.usageOf(result))
  }

  @Test
  fun `失败结果里拿不到 usage 就是 null 而不是零`() {
    val result = DevApiResult.Fail(message = "401", statusCode = 401, raw = "not json")
    assertNull(DevApiClient.usageOf(result))
  }
}
