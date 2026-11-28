package com.reimei.intersect.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI 兼容接口的地址拼法与请求体模板。
 *
 * 这套协议被三处用到:聊天主链路([ChatService])、API KEY 页的探测([ApiProbe])、
 * 开发者控制台的直发([DevRequestConfig])。地址拼法原先各抄一份,结果
 * 「用户把 /v1/chat/completions 写全了」这种情况在不同入口表现不一致 —— 有的能通,
 * 有的会拼成 `/v1/chat/completions/chat/completions`。这里收成唯一实现。
 *
 * 只做纯字符串与 JSON 拼接:不发请求、不碰 Context,所以 JVM 单测能直接覆盖。
 */
internal object OpenAiProtocol {

  /** 用户填的地址可能带首尾空白与尾斜杠;先规整,后面所有拼法都基于它。 */
  fun normalize(url: String): String = url.trim().trimEnd('/')

  /** chat/completions 的完整地址:base_url 补全,已经写全的不再重复拼。 */
  fun chatEndpoint(url: String): String {
    val base = normalize(url)
    return if (base.endsWith(CHAT_PATH)) base else base + CHAT_PATH
  }

  /** GET /models 的地址:用户可能把接口路径写全了,先削掉再拼 /models。 */
  fun modelsEndpoint(url: String): String {
    var base = normalize(url)
    // 顺序要紧:先试最长的后缀,否则 /chat/completions 会被 /completions 削成半截
    for (suffix in STRIPPABLE_SUFFIXES) {
      if (base.endsWith(suffix)) {
        base = base.removeSuffix(suffix)
        break
      }
    }
    return base.trimEnd('/') + MODELS_PATH
  }

  /**
   * 连通性测试用的最小请求体:一句话 + 极小的 max_tokens,只看链路通不通。
   *
   * 回执正文界面上一个字符都不展示,所以既不需要让模型写长,也不需要多给 token。
   */
  fun testPayload(model: String, prompt: String, maxTokens: Int = TEST_MAX_TOKENS): String =
    JSONObject().apply {
      put("model", model)
      put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
      put("max_tokens", maxTokens)
      put("stream", false)
    }.toString()

  /**
   * 「一条 user 消息」的请求体模板:前置分析、一次性问句这类不带角色卡的请求都走这一份。
   *
   * 字段名写错在编译期看不出来,只有发出去才会被服务端拒绝,所以模板只留一处。
   * 思考参数按服务商写法补,由 [ThinkingToggle] 决定写成哪种字段。
   */
  fun singleUserPayload(
    model: String,
    url: String,
    prompt: String,
    temperature: Double,
    thinking: Boolean = false,
  ): String {
    val body = JSONObject()
      .put("model", model)
      .put("temperature", temperature)
      .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
      .put("stream", false)
    ThinkingToggle.apply(body, model, url, thinking)
    return body.toString()
  }

  private const val CHAT_PATH = "/chat/completions"
  private const val MODELS_PATH = "/models"
  private val STRIPPABLE_SUFFIXES = listOf(CHAT_PATH, "/completions", MODELS_PATH)
  private const val TEST_MAX_TOKENS = 16
}
