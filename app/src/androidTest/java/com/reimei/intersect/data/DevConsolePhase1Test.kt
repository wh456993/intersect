package com.reimei.intersect.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

/**
 * 控制台阶段 1 的落地点([DevConsoleCore] / [HeadlessDevRun])。
 *
 * 用合成数据 + 私有缓存目录,**不发真实请求**。之所以只用 mock 的 loopback 服务器而不是真发一次:
 * 控制台的传输层只接受 https([DevConsoleEndpoint.forTransport]),而测试里起的本地服务器是明文
 * http —— 所以这里能验的是「明文地址会被就地拒绝、一个字节都不发出去」,这本身就是一条安全断言。
 * 真实 TLS 往返(流式帧、usage、取消)需要可信证书夹具,不在这组测试里。
 */
@RunWith(AndroidJUnit4::class)
class DevConsolePhase1Test {

  @Test
  fun preparePreservesSystemAndControlsButFiltersFailedAndBlankMessages() {
    val config = DevRequestConfig(
      "test", "",
      """{"model":"模型","temperature":0.4,"messages":[{"role":"system","content":"规则"},{"role":"user","content":"stale"}]}""",
    )
    val result = JSONObject(
      DevConsoleCore.prepare(
        config,
        listOf(
          DevMsg("user", "你好", time = "12:30"),
          DevMsg("assistant", "failure", error = true),
          DevMsg("user", "  "),
          DevMsg("assistant", "回答"),
        ),
      )
    )
    assertEquals("模型", result.getString("model"))
    assertEquals(0.4, result.getDouble("temperature"), 0.0001)
    val messages = result.getJSONArray("messages")
    assertEquals(3, messages.length())
    assertEquals("规则", messages.getJSONObject(0).getString("content"))
    assertEquals("[12:30] 你好", messages.getJSONObject(1).getString("content"))
    assertEquals("assistant", messages.getJSONObject(2).getString("role"))
    assertEquals("回答", messages.getJSONObject(2).getString("content"))
  }

  @Test
  fun invalidEndpointReturnsFailureWithoutNetwork() = runBlocking {
    val response = DevConsoleCore.send("", "{}", ":not-a-url")
    assertTrue(response.result is DevApiResult.Fail)
    assertEquals(0, response.result.statusCode)
    assertEquals("", response.response)
    // 根本没发出去:拿到的不是「完整原文」,也没发生截断
    assertFalse(response.rawExact)
    assertFalse(response.truncated)
  }

  @Test
  fun invalidIdsAndVersionAreRejectedBeforeCreatingDirectories() = runBlocking {
    val root = temporaryRoot()
    try {
      for ((run, case, version) in listOf(
        Triple("../escape", "case", "1.0"), Triple("run", "", "1.0"),
        Triple("x".repeat(81), "case", "1.0"), Triple("run", "case", "1/2")
      )) {
        try {
          HeadlessDevRun.run(root, run, case, ":not-a-url", "", "{}", version)
          fail("Expected invalid input to be rejected")
        } catch (expected: IllegalArgumentException) {
          assertTrue(root.listFiles().orEmpty().isEmpty())
        }
      }
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun existingCaseIsNeverOverwritten() = runBlocking {
    val root = temporaryRoot()
    try {
      val caseDir = File(root, "runs/run/case")
      assertTrue(caseDir.mkdirs())
      val sentinel = File(caseDir, "sentinel")
      sentinel.writeText("keep")
      try {
        HeadlessDevRun.run(root, "run", "case", ":not-a-url", "", "{}", "1.0")
        fail("Expected existing case to be rejected")
      } catch (expected: IllegalStateException) {
        assertEquals("keep", sentinel.readText())
        assertEquals(listOf("sentinel"), caseDir.list()!!.toList())
      }
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun plainHttpLoopbackIsRejectedWithoutSendingARequestOrLeakingSecrets() = runBlocking {
    val payload = """{"stream":false,"temperature":0.5,"model":"synthetic-model-secret","messages":[{"role":"user","content":"synthetic-prompt-secret"}]}"""
    val root = temporaryRoot()
    try {
      Loopback("""{"choices":[{"message":{"content":"synthetic-output"}}]}""").use { server ->
        val response = HeadlessDevRun.run(root, "run", "case", server.url, "synthetic-key-secret", payload, "1.0")
        // 明文 http 在传输层被拒:没有请求打到服务器,结果是 Fail 且没有状态码
        assertTrue(response.result is DevApiResult.Fail)
        assertEquals(0, response.result.statusCode)
        assertEquals("", response.response)
        assertFalse(response.rawExact)
        assertFalse(response.truncated)
        assertEquals("", server.requestBody)
        // result.json 照旧发布成 failed(提交点只有它),running.json 随之清掉
        val dir = File(root, "runs/run/case")
        assertEquals(setOf("meta.json", "result.json", "stdout.jsonl", "stderr.txt"), dir.list()!!.toSet())
        val result = JSONObject(File(dir, "result.json").readText())
        assertEquals("failed", result.getString("state"))
        assertEquals(0, result.getInt("status_code"))
        assertTrue(result.isNull("usage"))
        assertEquals(0, result.getInt("logging_failures"))
        assertEquals(0, result.getInt("events_dropped"))
        assertEquals(listOf("start", "response"), eventTypes(dir))
        assertEquals("", File(dir, "stderr.txt").readText())
        // KEY / 请求体 / 端点 / 输出一个字都不许落到盘上
        assertNoSecrets(dir, "synthetic-key-secret", "synthetic-model-secret", "synthetic-prompt-secret",
          "synthetic-output", server.url)
      }
    } finally {
      root.deleteRecursively()
    }
  }

  private fun eventTypes(dir: File): List<String> = File(dir, "stdout.jsonl").readLines().map {
    val event = JSONObject(it)
    assertEquals("run", event.getString("run_id"))
    assertEquals("case", event.getString("case_id"))
    event.getString("type")
  }

  private fun assertNoSecrets(dir: File, vararg secrets: String) {
    for (file in dir.listFiles().orEmpty()) for (secret in secrets) {
      assertFalse("${file.name} contains synthetic sensitive data", file.readText().contains(secret))
    }
  }

  /** One listener on IPv4 loopback only; no global URL handler or shared state. */
  private class Loopback(private val body: String) : java.io.Closeable {
    private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 10_000 }
    @Volatile var requestBody = ""
    val url = "http://127.0.0.1:${socket.localPort}/test"
    private val thread = Thread {
      try {
        socket.accept().use { client ->
          client.soTimeout = 10_000
          val input = client.getInputStream().buffered()
          val line = StringBuilder()
          while (true) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            line.append(b.toChar())
          }
          requestBody = line.toString()
          val response = body.toByteArray(Charsets.UTF_8)
          val output = client.getOutputStream()
          output.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\n" +
              "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
          )
          output.write(response)
          output.flush()
        }
      } catch (_: Throwable) {
        // 关闭监听时的 SocketException 属正常退出
      }
    }.apply { isDaemon = true; start() }

    override fun close() {
      runCatching { socket.close() }
      thread.join(TimeUnit.SECONDS.toMillis(10))
    }
  }

  private fun temporaryRoot(): File {
    val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    return File.createTempFile("phase1-test-", "", cache).let {
      check(it.delete() && it.mkdir())
      it
    }
  }
}
