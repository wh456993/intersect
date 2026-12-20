package com.reimei.intersect.data.memory

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiProbe
import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.DevApiClient
import com.reimei.intersect.data.DevApiResult
import com.reimei.intersect.data.PriceConfig
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.TokenEstimator
import com.reimei.intersect.data.UsageModelRole
import com.reimei.intersect.data.appPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URL

/**
 * 记忆修复报告的档位设置(P0-U3 / U3-6):**每次询问(默认)** 与 **总是生成** 两档,持久化。
 *
 * 为什么默认是「每次询问」:一次修复已经是几十次付费请求,再多发一次模型请求必须先问过用户。
 * 「总是生成」只是把这一次询问省掉,不代表用户可以不再看到费用 —— 确认页里那份「预计费用」
 * 在总是生成档会把报告费一起算进去(见 MemoryRepairPreview 的确认摘要)。
 */
object MemoryRepairReportSetting {
  private const val PREFS = "memory_repair_report_setting"
  private const val KEY_MODE = "mode"

  /** 每次询问(默认):修复开始前弹窗问一次「拒绝 / 仅一次 / 总是」。 */
  const val ASK = "ask"

  /** 总是生成:不再逐次询问,修复成功后直接生成报告。 */
  const val ALWAYS = "always"

  /** 当前档位([ASK] 或 [ALWAYS]);组合读它拿到的就是 Compose 状态。 */
  var mode by mutableStateOf(ASK)
    private set

  private var prefs: SharedPreferences? = null

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.appPrefs(PREFS)
    prefs = p
    mode = normalize(p.getString(KEY_MODE, ASK))
  }

  /** 写盘 + 更新内存状态。值非法时退回 [ASK]。 */
  fun set(context: Context, value: String) {
    val v = normalize(value)
    mode = v
    val p = prefsOf(context)
    p.edit().putString(KEY_MODE, v).apply()
  }

  private fun normalize(value: String?): String = if (value == ALWAYS) ALWAYS else ASK

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}

/**
 * 记忆修复报告/状态机(P0-U3)。
 *
 * 三条拍板约束:
 * 1. **报告状态存独立 JSON 文件**(每角色一份,放应用 files 目录),**不新建数据库表**;
 * 2. **报告逻辑只读快照 JSON**:不碰任何 DAO / 数据库写入 —— 报告失败不影响已提交的记忆,
 *    失败可以单独重试(状态停在「生成失败」,再点一次「重试」就走 [generate]);
 * 3. **修复前快照受保护**:状态是「待处理 / 生成中」时,它引用的快照文件不参与
 *    [MemoryRepair.MAX_BACKUPS] 的轮转删除(见 [protectedPaths])。
 *
 * 状态机(纯函数在 [Status]):
 *
 * ```
 * 无待处理 →(修复成功、用户同意生成)待处理 → 生成中 → 已处理
 *                                              ↘ 生成失败 →(重试)生成中
 * ```
 *
 * 进程被杀时正在「生成中」的任务没有终态:下次启动时 [resetGenerating] 把它拉回「待处理」,
 * 用户可以再点一次。
 */
object MemoryRepairReport {

  /** 报告状态文件所在目录(应用私有空间,不需要任何权限)。 */
  private const val DIR = "memory-repair-report"

  /** 修复后快照所在目录:与「修复前备份」同前缀但放子目录,不参与备份列表与轮转。 */
  private const val AFTER_DIR = "memory-repair/after"

  /** 报告最多输出多少 token(拍板值:1024)。 */
  const val MAX_TOKENS = 1024

  /** 报告请求的温度:与修复同一档,要稳不要发挥。 */
  const val TEMPERATURE = 0.3

  /** 状态码(存进 JSON 文件,不用中文:文案由界面按当前语言拼)。 */
  object Status {
    const val NONE = "none"
    const val PENDING = "pending"
    const val GENERATING = "generating"
    const val DONE = "done"
    const val FAILED = "failed"

    /** 重启后对账:上次「生成中」的没有终态,拉回「待处理」;其它状态原样。 */
    fun resetOnStart(status: String): String = if (status == GENERATING) PENDING else status

    /** 现在能不能(重新)发起一次报告生成:待处理 / 生成失败可以。 */
    fun canGenerate(status: String): Boolean = status == PENDING || status == FAILED

    /** 这条状态是否「还欠一份报告」—— 还欠着的报告所引用的快照要受保护。 */
    fun pending(status: String): Boolean = status == PENDING || status == GENERATING
  }

  /** 一次报告的状态。字段与拍板一致:taskId、状态、前后快照路径、创建时间(+ 结果与失败信息)。 */
  data class State(
    val taskId: String = "",
    val status: String = Status.NONE,
    val beforePath: String = "",
    val afterPath: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val model: String = "",
    val text: String = "",
    /** 失败原因码([MemoryRepairDraft.Result.Fail.Reason] 的小写名,或 [ERR_SNAPSHOT]);空 = 没失败。 */
    val error: String = "",
    /** 失败详情(网络/服务商原文,原样照抄,不翻译)。 */
    val errorDetail: String = "",
  ) {
    val active: Boolean get() = status != Status.NONE && taskId.isNotBlank()
  }

  /** 快照文件读不出来 / 缺字段时的失败码。 */
  const val ERR_SNAPSHOT = "snapshot"

  // ── 文件 ──

  private fun reportDir(context: Context) = File(context.applicationContext.filesDir, DIR)

  private fun afterDir(context: Context) = File(context.applicationContext.filesDir, AFTER_DIR)

  private fun reportFile(context: Context, friendId: String): File =
    File(reportDir(context), safeName(friendId) + ".json")

  /** 读这个角色当前的报告状态;没有文件 / 文件坏了都返回「无待处理」。 */
  fun read(context: Context, friendId: String): State {
    val file = reportFile(context, friendId)
    if (!file.isFile) return State()
    return runCatching { parse(JSONObject(file.readText(Charsets.UTF_8))) }.getOrDefault(State())
  }

  /** 写状态文件;失败返回 false(不抛)。 */
  fun write(context: Context, friendId: String, state: State): Boolean = runCatching {
    val dir = reportDir(context)
    if (!dir.exists() && !dir.mkdirs()) error("建不了报告状态目录")
    reportFile(context, friendId).writeText(toJson(state).toString(), Charsets.UTF_8)
  }.isSuccess

  /**
   * 修复成功时登记一份「待处理」的报告(只记状态与快照路径,此刻还不发请求)。
   *
   * 待处理期间它引用的那两个快照文件受保护(见 [protectedPaths])。
   */
  fun request(
    context: Context,
    friendId: String,
    taskId: String,
    beforePath: String,
    afterPath: String,
    now: Long = TimeManager.nowSecond(),
  ): State {
    val state = State(
      taskId = taskId,
      status = Status.PENDING,
      beforePath = beforePath,
      afterPath = afterPath,
      createdAt = now,
      updatedAt = now,
    )
    write(context, friendId, state)
    return state
  }

  /** 清掉这个角色的报告状态(恢复备份 / 用户删角色 / 修复重新开始时)。 */
  fun clear(context: Context, friendId: String) {
    runCatching { reportFile(context, friendId).delete() }
  }

  /**
   * 应用重启后的对账:把全部角色里还停在「生成中」的状态拉回「待处理」。
   *
   * 调用方在启动的后台协程里调用一次即可(纯文件读写,不碰数据库,不阻塞冷启动)。
   */
  fun resetGenerating(context: Context): Int {
    val dir = reportDir(context)
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return 0
    var changed = 0
    for (file in files) {
      runCatching {
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val state = parse(obj)
        val next = Status.resetOnStart(state.status)
        if (next != state.status) {
          file.writeText(toJson(state.copy(status = next, updatedAt = TimeManager.nowSecond())).toString(), Charsets.UTF_8)
          changed++
        }
      }
    }
    return changed
  }

  /**
   * 这个角色**受保护的快照文件**(绝对路径):报告还欠着一条时,它引用的前/后快照不许被
   * [MemoryRepair.write] 的轮转删掉 —— 删了报告就再也读不到对比的那一份了。
   */
  fun protectedPaths(context: Context, friendId: String): Set<String> {
    val state = read(context, friendId)
    if (!Status.pending(state.status)) return emptySet()
    return listOf(state.beforePath, state.afterPath).filter { it.isNotBlank() }.toSet()
  }

  /** 把修复后的快照写进 `after` 子目录(不进备份列表、不参与轮转)。 */
  fun writeAfter(context: Context, backup: MemoryRepair.Backup, taskId: String): File {
    val dir = afterDir(context)
    if (!dir.exists() && !dir.mkdirs()) error("建不了快照目录")
    val file = File(dir, safeName(backup.friendId) + "-$taskId.json")
    file.writeText(MemoryRepair.toJson(backup.copy(taskId = taskId)).toString(), Charsets.UTF_8)
    return file
  }

  // ── 报告的内容(纯函数:JVM 单测直接钉) ──

  /**
   * 报告提示词。
   *
   * 硬约束(拍板):面向普通用户写**大白话**;**禁止**出现轮次编号、权重、token、表结构、
   * 检索过程、原始数据库差异;没看出变化写「无需调整」;拿不准写「无法确认」。
   */
  val PROMPT: String = listOf(
    "你在帮一位普通用户核对「记忆整理」前后的差别:下面会给出整理前与整理后的两段记忆内容。",
    "请用大白话写一份简短的说明,面向不懂技术的用户。",
    "要求:",
    "1. 说清整理后记住了哪些以前没记牢的信息、哪些旧说法被改写了、哪些内容不再保留;对后续对话有影响的地方优先。",
    "2. 不要写任何编号或「第几轮」之类的说法,不要提权重、token、数据库、表、字段、向量、索引、检索过程,也不要逐条罗列原始数据的差异。",
    "3. 看不出明显变化就只写「无需调整」;拿不准的地方写「无法确认」,不要猜。",
    "4. 全文控制在 300 个汉字以内,用短段落,不要 Markdown 标题,不要开头寒暄。",
    "5. 只输出说明正文。",
  ).joinToString("\n")

  /** 报告请求的 user 正文:只给前/后快照的**总结正文**,不带轮次编号与任何内部字段。 */
  fun userContent(before: MemoryRepair.Backup, after: MemoryRepair.Backup): String = buildString {
    append("【整理前的记忆】\n")
    append(bodyOf(before))
    append("\n\n【整理后的记忆】\n")
    append(bodyOf(after))
  }

  /** 一份快照里的总结正文(主线在前、片段在后);空快照写「(无)」。 */
  private fun bodyOf(backup: MemoryRepair.Backup): String {
    val parts = ArrayList<String>(2)
    if (backup.nodes.isNotEmpty()) {
      parts += "主线:\n" + backup.nodes.joinToString("\n") { it.text.trim() }
    }
    if (backup.micros.isNotEmpty()) {
      parts += "片段:\n" + backup.micros.joinToString("\n") { it.text.trim() }
    }
    return parts.joinToString("\n\n").ifEmpty { "(无)" }
  }

  /** 一次报告请求的输入 token 估算(提示词 + 前/后正文 + 协议开销余量)。 */
  fun inputTokens(before: MemoryRepair.Backup, after: MemoryRepair.Backup): Int =
    TokenEstimator.estimate(PROMPT) + TokenEstimator.estimate(userContent(before, after)) + 40

  /**
   * 只有一份现有记忆时的输入估算(确认页在修复之前就要给「预计费用」用):
   * 修复后那份按同样的体量算 —— 也就是**上界估算**,不编一个偏低的数。
   */
  fun estimatedInputTokens(summaryTexts: List<String>): Int {
    val body = summaryTexts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    return TokenEstimator.estimate(PROMPT) + 2 * TokenEstimator.estimate(body) + 40
  }

  /**
   * 报告费估算:口径与修复完全一致([Pricing.costInCny],输入按未命中缓存、输出走满
   * [MAX_TOKENS] 上限) —— 也就是**预计**的上界,界面必须标「预计」。
   */
  fun estimateCost(config: PriceConfig, model: String, inputTokens: Int): Double =
    Pricing.costInCny(
      price = config.priceOf(model),
      promptTokens = inputTokens,
      cachedTokens = 0,
      completionTokens = MAX_TOKENS,
      usdToCny = config.usdToCny,
    )

  // ── 生成(只读快照 JSON,不碰数据库) ──

  /**
   * 发一次报告请求,并把结果写回状态文件。返回是否成功。
   *
   * 前置:状态是「待处理」或「生成失败」([Status.canGenerate])。已处理的不再重发(要重发就先 [request])。
   * 失败只把状态置「生成失败」—— **不动记忆库**:这里从头到尾没碰过任何 DAO。
   */
  suspend fun generate(
    context: Context,
    friendId: String,
    apiKey: ApiKey,
    onState: (State) -> Unit = {},
  ): Boolean = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val current = read(appContext, friendId)
    if (!Status.canGenerate(current.status)) return@withContext false

    var state = current.copy(status = Status.GENERATING, model = apiKey.model, error = "", errorDetail = "", updatedAt = TimeManager.nowSecond())
    write(appContext, friendId, state)
    onState(state)

    val before = runCatching { MemoryRepair.read(File(state.beforePath)) }.getOrNull()
    val after = runCatching { MemoryRepair.read(File(state.afterPath)) }.getOrNull()
    if (before == null || after == null) {
      state = state.copy(status = Status.FAILED, error = ERR_SNAPSHOT, errorDetail = "", updatedAt = TimeManager.nowSecond())
      write(appContext, friendId, state)
      onState(state)
      BugLog.log("总结", "记忆修复报告:快照读不出来 friend=$friendId task=${state.taskId}")
      return@withContext false
    }

    val usage = MemoryRequestUsage(appContext, apiKey, friendId, UsageModelRole.MEMORY_REPAIR)
    val result = callPlain(
      apiKey = apiKey,
      prompt = PROMPT,
      userContent = userContent(before, after),
      maxTokens = MAX_TOKENS,
      onRequestResult = usage::result,
      onRequestCancelled = usage::cancelled,
    )
    state = when (result) {
      is Call.Ok -> state.copy(
        status = Status.DONE,
        text = result.text,
        error = "",
        errorDetail = "",
        updatedAt = TimeManager.nowSecond(),
      )

      is Call.Fail -> state.copy(
        status = Status.FAILED,
        error = result.reason.name.lowercase(),
        errorDetail = result.detail.orEmpty(),
        updatedAt = TimeManager.nowSecond(),
      )
    }
    write(appContext, friendId, state)
    onState(state)
    BugLog.log(
      "总结",
      "记忆修复报告:${if (state.status == Status.DONE) "已生成" else "生成失败(${state.error})"} " +
        "friend=$friendId task=${state.taskId} model=${apiKey.model}"
    )
    state.status == Status.DONE
  }

  // ── 单次纯文本请求(与 MemoryRepairDraft 同一条网络链路,只是不要求 JSON) ──

  private sealed class Call {
    data class Ok(val text: String) : Call()
    data class Fail(val reason: MemoryRepairDraft.Result.Fail.Reason, val detail: String? = null) : Call()
  }

  private suspend fun callPlain(
    apiKey: ApiKey?,
    prompt: String,
    userContent: String,
    maxTokens: Int,
    onRequestResult: (DevApiResult) -> Unit = {},
    onRequestCancelled: () -> Unit = {},
  ): Call = withContext(Dispatchers.IO) {
    if (userContent.isBlank()) return@withContext Call.Fail(MemoryRepairDraft.Result.Fail.Reason.Empty)
    if (apiKey == null || apiKey.key.isBlank() || apiKey.model.isBlank() || !ApiKey.isUrlOk(apiKey.url)) {
      return@withContext Call.Fail(MemoryRepairDraft.Result.Fail.Reason.InvalidKey)
    }
    val endpoint = ApiProbe.chatEndpoint(apiKey.url)
    if (!runCatching { URL(endpoint).protocol.equals("https", ignoreCase = true) }.getOrDefault(false)) {
      return@withContext Call.Fail(MemoryRepairDraft.Result.Fail.Reason.Insecure)
    }
    val payload = JSONObject()
      .put("model", apiKey.model)
      .put(
        "messages",
        org.json.JSONArray()
          .put(JSONObject().put("role", "system").put("content", prompt))
          .put(JSONObject().put("role", "user").put("content", userContent))
      )
      .put("temperature", TEMPERATURE)
      .put("max_tokens", maxTokens)
      .put("stream", false)
      .toString()
    when (
      val response = DevApiClient.chat(
        apiKey.key, payload, endpoint,
        followRedirects = false,
        onRequestResult = onRequestResult,
        onRequestCancelled = onRequestCancelled,
      )
    ) {
      is DevApiResult.Fail -> Call.Fail(MemoryRepairDraft.Result.Fail.Reason.Transport, response.message)

      is DevApiResult.Ok -> {
        val choice = runCatching { JSONObject(response.raw).optJSONArray("choices")?.optJSONObject(0) }.getOrNull()
        val content = choice?.optJSONObject("message")?.opt("content") as? String
        if (choice?.optString("finish_reason") == "stop" && !content.isNullOrBlank()) {
          Call.Ok(content.trim())
        } else {
          Call.Fail(MemoryRepairDraft.Result.Fail.Reason.Incomplete)
        }
      }
    }
  }

  // ── JSON ──

  private fun toJson(state: State): JSONObject = JSONObject().apply {
    put("format", 1)
    put("taskId", state.taskId)
    put("status", state.status)
    put("beforePath", state.beforePath)
    put("afterPath", state.afterPath)
    put("createdAt", state.createdAt)
    put("updatedAt", state.updatedAt)
    put("model", state.model)
    put("text", state.text)
    put("error", state.error)
    put("errorDetail", state.errorDetail)
  }

  private fun parse(obj: JSONObject): State {
    val status = obj.optString("status").let { raw ->
      if (raw in setOf(Status.NONE, Status.PENDING, Status.GENERATING, Status.DONE, Status.FAILED)) raw else Status.NONE
    }
    return State(
      taskId = obj.optString("taskId"),
      status = status,
      beforePath = obj.optString("beforePath"),
      afterPath = obj.optString("afterPath"),
      createdAt = obj.optLong("createdAt"),
      updatedAt = obj.optLong("updatedAt"),
      model = obj.optString("model"),
      text = obj.optString("text"),
      error = obj.optString("error"),
      errorDetail = obj.optString("errorDetail"),
    )
  }

  /** 文件名里只留安全字符(与 [MemoryRepair] 的备份文件同一套规则)。 */
  private fun safeName(friendId: String): String =
    friendId.map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '_' }.joinToString("")
}
