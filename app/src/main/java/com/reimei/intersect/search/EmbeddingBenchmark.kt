package com.reimei.intersect.search

import android.content.Context
import android.os.Build
import com.reimei.intersect.data.BugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.ceil

/**
 * 向量化的**基准探测**(P3)—— 只量一量,不动默认。
 *
 * 拍板口径:
 * - **CPU 是默认基线**;[EmbeddingBenchmark] 只是把 CPU 的实测数字记下来;
 * - **NNAPI 只做候选**(Android 16 上 NNAPI 已弃用),量它只为留证据 ——
 *   没有稳定收益(见 [isStableGain])就**不改默认**,也不加任何普通设置项;
 * - 探测**后台低优先级**跑:在 IO 上串行、和正式推理共用 [EmbeddingEngine] 的 inferMutex
 *   与线程限制(不并发、不抢核),**不阻塞冷启动**;
 * - **成功失败都缓存**:探测过一次(哪怕失败)就写盘,下次启动不再重复跑 ——
 *   重新探测的入口只在开发者页(DeveloperSettingsPage)。
 *
 * 量什么(真机实测,记录设备与条件):
 * 初始化耗时(建会话)、连续 [RUNS] 次推理的 P50 / P95、推理前后堆内存增量。
 */
object EmbeddingBenchmark {

  /** 缓存文件名(应用 files 目录)。 */
  private const val FILE = "embedding-bench.json"

  /** 连续推理多少次(P50 / P95 的样本量)。 */
  const val RUNS = 100

  /** 固定样本:一句典型的中文记忆正文(长度接近实际微总结)。 */
  private const val SAMPLE = "用户和角色在雨夜的咖啡馆里聊起之前的约定,她答应明天一起去看海。"

  /** 判定「稳定收益」的门槛:P95 至少要快这么多(25%)才谈得上换默认。 */
  const val STABLE_GAIN_RATIO = 0.25

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** 一个提供者的实测样本。 */
  data class Sample(
    val provider: String,
    val ok: Boolean,
    val initMs: Long,
    val p50Ms: Double,
    val p95Ms: Double,
    val runs: Int,
    val memDeltaBytes: Long,
    val error: String = "",
  )

  /** 一次完整探测的结果(含设备与条件)。 */
  data class Result(
    val at: Long,
    val device: String,
    val sdk: Int,
    val modelVersion: Int,
    val cpu: Sample,
    val nnapi: Sample?,
  )

  // ── 纯计算(JVM 单测直接钉) ──

  /**
   * 百分位(最近秩法):输入已按升序排好的毫秒样本,返回 P[p] 处的值。
   *
   * 不用插值:样本量 100 时最近秩就是「第 p 个样本」,一眼能对上,不必解释插值口径。
   */
  fun percentile(sortedMs: List<Long>, p: Double): Double {
    if (sortedMs.isEmpty()) return 0.0
    val clamped = p.coerceIn(0.0, 1.0)
    val rank = ceil(clamped * sortedMs.size).toInt().coerceAtLeast(1)
    return sortedMs[(rank - 1).coerceIn(0, sortedMs.size - 1)].toDouble()
  }

  /**
   * 「稳定收益」判定:候选的 P95 比 CPU 基线至少快 [STABLE_GAIN_RATIO]。
   *
   * **只用于说明「值不值得以后换默认」** —— 当前实现不会自动换:换默认要改代码 + 评审,
   * 所以这里只给结论,不给开关。
   */
  fun isStableGain(cpuP95: Double, candidateP95: Double): Boolean {
    if (cpuP95 <= 0.0 || candidateP95 <= 0.0) return false
    return candidateP95 <= cpuP95 * (1.0 - STABLE_GAIN_RATIO)
  }

  // ── 缓存 ──

  private fun cacheFile(context: Context): File =
    File(context.applicationContext.filesDir, FILE)

  /** 读缓存;没探测过 / 文件坏了返回 null。 */
  fun cached(context: Context): Result? {
    val file = cacheFile(context)
    if (!file.isFile) return null
    return runCatching { parse(JSONObject(file.readText(Charsets.UTF_8))) }.getOrNull()
  }

  /** 清掉缓存(开发者页的「重新探测」不必先清,它直接跑一遍覆盖)。 */
  fun clearCache(context: Context) {
    runCatching { cacheFile(context).delete() }
  }

  // ── 启动自检 ──

  /**
   * 启动入口(MainActivity 的后台协程里调用):没有缓存就后台探测一次。
   *
   * 立刻返回(只是往自己的后台 scope 里排一个任务);探测失败也写缓存(记下失败原因),
   * 所以一台设备在一次模型版本下只会跑一次 —— 不会每次启动都重新烧 CPU。
   */
  fun maybeProbeOnStart(context: Context) {
    val app = context.applicationContext
    scope.launch {
      runCatching {
        val cached = cached(app)
        if (cached != null && cached.modelVersion == EmbeddingEngine.MODEL_VERSION) return@launch
        probe(app)
      }.onFailure { BugLog.log("检索", "向量基准探测失败:${it.message ?: it.javaClass.simpleName}") }
    }
  }

  /** 跑一次完整探测并写缓存(调用方在 IO 上;这里自己切 IO,可放心从任意协程调)。 */
  suspend fun probe(context: Context): Result = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val cpu = probeCpu(app)
    val nnapi = probeNnapi(app)
    val result = Result(
      at = System.currentTimeMillis() / 1000L,
      device = "${Build.MANUFACTURER} ${Build.MODEL}",
      sdk = Build.VERSION.SDK_INT,
      modelVersion = EmbeddingEngine.MODEL_VERSION,
      cpu = cpu,
      nnapi = nnapi,
    )
    runCatching { cacheFile(app).writeText(toJson(result).toString(), Charsets.UTF_8) }
      .onFailure { BugLog.log("检索", "向量基准写缓存失败:${it.message ?: it.javaClass.simpleName}") }
    BugLog.log(
      "检索",
      "向量基准:CPU ok=${cpu.ok} init=${cpu.initMs}ms p50=${cpu.p50Ms} p95=${cpu.p95Ms} " +
        "mem=${cpu.memDeltaBytes}B · NNAPI=${nnapi?.let { "ok=${it.ok} p95=${it.p95Ms}" } ?: "不可用"} " +
        "· 设备 ${result.device} / API ${result.sdk}"
    )
    result
  }

  /** CPU 基线(正式推理走的也是这条):初始化耗时 + 连续 [RUNS] 次推理。 */
  private suspend fun probeCpu(context: Context): Sample {
    val ready = EmbeddingEngine.isAvailable
    val initStart = System.nanoTime()
    EmbeddingEngine.init(context)
    val initMs = if (ready) 0L else (System.nanoTime() - initStart) / 1_000_000L
    if (!EmbeddingEngine.isAvailable) {
      return Sample("cpu", ok = false, initMs = initMs, p50Ms = 0.0, p95Ms = 0.0, runs = 0, memDeltaBytes = 0, error = "初始化失败")
    }
    // 预热:让 native 侧把首次分配 / 页表开销吃掉,统计的才是稳态
    repeat(3) { EmbeddingEngine.embed(SAMPLE) }
    val runtime = Runtime.getRuntime()
    val before = runtime.totalMemory() - runtime.freeMemory()
    val times = ArrayList<Long>(RUNS)
    var failed = 0
    for (i in 0 until RUNS) {
      val start = System.nanoTime()
      val v = EmbeddingEngine.embed(SAMPLE)
      val elapsed = (System.nanoTime() - start) / 1_000_000L
      if (v == null) failed++ else times.add(elapsed)
    }
    val after = runtime.totalMemory() - runtime.freeMemory()
    val sorted = times.sorted()
    return Sample(
      provider = "cpu",
      ok = times.isNotEmpty(),
      initMs = initMs,
      p50Ms = percentile(sorted, 0.50),
      p95Ms = percentile(sorted, 0.95),
      runs = times.size,
      memDeltaBytes = after - before,
      error = if (failed > 0) "推理失败 $failed 次" else "",
    )
  }

  /** NNAPI 候选:不能建会话 / 推理失败都记 ok=false(失败也缓存,下次启动不再试)。 */
  private suspend fun probeNnapi(context: Context): Sample {
    val runtime = Runtime.getRuntime()
    val before = runtime.totalMemory() - runtime.freeMemory()
    val probe = EmbeddingEngine.probeNnapi(context, SAMPLE, RUNS)
    val after = runtime.totalMemory() - runtime.freeMemory()
    if (probe == null || probe.timesMs.isEmpty()) {
      return Sample("nnapi", ok = false, initMs = 0, p50Ms = 0.0, p95Ms = 0.0, runs = 0, memDeltaBytes = 0, error = "NNAPI 不可用")
    }
    val sorted = probe.timesMs.sorted()
    return Sample(
      provider = "nnapi",
      ok = true,
      initMs = probe.initMs,
      p50Ms = percentile(sorted, 0.50),
      p95Ms = percentile(sorted, 0.95),
      runs = sorted.size,
      memDeltaBytes = after - before,
    )
  }

  // ── JSON ──

  private fun sampleJson(s: Sample): JSONObject = JSONObject().apply {
    put("provider", s.provider)
    put("ok", s.ok)
    put("initMs", s.initMs)
    put("p50Ms", s.p50Ms)
    put("p95Ms", s.p95Ms)
    put("runs", s.runs)
    put("memDeltaBytes", s.memDeltaBytes)
    put("error", s.error)
  }

  private fun sampleOf(obj: JSONObject): Sample = Sample(
    provider = obj.optString("provider"),
    ok = obj.optBoolean("ok"),
    initMs = obj.optLong("initMs"),
    p50Ms = obj.optDouble("p50Ms", 0.0),
    p95Ms = obj.optDouble("p95Ms", 0.0),
    runs = obj.optInt("runs"),
    memDeltaBytes = obj.optLong("memDeltaBytes"),
    error = obj.optString("error"),
  )

  private fun toJson(r: Result): JSONObject = JSONObject().apply {
    put("at", r.at)
    put("device", r.device)
    put("sdk", r.sdk)
    put("modelVersion", r.modelVersion)
    put("cpu", sampleJson(r.cpu))
    r.nnapi?.let { put("nnapi", sampleJson(it)) }
  }

  private fun parse(obj: JSONObject): Result = Result(
    at = obj.optLong("at"),
    device = obj.optString("device"),
    sdk = obj.optInt("sdk"),
    modelVersion = obj.optInt("modelVersion", -1),
    cpu = sampleOf(obj.getJSONObject("cpu")),
    nnapi = obj.optJSONObject("nnapi")?.let { sampleOf(it) },
  )
}
