package com.reimei.intersect.data

/**
 * 流式响应里的 usage 处理规则(纯逻辑,不碰网络也不碰 org.json)。
 *
 * 三条事实决定了这块代码的形状:
 * 1. OpenAI 兼容接口**只有**在请求体里写了 `stream_options.include_usage` 才会在流里回 usage,
 *    而且把它单独放在倒数第二帧(`choices` 为空);不写就永远拿不到,费用也就无从记起;
 * 2. 有的服务商(或私有网关)不认这个参数,会直接回 400 —— 不支持的参数不该让整次请求失败,
 *    所以 [rejectsStreamOptions] 负责把这种失败认出来,调用方去掉参数重发一次;
 * 3. 拿不到 usage 时**不许编**:宁可这次不落流水,也不能记一个 0 token / 0 元的假账单。
 *
 * 这里只放能用 JVM 单测盯住的判断,真正的读取仍在 [DevApiClient.chatStream]。
 */
object StreamUsage {

  /** 终止标记:SSE 里唯一表示「说完了」的信号。 */
  const val DONE = "[DONE]"

  /** 这一帧数据是不是终止标记(服务端可能带前后空白)。 */
  fun isDone(payload: String): Boolean = payload.trim() == DONE

  /**
   * 累积流式 usage:后到的非空值覆盖先到的。
   *
   * 服务商要么只在末帧给一份,要么每帧都给同一份;两种都不该让先到的空值抹掉后到的真值,
   * 也不该让后到的重复帧把先到的真值清空 —— 于是只有「来了非空值」才覆盖。
   */
  fun merge(previous: ApiUsage?, incoming: ApiUsage?): ApiUsage? = incoming ?: previous

  /**
   * 服务商是不是**因为不认 stream_options 而**拒绝了这次请求。
   *
   * 判据刻意保守:必须是客户端错误(4xx),而且错误文本里出现了这个参数的名字 ——
   * 只凭状态码重发会把鉴权失败、额度不足也重试一遍,那是白花一次钱。
   */
  fun rejectsStreamOptions(statusCode: Int, errorText: String): Boolean {
    if (statusCode !in 400..499) return false
    val text = errorText.lowercase()
    return text.contains("stream_options") || text.contains("include_usage")
  }
}
