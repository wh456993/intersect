package com.reimei.intersect.data

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * 一次调用服务端回执里的用量,token 数都由服务商给出,本地只负责折算成钱(见 [Pricing])。
 *
 * [cachedTokens] 是输入里命中缓存的那部分(它已经包含在 [promptTokens] 里,不是额外的一份):
 * 计费时要先把这部分从输入里拆出来按缓存价算。
 */
data class ApiUsage(
  val promptTokens: Int,
  val completionTokens: Int,
  val cachedTokens: Int,
  val totalTokens: Int,
  /**
   * 写进缓存的 token 数(Anthropic 系的 `cache_creation_input_tokens`)。
   *
   * 这一阶段**不参与计价**(计价公式与 v1 一致),只记进统计库备查;
   * 服务商不回这个字段就是 0。
   */
  val cacheWriteTokens: Int = 0,
  /** 推理 token(`completion_tokens_details.reasoning_tokens`),它通常已含在输出里,同样只记录不计费。 */
  val reasoningTokens: Int = 0,
)

/** 开发者控制台一次请求的结果;[raw] 是服务商的原始响应体,原样展示在「报文」里。 */
sealed class DevApiResult {
  abstract val statusCode: Int
  abstract val raw: String

  data class Ok(
    val text: String,
    override val statusCode: Int,
    override val raw: String,
    /** 响应体里的 usage;服务商没回就是 null(消耗统计据此决定要不要记一条流水)。 */
    val usage: ApiUsage? = null,
    /**
     * 思考过程(响应里的 `reasoning_content`):与正文分开带回去,界面上折起来展示。
     *
     * 没有思考 / 没开思考的服务商返回空串。正文为空、只剩思考过程时 [text] 就是它自己,
     * 这种情况调用方不该再把 [reasoning] 当第二份内容展示(见 [com.reimei.intersect.data.ChatService.reply])。
     */
    val reasoning: String = "",
  ) : DevApiResult()

  data class Fail(
    val message: String,
    override val statusCode: Int,
    override val raw: String,
    val usage: ApiUsage? = null,
    /** The raw response is incomplete (a limit was exceeded or reading failed before EOF). */
    val rawTruncated: Boolean = false,
  ) : DevApiResult()
}

/**
 * 极简的 OpenAI 协议客户端。
 *
 * 不引第三方库(HttpURLConnection 就够),也不做重试/流式:链路越直白越好,
 * 出错时把状态码与服务端原文带回去。
 *
 * 用在两处:开发者控制台的对话([com.reimei.intersect.ui.DevConsole]),
 * 以及 API KEY 管理页的「测试连接」([ApiProbe.test])。
 */
object DevApiClient {
  private const val CONNECT_TIMEOUT = 30_000
  private const val READ_TIMEOUT = 120_000
  private const val MAX_BODY_CHARS = 4 * 1024 * 1024
  private const val MAX_SSE_LINE_CHARS = 1024 * 1024
  private const val MAX_SSE_EVENT_CHARS = 2 * 1024 * 1024
  private const val MAX_OUTPUT_CHARS = 4 * 1024 * 1024

  internal class ResponseLimitException(part: String) : Exception("响应超过大小限制: $part")

  // Never run disconnect on the cancelling thread. Bound both workers and pending cleanups;
  // if saturated, the IO thread still disconnects when its socket timeout/read returns.
  private val disconnectExecutor = java.util.concurrent.ThreadPoolExecutor(
    2, 2, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
    java.util.concurrent.ArrayBlockingQueue<Runnable>(64),
    { task -> Thread(task, "dev-api-disconnect").apply { isDaemon = true } },
  )

  private class DisconnectOnce(private val connection: HttpURLConnection) {
    private val claimed = java.util.concurrent.atomic.AtomicBoolean(false)
    fun disconnect() {
      if (claimed.compareAndSet(false, true)) runCatching { connection.disconnect() }
    }
    fun cancel() {
      try { disconnectExecutor.execute { disconnect() } }
      catch (_: java.util.concurrent.RejectedExecutionException) { /* IO cleanup remains responsible. */ }
    }
  }

  private class BodyReadException(cause: Exception, val raw: String, val incomplete: Boolean) : Exception(cause.message, cause)

  // Read at most limit+1 characters, including for error bodies without Content-Length.
  private fun readBody(stream: java.io.InputStream?): Pair<String, Boolean> {
    if (stream == null) return "" to false
    val out = StringBuilder()
    var eof = false
    try {
      return stream.bufferedReader(Charsets.UTF_8).use { reader ->
        val buffer = CharArray(8192)
        while (out.length < MAX_BODY_CHARS) {
          val count = reader.read(buffer, 0, minOf(buffer.size, MAX_BODY_CHARS - out.length))
          if (count < 0) { eof = true; return@use out.toString() to false }
          out.append(buffer, 0, count)
        }
        val extra = reader.read()
        eof = extra == -1
        out.toString() to !eof
      }
    } catch (e: Exception) {
      throw BodyReadException(e, out.toString(), !eof)
    }
  }

  // BufferedReader.readLine() has no bound. Keep CR, LF and CRLF semantics without
  // allocating an arbitrarily long line before checking its length.
  private fun readSseLine(reader: java.io.PushbackReader): String? {
    val line = StringBuilder()
    while (true) {
      val c = reader.read()
      if (c == -1) return if (line.isEmpty()) null else line.toString()
      if (c == '\n'.code) return line.toString()
      if (c == '\r'.code) {
        val next = reader.read()
        if (next != -1 && next != '\n'.code) reader.unread(next)
        return line.toString()
      }
      if (line.length == MAX_SSE_LINE_CHARS) throw ResponseLimitException("SSE 行")
      line.append(c.toChar())
    }
  }

  @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
  suspend fun chat(
    apiKey: String,
    payload: String,
    endpoint: String,
    /** 拿到连接(以及结束时传 null)的通知:[ApiProbe] 用它来在取消/超时时把请求提前抡断。 */
    onConnection: (HttpURLConnection?) -> Unit = {},
    /**
     * 连接 / 读取阶段的 socket 超时。
     *
     * 默认值给开发者控制台用(愿意等模型)。[ApiProbe] 会传更短的连接上限:
     * 地址根本不可达时,等 30 秒才知道「连不上」太慢,占掉的还是整次探测的总时限。
     */
    connectTimeoutMs: Int = CONNECT_TIMEOUT,
    readTimeoutMs: Int = READ_TIMEOUT,
    followRedirects: Boolean = true,
    onRequestStarted: () -> Unit = {},
    onRequestCancelled: () -> Unit = {},
    onRequestResult: (DevApiResult) -> Unit = {},
  ): DevApiResult {
    // 结果在 IO 内发布,避免 withContext 返回投递取消时丢失。
    var started = false
    var completed = false
    try {
      return withContext(Dispatchers.IO) {
      var conn: HttpURLConnection? = null
      var cancellationHandle: kotlinx.coroutines.DisposableHandle? = null
      var cleanup: DisconnectOnce? = null
      var responseCode = 0
      try {
        conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          instanceFollowRedirects = followRedirects
          connectTimeout = connectTimeoutMs
          readTimeout = readTimeoutMs
          doOutput = true
          setRequestProperty("Content-Type", "application/json; charset=utf-8")
          setRequestProperty("Accept", "application/json")
          if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        onConnection(conn)
        val disconnect = DisconnectOnce(conn)
        cleanup = disconnect
        cancellationHandle = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
          if (cause != null) disconnect.cancel()
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        onRequestStarted()
        started = true
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        responseCode = code
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val (raw, truncated) = readBody(stream)

        fun finish(result: DevApiResult): DevApiResult {
          completed = true
          runCatching { onRequestResult(result) }
          return result
        }
        if (truncated) {
          return@withContext finish(DevApiResult.Fail("响应超过大小限制: 响应体", code, raw, rawTruncated = true))
        }
        if (code !in 200..299) {
          return@withContext finish(DevApiResult.Fail(errorMessage(raw, code), code, raw))
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull()
          ?: return@withContext finish(DevApiResult.Fail("响应不是合法 JSON:${raw.take(300)}", code, raw))
        val usage = usageOf(obj)
        val message = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val content = message?.optString("content").orEmpty()
        // 推理模型的思考过程单独给了字段:正文之外的内容,之前被当成正文的兜底用掉了
        val reasoning = message?.optString("reasoning_content").orEmpty()
        val text = content.ifBlank { reasoning }
        finish(if (text.isBlank()) {
          DevApiResult.Fail("响应里没有正文:${raw.take(300)}", code, raw, usage)
        } else {
          DevApiResult.Ok(text, code, raw, usage, reasoning)
        })
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        // disconnect 可能以 IOException 结束阻塞 IO;取消仍须传播。
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val bodyError = e as? BodyReadException
        DevApiResult.Fail(e.message ?: "请求失败(原因未知)", responseCode, bodyError?.raw.orEmpty(), rawTruncated = bodyError?.incomplete ?: false).also {
          if (started) { completed = true; runCatching { onRequestResult(it) } }
        }
      } finally {
        cancellationHandle?.dispose()
        if (cleanup != null) cleanup.disconnect() else conn?.disconnect()
        onConnection(null)
      }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      if (started && !completed) runCatching { onRequestCancelled() }
      throw e
    }
  }

  /** 读取 OpenAI 兼容 SSE;只有收到终止标记才提交完整回复。 */
  @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
  suspend fun chatStream(apiKey: String, payload: String, endpoint: String, onRequestStarted: () -> Unit = {}, onRequestCancelled: () -> Unit = {}, onRequestResult: (DevApiResult) -> Unit = {}, onCancelledUsage: (ApiUsage?) -> Unit = {}, onRawLine: (String) -> Unit = {}, onRawBytes: (ByteArray, Int, Int) -> Unit = { _, _, _ -> }, onDelta: suspend (String, String) -> Unit): DevApiResult {
    var started = false
    var completed = false
    var usage: ApiUsage? = null
    fun finish(result: DevApiResult): DevApiResult {
      completed = true
      runCatching { onRequestResult(result) }
      return result
    }
    try {
      return withContext(Dispatchers.IO) {
      var conn: HttpURLConnection? = null
      var cancellationHandle: kotlinx.coroutines.DisposableHandle? = null
      var cleanup: DisconnectOnce? = null
      var responseCode = 0
      try {
        conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
          requestMethod = "POST"
          connectTimeout = CONNECT_TIMEOUT
          readTimeout = READ_TIMEOUT
          doOutput = true
          setRequestProperty("Content-Type", "application/json; charset=utf-8")
          setRequestProperty("Accept", "text/event-stream")
          if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        val disconnect = DisconnectOnce(conn)
        cleanup = disconnect
        cancellationHandle = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
          if (cause != null) disconnect.cancel()
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        onRequestStarted()
        started = true
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        responseCode = code
        if (code !in 200..299) {
          val (raw, truncated) = readBody(conn.errorStream)
          return@withContext finish(if (truncated)
            DevApiResult.Fail("响应超过大小限制: 响应体", code, raw, rawTruncated = true)
          else DevApiResult.Fail(errorMessage(raw, code), code, raw))
        }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        var done = false
        val data = mutableListOf<String>()
        var eventChars = 0
        suspend fun dispatch() {
          if (data.isEmpty()) return
          val raw = data.joinToString("\n")
          data.clear()
          eventChars = 0
          // 终止标记的判定放在 [StreamUsage] 里:它是纯函数,JVM 单测能直接盯住
          if (StreamUsage.isDone(raw)) { done = true; return }
          val obj = JSONObject(raw)
          usage = StreamUsage.merge(usage, usageOf(obj))
          if (obj.has("error")) throw IllegalStateException(errorMessage(raw, code))
          // usage 一般只出现在倒数第二帧(choices 为空);每帧覆盖,空值不抹掉已有的值
          val delta = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
          val content = delta?.let { if (it.isNull("content")) "" else it.optString("content", "") }.orEmpty()
          val thought = delta?.let { if (it.isNull("reasoning_content")) "" else it.optString("reasoning_content", "") }.orEmpty()
          if (content.length > MAX_OUTPUT_CHARS - text.length || thought.length > MAX_OUTPUT_CHARS - reasoning.length)
            throw ResponseLimitException("流式正文或思考内容")
          text.append(content); reasoning.append(thought)
          if (content.isNotEmpty() || thought.isNotEmpty()) onDelta(content, thought)
        }
        val captured = object : java.io.FilterInputStream(conn.inputStream) {
          override fun read(): Int {
            val value = `in`.read()
            if (value >= 0) onRawBytes(byteArrayOf(value.toByte()), 0, 1)
            return value
          }
          override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = `in`.read(b, off, len)
            if (count > 0) onRawBytes(b, off, count)
            return count
          }
        }
        java.io.PushbackReader(captured.bufferedReader(Charsets.UTF_8), 1).use { reader ->
          while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val line = readSseLine(reader) ?: break
            onRawLine(line)
            if (line.isEmpty()) { dispatch(); eventChars = 0; if (done) break }
            else {
              // Count all fields, including comments and empty data lines, to bound an event.
              if (line.length + 1 > MAX_SSE_EVENT_CHARS - eventChars) throw ResponseLimitException("SSE 事件")
              eventChars += line.length + 1
              if (line == "data") data.add("")
              else if (line.startsWith("data:")) data.add(line.substring(5).removePrefix(" "))
            }
          }
          if (!done) dispatch()
        }
        val result = text.toString().ifBlank { reasoning.toString() }
        finish(when {
          !done -> DevApiResult.Fail("流式响应意外中断", code, "", usage)
          result.isBlank() -> DevApiResult.Fail("响应里没有正文", code, "", usage)
          else -> DevApiResult.Ok(result, code, "", usage, reasoning.toString())
        })
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      }
      catch (e: Exception) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val bodyError = e as? BodyReadException
        DevApiResult.Fail(e.message ?: "流式请求失败", responseCode, bodyError?.raw.orEmpty(), usage, bodyError?.incomplete ?: false).let { if (started) finish(it) else it }
      }
      finally { cancellationHandle?.dispose(); if (cleanup != null) cleanup.disconnect() else conn?.disconnect() }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      if (started && !completed) {
        runCatching { onCancelledUsage(usage) }
        runCatching { onRequestCancelled() }
      }
      throw e
    }
  }

  private const val CONSOLE_BODY_LIMIT = 1024 * 1024

  /** Shared byte budget for JSON, SSE and HTTP error bodies, including bodies of unknown length. */
  internal class ConsoleBody {
    val bytes = ByteArray(CONSOLE_BODY_LIMIT)
    var size = 0
      private set
    var eof = false
      private set
    var incomplete = false
      private set
    /** Capture was cut deliberately (SSE terminator): the stream tail was never read. */
    var stopped = false
      private set

    fun markIncomplete() { incomplete = true }

    fun readMore(input: InputStream?): Boolean {
      if (eof) return false
      try {
        if (input == null) {
          eof = true
          return false
        }
        if (size == bytes.size) {
          // A full buffer is not itself evidence of truncation.
          if (input.read() != -1) throw ResponseLimitException("响应体 (1 MiB)")
          eof = true
          return false
        }
        val count = input.read(bytes, size, minOf(8192, bytes.size - size))
        if (count < 0) {
          eof = true
          return false
        }
        if (count == 0) throw java.io.IOException("响应读取未取得进展")
        size += count
        return true
      } catch (e: Exception) {
        incomplete = true
        throw e
      }
    }

    fun stopAt(end: Int) {
      // Input may have read beyond the SSE terminator. Do not expose that as part of the capture.
      size = end
      stopped = true
    }

    fun decode(): Pair<String, Boolean> {
      // REPORT is the decoder default. On malformed input preserve only the valid prefix;
      // at a byte cutoff, a partial code point isn't a malformed complete response.
      val chars = CharBuffer.allocate(size)
      val result = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size), chars, eof)
      chars.flip()
      return chars.toString() to result.isError
    }

    fun decodeLine(start: Int, end: Int): String = Charsets.UTF_8.newDecoder()
      .decode(ByteBuffer.wrap(bytes, start, end - start)).toString()
  }

  internal data class ConsoleStreamResult(val text: String, val reasoning: String, val done: Boolean)
  internal class ConsoleStreamError(message: String) : Exception(message)

  internal suspend fun readConsoleSse(
    input: InputStream,
    body: ConsoleBody,
    code: Int,
    onUsage: (ApiUsage?) -> Unit,
    onDelta: suspend (String, String) -> Unit,
  ): ConsoleStreamResult {
    val text = StringBuilder()
    val reasoning = StringBuilder()
    val data = StringBuilder()
    var hasData = false
    var firstLine = true
    var skipLf = false
    var start = 0
    var cursor = 0
    while (body.readMore(input)) {
      kotlinx.coroutines.currentCoroutineContext().ensureActive()
      while (cursor < body.size) {
        val end = cursor
        val b = body.bytes[cursor++].toInt()
        if (skipLf) {
          skipLf = false
          if (b == 10) { start = cursor; continue }
        }
        if (b != 10 && b != 13) continue
        var line = body.decodeLine(start, end)
        start = cursor
        skipLf = b == 13
        if (firstLine) {
          firstLine = false
          line = line.removePrefix("\uFEFF")
        }
        if (line.isEmpty()) {
          if (!hasData) continue
          val event = data.toString()
          data.setLength(0)
          hasData = false
          if (StreamUsage.isDone(event)) {
            // CR completes the line immediately. Include its LF only if already read.
            if (skipLf && cursor < body.size && body.bytes[cursor].toInt() == 10) cursor++
            body.stopAt(cursor)
            return ConsoleStreamResult(text.toString(), reasoning.toString(), true)
          }
          // 心跳帧:空的 data: 事件没有正文,跳过它(而不是让 JSON 解析报错把整次请求判成失败)
          if (event.isBlank()) continue
          val obj = JSONObject(event)
          onUsage(usageOf(obj))
          if (obj.has("error")) throw ConsoleStreamError(errorMessage(event, code))
          val delta = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
          val content = delta?.let { if (it.isNull("content")) "" else it.optString("content", "") }.orEmpty()
          val thought = delta?.let { if (it.isNull("reasoning_content")) "" else it.optString("reasoning_content", "") }.orEmpty()
          text.append(content)
          reasoning.append(thought)
          kotlinx.coroutines.currentCoroutineContext().ensureActive()
          if (content.isNotEmpty() || thought.isNotEmpty()) onDelta(content, thought)
        } else if (line == "data" || line.startsWith("data:")) {
          if (hasData) data.append('\n')
          hasData = true
          if (line.length > 4) data.append(line.substring(5).removePrefix(" "))
        }
      }
    }
    // EOF does not dispatch a pending (not blank-line-terminated) SSE event.
    return ConsoleStreamResult(text.toString(), reasoning.toString(), false)
  }

  /** Strict transport is console-only. Do not opt shared chat/probe/memory callers into it. */
  @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
  internal suspend fun sendConsole(
    apiKey: String,
    payload: String,
    endpoint: String,
    streaming: Boolean,
    onRequestCancelled: () -> Unit,
    onRequestResult: (DevApiResult) -> Unit,
    onCancelledUsage: (ApiUsage?) -> Unit,
    onDelta: suspend (String, String) -> Unit,
  ): DevConsoleResponse {
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    val target = DevConsoleEndpoint.forTransport(endpoint) ?: return DevConsoleResponse(
      DevApiResult.Fail("控制台需要有效的 HTTPS 请求地址", 0, ""), "", false,
    )
    val terminal = AtomicInteger(0) // 0 = pending, 1 = result, 2 = cancelled
    var started = false
    var usage: ApiUsage? = null
    try {
      return withContext(Dispatchers.IO) {
        val context = kotlinx.coroutines.currentCoroutineContext()
        var cleanup: DisconnectOnce? = null
        var cancellationHandle: kotlinx.coroutines.DisposableHandle? = null
        var input: InputStream? = null
        var code = 0
        var body: ConsoleBody? = null
        // Once bytes have been read, always finalize the same capture for the return value and callback.
        data class Parsed(val text: String = "", val reasoning: String = "", val failure: String? = null)
        try {
          val parsed = try {
            val conn = URL(target).openConnection() as HttpURLConnection
            val disconnect = DisconnectOnce(conn)
            cleanup = disconnect
            cancellationHandle = context[kotlinx.coroutines.Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
              if (cause != null) {
                terminal.compareAndSet(0, 2)
                disconnect.cancel()
              }
            }
            context.ensureActive()
            val request = payload.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.doOutput = true
            conn.useCaches = false
            conn.setFixedLengthStreamingMode(request.size)
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("Accept", if (streaming) "text/event-stream" else "application/json")
            if (apiKey.isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
            context.ensureActive()
            started = true
            conn.outputStream.use { it.write(request) }
            code = conn.responseCode
            context.ensureActive()
            val capture = ConsoleBody()
            body = capture
            val stream = try {
              if (code >= 400) conn.errorStream else conn.inputStream
            } catch (e: Exception) {
              capture.markIncomplete()
              throw e
            }
            input = stream
            if (streaming && code in 200..299 && stream != null) {
              val result = readConsoleSse(stream, capture, code, { usage = StreamUsage.merge(usage, it) }, onDelta)
              val text = result.text.ifBlank { result.reasoning }
              when {
                !result.done -> Parsed(failure = "流式响应意外中断")
                text.isBlank() -> Parsed(failure = "响应里没有正文")
                else -> Parsed(text, result.reasoning)
              }
            } else {
              while (capture.readMore(stream)) context.ensureActive()
              Parsed()
            }
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            context.ensureActive() // disconnect may have surfaced as an IOException
            Parsed(failure = when (e) {
              is ResponseLimitException, is ConsoleStreamError -> e.message
              is java.nio.charset.CharacterCodingException -> "响应不是合法 UTF-8"
              else -> if (code > 0) "HTTP $code: 读取或解析响应失败" else "控制台请求失败"
            })
          }
          val capture = body
          val (raw, invalidUtf8) = capture?.decode() ?: ("" to false)
          val (exact, truncated) = consoleCaptureFlags(
            eof = capture?.eof == true,
            incomplete = capture?.incomplete == true,
            invalidUtf8 = invalidUtf8,
            stopped = capture?.stopped == true,
          )
          val failure = parsed.failure
          val result = when {
            invalidUtf8 -> DevApiResult.Fail("响应不是合法 UTF-8", code, raw, usage, true)
            failure != null -> DevApiResult.Fail(failure, code, raw, usage, truncated)
            code !in 200..299 -> DevApiResult.Fail(errorMessage(raw, code), code, raw)
            streaming && parsed.text.isNotBlank() -> DevApiResult.Ok(parsed.text, code, raw, usage, parsed.reasoning)
            streaming -> DevApiResult.Fail("流式响应意外中断", code, raw, usage)
            else -> consoleJsonResult(raw, code)
          }
          context.ensureActive()
          // Error text may echo the request headers (some gateways do): redact before it reaches the UI.
          val safe = if (result is DevApiResult.Fail) result.copy(
            message = DevRedact.mask(result.message, DevRedact.patternFor(listOf(apiKey))),
          ) else result
          if (started && terminal.compareAndSet(0, 1)) runCatching { onRequestResult(safe) }
          else context.ensureActive()
          DevConsoleResponse(safe, raw, exact, truncated)
        } finally {
          try {
            cleanup?.disconnect()
            runCatching { input?.close() }
          } finally {
            cancellationHandle?.dispose()
          }
        }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      terminal.compareAndSet(0, 2)
      if (started && terminal.get() == 2) {
        runCatching { onCancelledUsage(usage) }
        runCatching { onRequestCancelled() }
      }
      throw e
    }
  }

  private fun consoleJsonResult(raw: String, code: Int): DevApiResult {
    val obj = runCatching { JSONObject(raw) }.getOrNull()
      ?: return DevApiResult.Fail("响应不是合法 JSON:${raw.take(300)}", code, raw)
    val usage = usageOf(obj)
    val message = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
    val reasoning = message?.optString("reasoning_content").orEmpty()
    val text = message?.optString("content").orEmpty().ifBlank { reasoning }
    return if (text.isBlank()) DevApiResult.Fail("响应里没有正文:${raw.take(300)}", code, raw, usage)
    else DevApiResult.Ok(text, code, raw, usage, reasoning)
  }

  /**
   * 从响应体里取 usage;取不到就返回 null(不编造 token 数)。
   *
   * 这里只做「从 JSON 里把字段读出来」,归一化交给 [apiUsageOf] —— 那部分是纯函数,
   * JVM 单测可以直接盯住流式末帧 / 非流式响应共用的这套规则。
   */
  /** 失败响应也可能携带顶层 usage(例如 HTTP 错误或成功但缺少正文)。 */
  internal fun usageOf(result: DevApiResult?): ApiUsage? = when (result) {
    is DevApiResult.Ok -> result.usage
    is DevApiResult.Fail -> result.usage ?: runCatching { usageOf(JSONObject(result.raw)) }.getOrNull()
    null -> null
  }

  internal fun usageOf(body: JSONObject): ApiUsage? {
    val usage = body.optJSONObject("usage") ?: return null
    return apiUsageOf(
      prompt = usage.optOrNull("prompt_tokens"),
      completion = usage.optOrNull("completion_tokens"),
      // 缓存命中数有两种写法:OpenAI 系的 prompt_tokens_details.cached_tokens,
      // 以及 DeepSeek 的 prompt_cache_hit_tokens
      cachedOpenAi = usage.optJSONObject("prompt_tokens_details")?.optOrNull("cached_tokens"),
      cachedDeepSeek = usage.optOrNull("prompt_cache_hit_tokens"),
      total = usage.optOrNull("total_tokens"),
      cacheWrite = usage.optOrNull("cache_creation_input_tokens"),
      reasoning = usage.optJSONObject("completion_tokens_details")?.optOrNull("reasoning_tokens"),
    )
  }

  /** 字段缺失时返回 null(而不是 0):「没给」与「给了 0」在统计里是两件事。 */
  private fun JSONObject.optOrNull(name: String): Int? = if (has(name)) optInt(name, 0) else null

  /** 服务端错误体形如 {"error":{"message":"..."}},取不到就把原文截一段。 */
  internal fun errorMessage(raw: String, code: Int): String {
    val parsed = runCatching {
      JSONObject(raw).opt("error")?.let { error ->
        when (error) {
          is JSONObject -> error.optString("message")
          else -> error.toString()
        }
      }
    }.getOrNull()
    return if (!parsed.isNullOrBlank()) {
      "HTTP $code: $parsed"
    } else {
      "HTTP $code: ${raw.take(300).ifBlank { "没有响应体" }}"
    }
  }
}

/**
 * 把从 JSON 里读出来的原始 token 数归一成一份 [ApiUsage](纯函数,可 JVM 单测)。
 *
 * 与 [DevApiClient.usageOf] 分工:那边只管「按字段名把数字读出来」,这里只管「怎么解释」。
 * 分开之后流式末帧、非流式响应、以及将来任何新协议都共用同一套归一规则,统计口径不会漂。
 *
 * 三条规则:
 * - **一个 token 数都没有** ⇒ 返回 null。服务商回了 `"usage": {}` 或压根没回 usage,
 *   都等于「这次消耗无法计量」,绝不能记成 0 token 的假账单;
 * - **给了 0 就是 0**:字段存在即为事实,不拿别的字段去补;
 * - `total_tokens` 缺失时用 prompt + completion 求和 —— 这是从已有事实算出来的,
 *   不是猜的(缺的那一项本就是这两者之和)。
 */
internal fun apiUsageOf(
  prompt: Int?,
  completion: Int?,
  cachedOpenAi: Int?,
  cachedDeepSeek: Int?,
  total: Int?,
  cacheWrite: Int?,
  reasoning: Int?,
): ApiUsage? {
  if (prompt == null && completion == null && total == null) return null
  val promptTokens = (prompt ?: 0).coerceAtLeast(0)
  val completionTokens = (completion ?: 0).coerceAtLeast(0)
  // 缓存命中数有两种写法:OpenAI 系优先,DeepSeek 的 prompt_cache_hit_tokens 兜底
  val cached = (cachedOpenAi ?: cachedDeepSeek ?: 0).coerceIn(0, promptTokens)
  return ApiUsage(
    promptTokens = promptTokens,
    completionTokens = completionTokens,
    cachedTokens = cached,
    totalTokens = (total ?: (promptTokens + completionTokens)).coerceAtLeast(0),
    // 缓存写入 / 推理 token 这一阶段只记录不计费,缺失就是 0
    cacheWriteTokens = (cacheWrite ?: 0).coerceAtLeast(0),
    reasoningTokens = (reasoning ?: 0).coerceAtLeast(0),
  )
}
