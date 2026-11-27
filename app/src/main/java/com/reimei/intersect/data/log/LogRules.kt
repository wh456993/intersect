package com.reimei.intersect.data.log

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 日志级别:两档通道共用一套级别名。
 *
 * [debugChannel] 决定这一行归哪个通道:[INFO] / [WARN] / [ERROR] 进常规日志(app.log),
 * [DEBUG] / [TRACE] 进详细日志(debug.log)。两条通道各有自己的开关,互不影响。
 */
enum class LogLevel(val text: String, val debugChannel: Boolean) {
  TRACE("TRACE", true),
  DEBUG("DEBUG", true),
  INFO("INFO", false),
  WARN("WARN", false),
  ERROR("ERROR", false);

  companion object {
    /** 解析级别名;不认识的返回 null(调用方按 INFO 兜底)。 */
    fun of(text: String): LogLevel? =
      entries.firstOrNull { it.text.equals(text.trim(), ignoreCase = true) }
  }
}

/**
 * 一台设备当前的放行规则(纯数据,不碰 SharedPreferences)。
 *
 * 从 [com.reimei.intersect.data.LogSettings] 现取一份,再交给 [LogRules.allows] 判断。
 */
data class LogGate(
  val regularEnabled: Boolean = true,
  val debugEnabled: Boolean = false,
  /** 详细日志的级别门限:选 DEBUG 时 TRACE 不写,选 TRACE 时两档都写。 */
  val debugLevel: String = LogRules.LEVEL_DEBUG,
)

/**
 * 日志的**纯规则**:通道归属、放行判断、保留期截断、自动关闭判定。
 *
 * 全部是纯函数,单测直接调用(见 LogRulesTest):这些判断决定了「日志里能出现什么」,
 * 必须有测试钉住,而不是靠界面上的开关状态去推。
 */
object LogRules {

  const val LEVEL_DEBUG = "DEBUG"
  const val LEVEL_TRACE = "TRACE"

  /** 保留期选项(天);0 表示永不清理。 */
  const val RETENTION_NEVER = 0
  const val RETENTION_7D = 7
  const val RETENTION_30D = 30

  /** 详细日志自动关闭的选项(小时);0 表示不自动关。 */
  const val AUTO_CLOSE_NEVER = 0
  const val AUTO_CLOSE_2H = 2
  const val AUTO_CLOSE_8H = 8

  private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
  private const val HOUR_MILLIS = 60L * 60L * 1000L

  /**
   * 这一行现在该不该落盘。
   *
   * 常规通道只看常规开关;详细通道要开关开着、且级别不高于所选门限
   * ([LogGate.debugLevel]=DEBUG 时 TRACE 被挡掉)。
   */
  fun allows(gate: LogGate, level: LogLevel): Boolean {
    if (!level.debugChannel) return gate.regularEnabled
    if (!gate.debugEnabled) return false
    // 门限是「最详细允许到哪一档」:TRACE(4) > DEBUG(3) > INFO(2)...
    // 选 DEBUG 时只放 <= DEBUG 的详细级别(TRACE 被挡掉),选 TRACE 时两档都放
    return levelRank(level) <= levelRank(levelOf(gate.debugLevel))
  }

  /** 级别门限:不认识的写法一律按 DEBUG(最严的那一档)。 */
  fun levelOf(text: String): LogLevel =
    if (text.trim().equals(LEVEL_TRACE, ignoreCase = true)) LogLevel.TRACE else LogLevel.DEBUG

  /** 数字越大越详细;用于比较门限。 */
  fun levelRank(level: LogLevel): Int = when (level) {
    LogLevel.TRACE -> 4
    LogLevel.DEBUG -> 3
    LogLevel.INFO -> 2
    LogLevel.WARN -> 1
    LogLevel.ERROR -> 0
  }

  /**
   * 保留期的截断点:早于它的日志行该被清掉。
   *
   * [days] 为 0(或不大于 0)表示永不清理,返回 null。
   */
  fun cutoffMillis(nowMillis: Long, days: Int): Long? =
    if (days <= 0) null else nowMillis - days * DAY_MILLIS

  /** 详细日志是否已经到自动关闭时间。 */
  fun autoCloseDue(enabledAtMillis: Long, nowMillis: Long, hours: Int): Boolean {
    if (hours <= 0) return false
    if (enabledAtMillis <= 0L) return false
    return nowMillis - enabledAtMillis >= hours * HOUR_MILLIS
  }

  /** 一行的时间戳在不在保留期内;没有截断点时全部保留。 */
  fun keep(lineMillis: Long, cutoffMillis: Long?): Boolean =
    cutoffMillis == null || lineMillis <= 0L || lineMillis >= cutoffMillis

  private val stampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

  /** 一行日志的时间戳格式(文件里的行首就是它)。 */
  fun formatStamp(millis: Long): String = synchronized(stampFormat) { stampFormat.format(Date(millis)) }

  /**
   * 从行首解析时间戳;解析不出来返回 0。
   *
   * 解析失败的行**不当成过期**:坏数据不该因为读不懂就被悄悄删掉。
   */
  fun parseStamp(line: String): Long {
    if (line.length < 23) return 0L
    val head = line.substring(0, 23)
    return runCatching { synchronized(stampFormat) { stampFormat.parse(head)?.time ?: 0L } }
      .getOrDefault(0L)
  }
}
