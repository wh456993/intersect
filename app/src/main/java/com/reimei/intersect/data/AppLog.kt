package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.data.log.LogLevel
import com.reimei.intersect.data.log.LogRules
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一页日志(预览用):新的在上面,页码从 1 开始。 */
data class LogPage(
  val lines: List<String>,
  val page: Int,
  val pageSize: Int,
  val totalLines: Int,
) {
  val pageCount: Int get() = if (totalLines <= 0) 1 else (totalLines + pageSize - 1) / pageSize
  val hasPrev: Boolean get() = page > 1
  val hasNext: Boolean get() = page < pageCount
  val isEmpty: Boolean get() = lines.isEmpty()
}

/** 日志通道的规模统计(设置页上显示「常规 N 行 / 详细 M 行」)。 */
data class LogStats(
  val regularLines: Int,
  val debugLines: Int,
  val regularBytes: Long,
  val debugBytes: Long,
)

/**
 * 日志落盘:两条通道各一个文件,都在**应用私有目录**里(`files/logs`)。
 *
 * 为什么不用 [BugLog] 那一套:黑匣子是给测试员看的「出事了能发出去」的报告,
 * 刻意不记正文;这里的详细通道是开发者自己排障用的,可能含聊天原文,所以:
 * - 放在私有目录,文件管理器与其它应用都看不到;
 * - 详细通道默认关、默认 2 小时自动关(见 [LogPolicy] / [LogSettings]);
 * - 两个通道各写各的文件,常规通道(INFO/WARN/ERROR)不受详细通道影响。
 *
 * 写入是同步的、带锁的:单个文件上限 [MAX_BYTES],写满就截掉前半段(按行边界),
 * 不会因为日志把手机塞满。任何一步失败都只吞掉,日志绝不能把调用方拖崩。
 */
object AppLog {

  const val REGULAR_FILE = "app.log"
  const val DEBUG_FILE = "debug.log"

  /** 单文件上限:512 KB。超了就保留后半段(约一半)。 */
  const val MAX_BYTES = 512 * 1024

  /** 预览一页给多少行。 */
  const val PAGE_SIZE = 200

  private const val DIR_NAME = "logs"

  private val lock = Any()

  @Volatile
  private var dir: File? = null

  private val fileStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

  /** 在主界面组合之前调用一次。重复调用无副作用(会顺带按保留期清一次)。 */
  fun init(context: Context) {
    dir = File(context.applicationContext.filesDir, DIR_NAME)
    applyRetention()
  }

  /** 日志目录;还没 init 时为 null。 */
  fun dir(): File? = dir

  /**
   * 写一行。
   *
   * 级别决定通道:INFO/WARN/ERROR 进 app.log,DEBUG/TRACE 进 debug.log;
   * 通道开关由 [LogPolicy] 判断,关着的通道这里直接返回,连字符串都不拼。
   */
  fun log(level: LogLevel, tag: String, message: String) {
    if (!LogPolicy.allows(level)) return
    val file = fileOf(level) ?: return
    val line = buildString {
      append(LogRules.formatStamp(System.currentTimeMillis()))
      append(' ')
      append(level.text)
      append(' ')
      append(tag)
      append(' ')
      append(message.replace("\r\n", "\n").replace("\n", "\n    "))
      append('\n')
    }
    synchronized(lock) {
      runCatching {
        file.parentFile?.mkdirs()
        if (file.length() + line.toByteArray(Charsets.UTF_8).size > MAX_BYTES) trim(file)
        file.appendText(line, Charsets.UTF_8)
      }
    }
  }

  fun info(tag: String, message: String) = log(LogLevel.INFO, tag, message)

  fun warn(tag: String, message: String) = log(LogLevel.WARN, tag, message)

  fun error(tag: String, message: String) = log(LogLevel.ERROR, tag, message)

  fun debug(tag: String, message: String) = log(LogLevel.DEBUG, tag, message)

  fun trace(tag: String, message: String) = log(LogLevel.TRACE, tag, message)

  /** 读一页(新的在上面)。[page] 从 1 开始,越界会被夹到有效范围。 */
  fun page(debugChannel: Boolean, page: Int = 1, pageSize: Int = PAGE_SIZE): LogPage {
    val file = if (debugChannel) fileOf(LogLevel.DEBUG) else fileOf(LogLevel.INFO)
    val all = file?.let { linesOf(it) }.orEmpty()
    val total = all.size
    val size = pageSize.coerceAtLeast(1)
    val pages = if (total <= 0) 1 else (total + size - 1) / size
    val current = page.coerceIn(1, pages)
    // 新的在上面:把整体倒序之后再切页
    val newestFirst = all.asReversed()
    val from = (current - 1) * size
    val slice = if (from >= total) emptyList() else newestFirst.subList(from, minOf(from + size, total))
    return LogPage(lines = slice, page = current, pageSize = size, totalLines = total)
  }

  /** 两条通道的行数与字节数。 */
  fun stats(): LogStats {
    val regular = fileOf(LogLevel.INFO)
    val debug = fileOf(LogLevel.DEBUG)
    return LogStats(
      regularLines = regular?.let { linesOf(it).size } ?: 0,
      debugLines = debug?.let { linesOf(it).size } ?: 0,
      regularBytes = regular?.length() ?: 0L,
      debugBytes = debug?.length() ?: 0L,
    )
  }

  /** 两条通道的绝对路径(设置页上显示,方便用户自己去拷)。 */
  fun paths(): List<String> {
    val base = dir ?: return emptyList()
    return listOf(File(base, REGULAR_FILE).absolutePath, File(base, DEBUG_FILE).absolutePath)
  }

  /** 清空两条通道;只清一条时传 true / false。 */
  fun clear(debugChannel: Boolean? = null) {
    val base = dir ?: return
    synchronized(lock) {
      runCatching {
        when (debugChannel) {
          true -> File(base, DEBUG_FILE).delete()
          false -> File(base, REGULAR_FILE).delete()
          null -> {
            File(base, REGULAR_FILE).delete()
            File(base, DEBUG_FILE).delete()
          }
        }
      }
    }
  }

  /**
   * 按保留期清掉过期的行(常规通道)。
   *
   * 详细通道不按天保留:它本来就默认关、默认 2 小时自动关,文件上限也挡住失控。
   */
  fun applyRetention(nowMillis: Long = System.currentTimeMillis()) {
    val cutoff = LogPolicy.retentionCutoff(nowMillis) ?: return
    val file = fileOf(LogLevel.INFO) ?: return
    synchronized(lock) {
      runCatching {
        if (!file.isFile) return
        val all = linesOf(file)
        // 保留:时间戳在保留期内,或者解析不出时间戳(续行 / 坏行一律留着)
        val kept = all.filter { LogRules.keep(LogRules.parseStamp(it), cutoff) }
        if (kept.size == all.size) return
        file.writeText(kept.joinToString("\n") + if (kept.isEmpty()) "" else "\n", Charsets.UTF_8)
      }
    }
  }

  /**
   * 导出诊断包:一份纯文本,含设置状态 + 两个通道的尾部 + 每个角色的 Inspector 条数。
   *
   * 写到 [BugReport.resolveDir](外部目录优先,文件管理器能直接拿到);生成失败返回 null。
   */
  fun exportBundle(context: Context): File? = runCatching {
    val stats = stats()
    val regular = page(debugChannel = false, page = 1, pageSize = Int.MAX_VALUE.coerceAtMost(5000))
    val debug = page(debugChannel = true, page = 1, pageSize = Int.MAX_VALUE.coerceAtMost(5000))
    val body = StringBuilder()
    body.appendLine("===== Intersect 日志诊断包 =====")
    body.appendLine("生成时间: ${LogRules.formatStamp(System.currentTimeMillis())}")
    body.appendLine("包名: ${context.packageName}")
    body.appendLine()
    body.appendLine("----- 日志设置 -----")
    body.appendLine("常规日志: ${if (LogSettings.regularEnabled) "开" else "关"} · 保留 ${retentionLabel(LogSettings.retentionDays)}")
    body.appendLine(
      "详细日志: ${if (LogSettings.debugEnabled) "开" else "关"} · 级别 ${LogSettings.debugLevel} · " +
        "自动关闭 ${autoCloseLabel(LogSettings.debugAutoCloseHours)}"
    )
    body.appendLine("调试模式(调试记录总闸): ${if (DevMode.enabled) "开" else "关"}")
    body.appendLine()
    body.appendLine("----- 规模 -----")
    body.appendLine("常规 ${stats.regularLines} 行 / ${stats.regularBytes} 字节")
    body.appendLine("详细 ${stats.debugLines} 行 / ${stats.debugBytes} 字节")
    body.appendLine()
    body.appendLine("----- 常规日志(新的在上) -----")
    body.appendLine(if (regular.lines.isEmpty()) "(空)" else regular.lines.joinToString("\n"))
    body.appendLine()
    body.appendLine("----- 详细日志(新的在上) -----")
    body.appendLine(if (debug.lines.isEmpty()) "(空)" else debug.lines.joinToString("\n"))

    val stamp = synchronized(fileStamp) { fileStamp.format(Date()) }
    val file = File(BugReport.resolveDir(context), "Intersect_Diagnostic_$stamp.txt")
    file.parentFile?.mkdirs()
    file.writeText(body.toString(), Charsets.UTF_8)
    file
  }.getOrNull()

  /** 「7 天 / 30 天 / 永不清理」。 */
  fun retentionLabel(days: Int): String = if (days <= 0) "永不清理" else "$days 天"

  /** 「2 小时 / 8 小时 / 不自动关」。 */
  fun autoCloseLabel(hours: Int): String = if (hours <= 0) "不自动关" else "$hours 小时"

  // —— 内部实现 ——

  private fun fileOf(level: LogLevel): File? {
    val base = dir ?: return null
    return File(base, if (level.debugChannel) DEBUG_FILE else REGULAR_FILE)
  }

  private fun linesOf(file: File): List<String> {
    if (!file.isFile) return emptyList()
    return runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
  }

  /** 写满上限:保留后半段(按行边界切,不会留下半行)。 */
  private fun trim(file: File) {
    runCatching {
      val text = file.readText(Charsets.UTF_8)
      val keepChars = text.length / 2
      val cut = text.indexOf('\n', keepChars).let { if (it < 0) text.length else it + 1 }
      file.writeText(text.substring(cut), Charsets.UTF_8)
    }
  }
}
