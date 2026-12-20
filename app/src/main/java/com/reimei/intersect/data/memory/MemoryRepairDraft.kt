package com.reimei.intersect.data.memory

import android.util.JsonReader
import android.util.JsonToken
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiProbe
import com.reimei.intersect.data.ApiUsage
import com.reimei.intersect.data.DevApiClient
import com.reimei.intersect.data.DevApiResult
import com.reimei.intersect.data.MemoryRounds
import com.reimei.intersect.data.Msg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader
import java.net.URL

/**
 * 记忆修复的**单次请求**:一次调用换回一段可用正文,结果只当草稿,不碰数据库。
 *
 * 与实时总结([MicroSummarizer] / [NodeSummarizer])的分工:
 * - 实时总结用固定标签(`[正文]` / `[评分]` / `[状态]`)输出,容错优先;
 * - 修复要求**严格 JSON**:它是一次性重建、要整批替换现有记忆,格式跑偏就必须整批作废,
 *   不能像实时总结那样「尽量救回来」—— 一知半解的记忆比没有记忆更糟。
 *
 * 所以这里的 [parse] 是 fail-closed 的:重复键、注释、单引号、尾逗号、非整数、
 * 覆盖轮数对不上、多出任何尾随字符,一律判失败(单测钉住)。
 * 解析成功之后正文仍要过 [NodeSummarizer.sanitize] 与 [NodeSummarizer.isBodyUsable] ——
 * 模型把英文推理塞进 JSON 字段时,JSON 合法不代表正文可用。
 *
 * 真正落库、替换、备份、并发保护在 [MemoryRepair] 里,本文件只负责「发一次请求 + 解一次 JSON」。
 */
object MemoryRepairDraft {

  /** 两段提示词的温度:重建要稳,不要发挥。 */
  const val TEMPERATURE = 0.3

  /**
   * 微总结那一段:20 轮原文 → 一段记忆正文 + 评分。
   *
   * 字段名与 [parse] 一一对应;`covered_rounds` 让模型自报覆盖了多少轮 ——
   * 与输入轮数不符(少了/多了)就说明它没读全,直接作废。
   */
  val MICRO_PROMPT: String = listOf(
    "你是长对话的记忆重建器。把这一批角色扮演对话压缩成一段记忆正文。",
    "要求:",
    "1. 用第三人称,以「用户」和「角色」称呼双方,写清发生了什么、说定了什么、还有哪些没解决的线索。",
    "2. 保留对后续对话有用的东西:称呼、关系、地点、物品、约定、情绪走向;不要逐轮罗列,不要复述原话。",
    "3. 正文控制在 ${MicroSummarizer.MIN_TOKENS}~${MicroSummarizer.MAX_TOKENS} token 之间,按内容多少取合适的长度,不要注水。",
    "4. 只依据给出的原文,不要编造没有发生过的事。",
    "5. 只输出一个 JSON 对象,不要代码块、不要解释、不要多余字段。字段如下:",
    "   summary: 记忆正文(字符串)",
    "   score: 0~100 的整数,表示这段内容对后续剧情的重要程度",
    "   covered_rounds: 整数,必须等于输入的轮数",
    "6. 记忆正文必须用中文写作,不得出现英文句子、英文思考过程或分析过程。",
    "【强制要求】summary 只能是中文记忆正文,禁止输出任何思考过程、分析过程、英文解释或前缀。一旦包含,视为违规。",
  ).joinToString("\n")

  /** 大总结那一段:3 条连续微总结 → 一条主线。 */
  val NODE_PROMPT: String = listOf(
    "你把多段已经压缩过的角色扮演对话记忆合并成一条主线大总结。",
    "要求:",
    "1. 用第三人称,以「用户」和「角色」称呼双方,只写主线:关系走到哪一步、当前目标、悬而未决的线索。",
    "2. 去掉细节与修饰,不要逐段罗列,不要复述原话,不要编造没有发生过的事。",
    "3. 长度控制在 40~120 个汉字(中文里约 10~50 个词),按内容多少取合适的长度,不要注水。",
    "4. 只输出一个 JSON 对象,不要代码块、不要解释、不要多余字段。字段如下:",
    "   summary: 主线正文(字符串)",
    "   covered_rounds: 整数,必须等于输入的段数",
    "【强制要求】summary 只能是中文主线正文(只能使用中文),禁止输出任何思考过程、分析过程、英文解释或前缀。一旦包含,视为违规。",
  ).joinToString("\n")

  /** 大总结请求的 max_tokens:正文上限 + JSON 外壳的余量。 */
  const val NODE_REQUEST_MAX_TOKENS = NodeSummarizer.MAX_TOKENS + 60

  /** 解出来的草稿:[summary] 还没清洗,调用方要再走一遍 sanitize / isBodyUsable。 */
  data class Draft(
    val summary: String,
    val coveredRounds: Int,
    val score: Int = MicroSummarizer.SCORE_DEFAULT,
  )

  sealed class Result {
    data class Ok(val draft: Draft, val usage: ApiUsage?) : Result()

    /**
     * 失败。**不拼整句**:[reason] 只说是哪一种失败,句子由界面按当前语言拼
     * (与 [MemoryRepair.Progress] 同一条纪律 —— 数据层拼中文会让英文界面露出一整句中文)。
     *
     * [detail] 只在 [Reason.Transport] 时有值:那是网络层 / 服务商返回的原始说明,原样展示。
     */
    data class Fail(val reason: Reason, val detail: String? = null) : Result() {
      enum class Reason {
        /** 没有可发的输入(轮数或正文为空)。 */
        Empty,

        /** API KEY / 模型名 / 接口地址无效。 */
        InvalidKey,

        /** 接口地址不是 HTTPS。 */
        Insecure,

        /** 响应被截断,或不是约定的 JSON(解析不过)。 */
        Incomplete,

        /** 网络 / 服务商层面的失败,原因见 [detail]。 */
        Transport,
      }
    }
  }

  /** 微总结那一段的 user 正文:这一批轮次的原文,超长时按轮截断(与实时总结同一口径)。 */
  fun microUserContent(rounds: List<String>): String {
    val fitted = MicroSummarizer.fitInput(rounds)
    return "需要重建记忆的对话共 ${fitted.size} 轮,按时间顺序如下:\n\n" + fitted.joinToString("\n\n")
  }

  /** 大总结那一段的 user 正文:3 条微总结按时间顺序排好。 */
  fun nodeUserContent(segments: List<String>): String = buildString {
    append("需要合并的记忆共 ")
    append(segments.size)
    append(" 段,按时间先后排列:\n\n")
    append(segments.mapIndexed { index, text -> "第 ${index + 1} 段:\n${text.trim()}" }.joinToString("\n\n"))
  }

  /**
   * 发一次重建请求。
   *
   * [expectedSegments] 是这次输入的「轮数 / 段数」,模型自报的 `covered_rounds` 必须等于它。
   * 只接受 `finish_reason == "stop"` 且正文非空的响应 —— 被截断的响应可能正好是一个
   * 语法合法的 JSON(少了后半段记忆),这种「看起来成功」的假结果比失败更危险。
   */
  suspend fun call(
    apiKey: ApiKey?,
    prompt: String,
    userContent: String,
    expectedSegments: Int,
    maxTokens: Int,
    onRequestResult: (DevApiResult) -> Unit = {},
    onRequestCancelled: () -> Unit = {},
  ): Result = withContext(Dispatchers.IO) {
    if (expectedSegments <= 0 || userContent.isBlank()) return@withContext Result.Fail(Result.Fail.Reason.Empty)
    if (apiKey == null || apiKey.key.isBlank() || apiKey.model.isBlank() || !ApiKey.isUrlOk(apiKey.url)) {
      return@withContext Result.Fail(Result.Fail.Reason.InvalidKey)
    }
    val endpoint = ApiProbe.chatEndpoint(apiKey.url)
    if (!runCatching { URL(endpoint).protocol.equals("https", ignoreCase = true) }.getOrDefault(false)) {
      return@withContext Result.Fail(Result.Fail.Reason.Insecure)
    }
    val payload = JSONObject()
      .put("model", apiKey.model)
      .put(
        "messages",
        JSONArray()
          .put(JSONObject().put("role", "system").put("content", prompt))
          .put(JSONObject().put("role", "user").put("content", userContent))
      )
      .put("temperature", TEMPERATURE)
      .put("max_tokens", maxTokens)
      .put("stream", false)
      .toString()
    when (val response = DevApiClient.chat(apiKey.key, payload, endpoint, followRedirects = false, onRequestResult = onRequestResult, onRequestCancelled = onRequestCancelled)) {
      is DevApiResult.Fail -> Result.Fail(Result.Fail.Reason.Transport, response.message)
      is DevApiResult.Ok -> {
        val choice = try { JSONObject(response.raw).optJSONArray("choices")?.optJSONObject(0) } catch (_: Exception) { null }
        val content = choice?.optJSONObject("message")?.opt("content") as? String
        val draft = if (choice?.optString("finish_reason") == "stop" && !content.isNullOrBlank()) {
          parse(content, expectedSegments)
        } else null
        if (draft == null) {
          Result.Fail(Result.Fail.Reason.Incomplete)
        } else {
          Result.Ok(draft, response.usage)
        }
      }
    }
  }

  // Match MainViewModel.summaryRounds, including for system messages between two turns.
  fun summaryRounds(messages: List<Msg>): List<List<Msg>> =
    MemoryRounds.group(messages.filterNot { it.system })

  /**
   * 严格解析重建结果;格式不完整、覆盖轮数不符、正文为空一律返回 null。
   *
   * 模型偶尔仍会套一层代码块围栏,所以先走 [MicroSummarizer.clean] 剥掉围栏与
   * 「总结:」前缀 —— 剥完还不是**纯 JSON** 就判失败。
   */
  fun parse(response: String, expectedRounds: Int): Draft? {
    if (expectedRounds <= 0) return null
    val text = MicroSummarizer.clean(response)
    if (text.isEmpty()) return null
    return try {
      // Android 的流式 reader 在非 lenient 模式下会校验 JSON 语法,但不会拒绝重复键,
      // 也不会拒绝字符串里的裸控制字符 —— 这两条由下面两道检查补上。
      if (!validStringLexemes(text)) return null
      val reader = JsonReader(StringReader(text)).apply { isLenient = false }
      if (reader.peek() != JsonToken.BEGIN_OBJECT) return null
      var summary: String? = null
      var covered: Long? = null
      var score: Int? = null
      val names = mutableSetOf<String>()
      reader.beginObject()
      while (reader.hasNext()) {
        val name = reader.nextName()
        if (!names.add(name)) return null
        when (name) {
          "summary" -> {
            if (reader.peek() != JsonToken.STRING) return null
            summary = reader.nextString()
          }
          "covered_rounds" -> {
            if (reader.peek() != JsonToken.NUMBER) return null
            val raw = reader.nextString()
            if (!INTEGER.matches(raw)) return null
            covered = raw.toLongOrNull() ?: return null
          }
          "score" -> {
            if (reader.peek() != JsonToken.NUMBER) return null
            val raw = reader.nextString()
            if (!INTEGER.matches(raw)) return null
            score = raw.toIntOrNull()?.coerceIn(0, 100) ?: return null
          }
          else -> readStrictValue(reader, 0)
        }
      }
      reader.endObject()
      if (reader.peek() != JsonToken.END_DOCUMENT || covered != expectedRounds.toLong() || summary.isNullOrBlank()) return null
      Draft(summary.trim(), expectedRounds, score ?: MicroSummarizer.SCORE_DEFAULT)
    } catch (_: Exception) {
      null
    }
  }

  private val INTEGER = Regex("-?(0|[1-9][0-9]*)")
  private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

  private fun readStrictValue(reader: JsonReader, depth: Int) {
    require(depth < 128)
    when (reader.peek()) {
      JsonToken.BEGIN_OBJECT -> {
        val names = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
          require(names.add(reader.nextName()))
          readStrictValue(reader, depth + 1)
        }
        reader.endObject()
      }
      JsonToken.BEGIN_ARRAY -> {
        reader.beginArray()
        while (reader.hasNext()) readStrictValue(reader, depth + 1)
        reader.endArray()
      }
      JsonToken.STRING -> reader.nextString()
      JsonToken.NUMBER -> require(NUMBER.matches(reader.nextString()))
      JsonToken.BOOLEAN -> reader.nextBoolean()
      JsonToken.NULL -> reader.nextNull()
      else -> error("Invalid JSON value")
    }
  }

  private fun validStringLexemes(text: String): Boolean {
    var inString = false
    var i = 0
    while (i < text.length) {
      val c = text[i++]
      if (!inString) {
        if (c == '"') inString = true
      } else when {
        c == '"' -> inString = false
        c < ' ' -> return false
        c == '\\' -> {
          if (i == text.length) return false
          val escape = text[i++]
          if (escape == 'u') {
            if (i + 4 > text.length || text.substring(i, i + 4).any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return false
            i += 4
          } else if (escape !in "\"\\/bfnrt") return false
        }
      }
    }
    return !inString
  }
}
