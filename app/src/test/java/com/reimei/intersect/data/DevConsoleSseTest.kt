package com.reimei.intersect.data

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 控制台 SSE 的字节级解析([DevApiClient.readConsoleSse] / [DevApiClient.ConsoleBody])。
 *
 * 这一层是「1 MiB 预算 + 严格逐行」的落点,几个约定都必须钉死:
 * - 只有 `data: [DONE]` 才是终止:**在标记处就地截停**(`stopped`),预读到的尾巴不能算进捕获;
 * - **EOF 不派发还没被空行结束的事件** —— 半截事件不能被当成一帧解析;
 * - CR / LF / CRLF 都是行结束符,BOM 只出现在第一行;
 * - 拿到的字节不是合法 UTF-8 时判定为截断(调用方据此不把响应说成「完整原文」)。
 *
 * 这里只喂不触发 `JSONObject` 的帧(注释行、`[DONE]`),所以能在 JVM 单测里跑;
 * 带 JSON 正文的帧由 androidTest 覆盖(Android 上才有真的 org.json 实现)。
 */
class DevConsoleSseTest {

  private fun body(text: String) = text.toByteArray(Charsets.UTF_8)

  private fun parse(input: Pair<ByteArray, DevApiClient.ConsoleBody>): DevApiClient.ConsoleStreamResult =
    runBlocking {
      DevApiClient.readConsoleSse(
        ByteArrayInputStream(input.first),
        input.second,
        code = 200,
        onUsage = {},
        onDelta = { _, _ -> },
      )
    }

  @Test
  fun `DONE 处就地截停 后面预读的字节不算进捕获`() {
    val text = "data: [DONE]\n\nTAIL-BYTES"
    val body = DevApiClient.ConsoleBody()
    val result = parse(body(text) to body)
    assertTrue(result.done)
    assertEquals("", result.text)
    assertEquals("", result.reasoning)
    // 停在 [DONE] 那一行加它的空行之后:TAIL-BYTES 根本没读进来
    assertEquals("data: [DONE]\n\n".length, body.size)
    assertTrue(body.stopped)
    assertFalse(body.eof)
  }

  @Test
  fun `CRLF 行结束符也能识别终止标记`() {
    val text = "data: [DONE]\r\n\r\nTAIL"
    val body = DevApiClient.ConsoleBody()
    val result = parse(body(text) to body)
    assertTrue(result.done)
    assertEquals("data: [DONE]\r\n\r\n".length, body.size)
    assertTrue(body.stopped)
  }

  @Test
  fun `只有 CR 结尾的行同样算完整一行`() {
    val text = "data: [DONE]\r\rTAIL"
    val body = DevApiClient.ConsoleBody()
    val result = parse(body(text) to body)
    assertTrue(result.done)
    assertEquals("data: [DONE]\r\r".length, body.size)
  }

  @Test
  fun `EOF 不派发没有以空行结束的事件`() {
    val body = DevApiClient.ConsoleBody()
    // 只有一行 data,没有空行收尾:终态不算完成
    val result = parse(body("data: [DONE]\n") to body)
    assertFalse(result.done)
    assertEquals("", result.text)
    assertFalse(body.stopped)
    assertTrue(body.eof)
  }

  @Test
  fun `连行结束符都没有的尾帧不被派发`() {
    val body = DevApiClient.ConsoleBody()
    val result = parse(body("data: [DONE]") to body)
    assertFalse(result.done)
    assertFalse(body.stopped)
    assertTrue(body.eof)
  }

  @Test
  fun `BOM 只从第一行去掉`() {
    val body = DevApiClient.ConsoleBody()
    val result = parse(body("\uFEFFdata: [DONE]\n\n") to body)
    assertTrue(result.done)
  }

  @Test
  fun `注释与 event 行不影响终止标记的判定`() {
    val text = ": ping\n\n" + "event: message\n" + "id: 1\n" + "\n" + "data: [DONE]\n\n"
    val body = DevApiClient.ConsoleBody()
    val result = parse(body(text) to body)
    assertTrue(result.done)
    assertEquals("", result.text)
  }

  @Test
  fun `只有空白与空帧时不误判成完成`() {
    val text = "\n\n\n" + "data:\n\n" + "\n\n"
    val body = DevApiClient.ConsoleBody()
    val result = parse(body(text) to body)
    assertFalse(result.done)
    assertFalse(body.stopped)
    assertTrue(body.eof)
    assertEquals("", result.text)
  }

  @Test
  fun `读满 1 MiB 之后再没有新字节时算读到 EOF 而不是超限`() {
    val budget = 1024 * 1024
    val fill = ByteArray(budget) { '\n'.code.toByte() }
    val body = DevApiClient.ConsoleBody()
    val reader = ByteArrayInputStream(fill)
    while (body.readMore(reader)) { /* 读满为止 */ }
    assertEquals(budget, body.size)
    // 缓冲刚好满了,但流也正好到头:这不是截断
    assertTrue(body.eof)
    assertFalse(body.incomplete)
  }

  @Test
  fun `缓冲满了后面还有字节才算超出上限`() {
    val budget = 1024 * 1024
    val over = ByteArray(budget + 1) { '\n'.code.toByte() }
    val body = DevApiClient.ConsoleBody()
    val reader = ByteArrayInputStream(over)
    while (body.size < budget && body.readMore(reader)) { /* 读满 */ }
    var failed: Throwable? = null
    try {
      body.readMore(reader)
    } catch (e: Exception) {
      failed = e
    }
    assertTrue("超出 1 MiB 必须抛错: $failed", failed is DevApiClient.ResponseLimitException)
    assertTrue(body.incomplete)
  }

  @Test
  fun `非法 UTF-8 字节让解码判定为有损`() {
    val body = DevApiClient.ConsoleBody()
    val bytes = byteArrayOf(0x64, 0x61, 0x74, 0x61, 0x3a, 0x20, 0xFF.toByte(), 0x0A)
    val reader = ByteArrayInputStream(bytes)
    while (body.readMore(reader)) { /* 读完 */ }
    val (text, invalid) = body.decode()
    assertTrue(invalid)
    assertTrue(text.startsWith("data: "))
  }

  @Test
  fun `合法 UTF-8 中文解码无损`() {
    val body = DevApiClient.ConsoleBody()
    val reader = ByteArrayInputStream("data: 控制台\n".toByteArray(Charsets.UTF_8))
    while (body.readMore(reader)) { /* 读完 */ }
    val (text, invalid) = body.decode()
    assertFalse(invalid)
    assertEquals("data: 控制台\n", text)
  }

  @Test
  fun `stopAt 把预读的尾巴截掉并标记为已截停`() {
    val body = DevApiClient.ConsoleBody()
    val reader = ByteArrayInputStream("HEADTAIL".toByteArray(Charsets.UTF_8))
    body.readMore(reader)
    assertEquals(8, body.size)
    body.stopAt(4)
    assertEquals(4, body.size)
    assertTrue(body.stopped)
    assertEquals("HEAD", body.decode().first)
  }
}
