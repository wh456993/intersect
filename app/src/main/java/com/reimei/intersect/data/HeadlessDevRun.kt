package com.reimei.intersect.data

import android.os.Process
import android.os.SystemClock
import android.system.Os
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** An explicitly invoked, single-request runner. It does not access application settings or stores. */
object HeadlessDevRun {
  private const val MAX_EVENTS_BYTES = 1024 * 1024
  private val safeId = Regex("[A-Za-z0-9_-]{1,80}")

  /** Transport returned a result, but result.json was not published. Do not retry automatically. */
  class ResultPersistenceException internal constructor(
    val statusCode: Int,
    val requestSucceeded: Boolean,
  ) : IOException("Request completed but result.json could not be published")

  /**
   * Creates root/runs/runId/caseId exclusively. The caller supplies all request data, including
   * credentials. The key, payload, model output, endpoint, and error messages are not written
   * to disk: providers can echo secrets. [root] is the existing intersect日志 directory.
   * Only result.json marks a committed result. running.json is never used for staging.
   * Cancellation is checked immediately before the atomic rename (the commit point).
   * After commit, cancellation can still prevent delivery of the return value, not undo publication.
   */
  suspend fun run(
    root: File,
    runId: String,
    caseId: String,
    endpoint: String,
    apiKey: String,
    payload: String,
    version: String,
  ): DevConsoleResponse = withContext(Dispatchers.IO) {
    ensureActive()
    require(safeId.matches(runId) && safeId.matches(caseId)) { "Invalid run or case id" }
    require(version.matches(Regex("[0-9.]{1,32}"))) { "Invalid version" }
    val runDir = File(File(root, "runs"), runId)
    check(runDir.isDirectory || runDir.mkdirs() || runDir.isDirectory) { "Cannot create run directory" }
    val dir = File(runDir, caseId)
    check(dir.mkdir()) { "Case directory already exists or cannot be created" }
    val started = System.currentTimeMillis()
    val tick = SystemClock.elapsedRealtime()
    val pid = Process.myPid()
    val running = File(dir, "running.json")
    val resultFile = File(dir, "result.json")
    val events = File(dir, "stdout.jsonl")
    val stderr = File(dir, "stderr.txt")
    var eventBytes = 0
    var dropped = 0
    var loggingFailures = 0
    var cancelledUsage: ApiUsage? = null

    fun event(value: JSONObject) {
      value.put("run_id", runId).put("case_id", caseId)
      val bytes = (value.toString() + "\n").toByteArray(Charsets.UTF_8)
      if (bytes.size > MAX_EVENTS_BYTES - eventBytes) { dropped++; return }
      try {
        FileOutputStream(events, true).use { it.write(bytes); it.flush() }
        eventBytes += bytes.size
      } catch (_: Exception) {
        loggingFailures++
        dropped++
      }
    }
    fun writeSynced(file: File, text: String) {
      FileOutputStream(file).use { out ->
        out.write(text.toByteArray(Charsets.UTF_8)); out.flush(); out.fd.sync()
      }
    }
    // meta.json is data, not a marker: publish it whole or not at all.
    fun writeSyncedAtomic(file: File, text: String) {
      val pending = File.createTempFile(".${file.name}-", ".tmp", dir)
      try {
        writeSynced(pending, text)
        Os.rename(pending.path, file.path)
      } finally {
        runCatching { pending.delete() }
      }
    }
    val request = runCatching { JSONObject(payload) }.getOrNull()
    val meta = JSONObject().put("run_id", runId).put("case_id", caseId)
      .put("started_at_ms", started).put("pid", pid).put("version", version)
      .put("stream", request?.optBoolean("stream", false) ?: false)
    // Only well-typed numeric/boolean controls are safe to persist; arbitrary strings can contain secrets.
    val parameters = JSONObject()
    for (key in listOf("temperature", "top_p", "max_tokens", "max_completion_tokens", "n", "seed", "frequency_penalty", "presence_penalty")) {
      val value = request?.opt(key)
      if (value is Number && value.toDouble().isFinite()) parameters.put(key, value)
    }
    for (key in listOf("stream", "enable_thinking", "enable_search")) {
      val value = request?.opt(key)
      if (value is Boolean) parameters.put(key, value)
    }
    meta.put("parameters", parameters)
    fun initializeLog(file: File, text: String) {
      try { writeSynced(file, text) } catch (_: Exception) { loggingFailures++ }
    }
    fun recordUsage(usage: ApiUsage?): JSONObject? = usage?.let {
      val json = JSONObject().put("prompt_tokens", it.promptTokens).put("completion_tokens", it.completionTokens)
        .put("cached_tokens", it.cachedTokens).put("total_tokens", it.totalTokens)
        .put("cache_write_tokens", it.cacheWriteTokens).put("reasoning_tokens", it.reasoningTokens)
      event(JSONObject().put("type", "usage").put("elapsed_ms", SystemClock.elapsedRealtime() - tick)
        .put("usage", json))
      json
    }

    try {
      // Required markers must exist before sending a potentially billable request.
      writeSynced(running, JSONObject(meta.toString()).put("state", "running").toString())
      writeSyncedAtomic(File(dir, "meta.json"), meta.toString())
      // Runner diagnostics, not process-wide stderr capture.
      initializeLog(stderr, "")
      initializeLog(events, "")
      ensureActive()
      event(JSONObject().put("type", "start").put("elapsed_ms", 0))
      val received = DevConsoleCore.send(apiKey, payload, endpoint,
        onCancelledUsage = { cancelledUsage = it }, onDelta = { _, _ ->
          // The transport awaits each callback on IO; never launch detached event writes.
          ensureActive()
          event(JSONObject().put("type", "delta").put("elapsed_ms", SystemClock.elapsedRealtime() - tick))
        })
      val apiResult = received.result
      val succeeded = apiResult is DevApiResult.Ok
      try {
        ensureActive()
        event(JSONObject().put("type", "response").put("elapsed_ms", SystemClock.elapsedRealtime() - tick)
          .put("raw_exact", received.rawExact).put("truncated", received.truncated)
          .put("status_code", apiResult.statusCode))
        val ended = System.currentTimeMillis()
        val usageJson = recordUsage(DevApiClient.usageOf(apiResult))
        val hwm = runCatching {
          File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmHWM:") }
              ?.substringAfter(':')?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull()
          }
        }.getOrNull()
        val result = JSONObject(meta.toString()).put("state", if (succeeded) "ok" else "failed")
          .put("ended_at_ms", ended).put("duration_ms", SystemClock.elapsedRealtime() - tick)
          .put("status_code", apiResult.statusCode)
          .put("usage", usageJson ?: JSONObject.NULL).put("vm_hwm_kb", hwm ?: JSONObject.NULL)
          // This is an in-process runner, not a child process: no exit status or signal is observable.
          .put("exit_code", JSONObject.NULL).put("signal", JSONObject.NULL)
          .put("event_bytes", eventBytes).put("events_dropped", dropped).put("logging_failures", loggingFailures)
        val pending = File.createTempFile(".result-", ".tmp", dir)
        try {
          writeSynced(pending, result.toString())
          check(!resultFile.exists()) { "Result already exists" }
          ensureActive()
          Os.rename(pending.path, resultFile.path)
        } finally {
          runCatching { pending.delete() }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        ensureActive()
        // Don't attach storage errors or the response: the caller only needs safe status.
        throw ResultPersistenceException(apiResult.statusCode, succeeded)
      }
      // Publication is irreversible; a cleanup failure must not turn it into a failed commit.
      runCatching { running.delete() }
      received
    } catch (t: Throwable) {
      // Avoid writing exception messages, which may contain credentials or request data.
      if (t is CancellationException) runCatching { recordUsage(cancelledUsage) }
      initializeLog(stderr, when (t) {
        is CancellationException -> "cancelled\n"
        is ResultPersistenceException -> "result_persistence_failed\n"
        else -> "error\n"
      })
      throw t
    }
  }
}
