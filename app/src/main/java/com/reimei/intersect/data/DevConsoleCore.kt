package com.reimei.intersect.data

import org.json.JSONObject

/** Stateless console request preparation and transport. No storage or usage accounting. */
object DevConsoleCore {
  fun prepare(
    config: DevRequestConfig,
    messages: List<DevMsg>,
    character: DevCharacter = DevCharacter(),
    items: List<Item> = emptyList(),
    memory: ImmediateMemoryState? = null,
  ): String = config.payload(messages, character, items, memory)

  /**
   * Sends the edited payload unchanged to a prebuilt endpoint. If using a stored key,
   * the caller must bind it to the endpoint via [DevConsoleEndpoint.normalize] before calling.
   * JSON, HTTP errors and SSE share one 1 MiB response byte limit.
   */
  suspend fun send(
    apiKey: String,
    payload: String,
    endpoint: String,
    onRequestCancelled: () -> Unit = {},
    onRequestResult: (DevApiResult) -> Unit = {},
    onCancelledUsage: (ApiUsage?) -> Unit = {},
    onDelta: suspend (String, String) -> Unit = { _, _ -> },
  ): DevConsoleResponse {
    val streaming = runCatching { JSONObject(payload).optBoolean("stream", false) }.getOrDefault(false)
    return DevApiClient.sendConsole(apiKey, payload, endpoint, streaming,
      onRequestCancelled, onRequestResult, onCancelledUsage, onDelta)
  }
}

/**
 * 控制台响应捕获的两个标记(纯函数,JVM 单测直接盯住)。
 *
 * - [truncated]:没读到 EOF(字节上限 / 读失败)或解码不是合法 UTF-8 —— 拿到的不是完整原文;
 * - [exact]:完整读到了 EOF、解码无损,并且没有在 SSE 终止标记处被主动截停
 *   (主动截停时流的尾巴根本没读,不能算「完整原文」)。
 */
internal fun consoleCaptureFlags(
  eof: Boolean,
  incomplete: Boolean,
  invalidUtf8: Boolean,
  stopped: Boolean,
): Pair<Boolean, Boolean> {
  val truncated = incomplete || invalidUtf8
  val exact = eof && !truncated && !stopped
  return exact to truncated
}

data class DevConsoleResponse(
  val result: DevApiResult,
  val response: String,
  /** Complete response body observed through EOF and decoded as UTF-8 without loss. */
  val rawExact: Boolean,
  /** Capture was cut by the byte limit, a read failure, or invalid UTF-8. */
  val truncated: Boolean = false,
)
