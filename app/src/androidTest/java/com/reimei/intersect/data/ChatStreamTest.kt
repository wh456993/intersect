package com.reimei.intersect.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** 平台 org.json 和真实客户端解析;自定义 URL 协议只替代网络边界。 */
@RunWith(AndroidJUnit4::class)
class ChatStreamTest {
  private open class Connection(url: URL, val body: String, val status: Int) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun getOutputStream() = sent
    override fun getResponseCode() = status
    override fun getInputStream() = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    override fun getErrorStream() = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
  }

  companion object {
    private val connections = ConcurrentHashMap<String, Connection>()
    private val next = AtomicInteger()
    private val handler = object : URLStreamHandler() {
      override fun openConnection(url: URL): java.net.URLConnection = connections[url.host]!!
    }
    private val installed = run {
      URL.setURLStreamHandlerFactory(URLStreamHandlerFactory { protocol ->
        if (protocol == "chatstreamtest") handler else null
      })
      true
    }
  }

  private fun exchange(body: String, status: Int = 200): Pair<DevApiResult, List<Pair<String, String>>> = runBlocking {
    check(installed)
    val id = "case${next.incrementAndGet()}"
    val url = URL(null, "chatstreamtest://$id/", handler)
    val connection = Connection(url, body, status)
    connections[id] = connection
    val deltas = mutableListOf<Pair<String, String>>()
    try {
      val result = DevApiClient.chatStream("key", "{}", url.toString()) { text, thought ->
        deltas.add(text to thought)
      }
      assertEquals("{}", connection.sent.toString("UTF-8"))
      result to deltas
    } finally {
      connections.remove(id)
    }
  }

  @Test fun 非流式成功与服务端失败均只发布一次对应终态() = runBlocking {
    check(installed)
    val cases = listOf(
      200 to "{\"choices\":[{\"message\":{\"content\":\"你好\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}",
      401 to "{\"error\":{\"message\":\"denied\"}}",
      200 to "not-json",
      200 to "{\"choices\":[]}",
    )
    for ((status, body) in cases) {
      val id = "case${next.incrementAndGet()}"
      val url = URL(null, "chatstreamtest://$id/", handler)
      val connection = Connection(url, body, status)
      connections[id] = connection
      val events = mutableListOf<String>()
      val results = mutableListOf<DevApiResult>()
      try {
        val result = DevApiClient.chat("key", "{}", url.toString(),
          onRequestStarted = { events.add("started") },
          onRequestCancelled = { events.add("cancelled") },
          onRequestResult = { events.add("result"); results.add(it) })
        assertEquals(listOf("started", "result"), events)
        assertEquals(listOf(result), results)
        assertEquals("{}", connection.sent.toString("UTF-8"))
        assertEquals(status, result.statusCode)
        assertEquals(body, result.raw)
        if (status == 200 && body.contains("你好")) {
          assertEquals("你好", (result as DevApiResult.Ok).text)
          assertEquals(ApiUsage(10, 2, 0, 12), result.usage)
        } else {
          assertTrue(result is DevApiResult.Fail)
        }
      } finally {
        connections.remove(id)
      }
    }
  }

  @Test fun 非流式发送后网络异常发布失败终态() = runBlocking {
    check(installed)
    val id = "case${next.incrementAndGet()}"
    val url = URL(null, "chatstreamtest://$id/", handler)
    connections[id] = object : Connection(url, "", 200) {
      override fun getResponseCode(): Int = throw java.io.IOException("offline")
    }
    val events = mutableListOf<String>()
    val results = mutableListOf<DevApiResult>()
    try {
      val result = DevApiClient.chat("key", "{}", url.toString(),
        onRequestStarted = { events.add("started") },
        onRequestCancelled = { events.add("cancelled") },
        onRequestResult = { events.add("result"); results.add(it) })
      assertEquals(DevApiResult.Fail("offline", 0, ""), result)
      assertEquals(listOf("started", "result"), events)
      assertEquals(listOf(result), results)
    } finally {
      connections.remove(id)
    }
  }

  @Test fun 非流式阻塞读取取消会中断并且仅记录一次() = runBlocking {
    check(installed)
    val id = "case${next.incrementAndGet()}"
    val url = URL(null, "chatstreamtest://$id/", handler)
    val reading = CountDownLatch(1)
    val disconnected = CountDownLatch(1)
    val cancelled = AtomicInteger()
    val started = AtomicInteger()
    val results = AtomicInteger()
    connections[id] = object : Connection(url, "", 200) {
      override fun getResponseCode(): Int {
        reading.countDown()
        check(disconnected.await(5, TimeUnit.SECONDS))
        throw java.io.IOException("disconnected")
      }
      override fun disconnect() { disconnected.countDown() }
    }
    try {
      val job = launch {
        DevApiClient.chat("key", "{}", url.toString(), onRequestStarted = { started.incrementAndGet() }, onRequestCancelled = { cancelled.incrementAndGet() }, onRequestResult = { results.incrementAndGet() })
      }
      assertTrue(withContext(Dispatchers.IO) { reading.await(5, TimeUnit.SECONDS) })
      job.cancel()
      job.join()
      assertTrue(job.isCancelled)
      assertEquals(1, started.get())
      assertEquals(1, cancelled.get())
      assertEquals(0, results.get())
    } finally {
      connections.remove(id)
    }
  }

  @Test fun 多事件分别累计正文思考和用量并在结束后停止() {
    val (result, deltas) = exchange(
      ": heartbeat\r\n\r\n" +
        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"想\"}}]}\r\n\r\n" +
        "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\r\n\r\n" +
        "data: {\"choices\":[{\"delta\":{\"content\":\"!\",\"reasoning_content\":null}}]}\r\n\r\n" +
        "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"prompt_tokens_details\":{\"cached_tokens\":4}}}\r\n\r\n" +
        "data: [DONE]\r\n\r\n" +
        "data: {\"choices\":[{\"delta\":{\"content\":\"不应出现\"}}]}\r\n\r\n"
    )
    assertEquals(listOf("" to "想", "你好" to "", "!" to ""), deltas)
    val ok = result as DevApiResult.Ok
    assertEquals("你好!", ok.text)
    assertEquals("想", ok.reasoning)
    assertEquals(ApiUsage(10, 2, 4, 12), ok.usage)
  }

  @Test fun 多行数据和末尾没有空行的结束标记() {
    val (result, deltas) = exchange("event: message\ndata: {\"choices\":\ndata: [{\"delta\":{\"content\":\"好\"}}]}\n\ndata: [DONE]")
    assertEquals(listOf("好" to ""), deltas)
    assertEquals("好", (result as DevApiResult.Ok).text)
  }

  @Test fun 缺少结束标记不能提交部分回复() {
    val (result, deltas) = exchange("data: {\"choices\":[{\"delta\":{\"content\":\"部分\"}}]}\n\n")
    assertEquals(listOf("部分" to ""), deltas)
    assertEquals("流式响应意外中断", (result as DevApiResult.Fail).message)
  }

  @Test fun 只有思考时以思考作为回复() {
    val (result, _) = exchange("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"思考\"}}]}\n\ndata: [DONE]\n\n")
    val ok = result as DevApiResult.Ok
    assertEquals("思考", ok.text)
    assertEquals("思考", ok.reasoning)
  }

  @Test fun 空回复和非法事件都不会成功() {
    assertTrue(exchange("data: [DONE]\n\n").first is DevApiResult.Fail)
    assertTrue(exchange("data: not-json\n\ndata: [DONE]\n\n").first is DevApiResult.Fail)
  }

  @Test fun http错误保留状态与服务端消息() {
    val raw = "{\"error\":{\"message\":\"denied\"}}"
    val fail = exchange(raw, 401).first as DevApiResult.Fail
    assertEquals  (401, fail.statusCode)
    assertEquals(raw, fail.raw)
    assertTrue(fail.message.contains("denied"))
  }

  @Test fun 请求体默认非流式且显式开关写入最终报文() {
    val friend = User("stream_friend", "朋友", 0)
    val history = listOf(Msg(User.Me, "你好"))
    val defaultPayload = JSONObject(ChatService.payload("model", friend, history, emptyList(), null))
    val enabledPayload = JSONObject(ChatService.payload("model", friend, history, emptyList(), null, stream = true))
    val disabledPayload = JSONObject(ChatService.payload("model", friend, history, emptyList(), null, stream = false))
    assertFalse(defaultPayload.getBoolean("stream"))
    assertTrue(enabledPayload.getBoolean("stream"))
    assertFalse(disabledPayload.getBoolean("stream"))
  }
}
