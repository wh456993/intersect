package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reimei.intersect.data.log.LogGate
import com.reimei.intersect.data.log.LogLevel
import com.reimei.intersect.data.log.LogRules

/**
 * 日志设置(设置 → 开发者 → 日志):两档通道各自的开关、保留期与自动关闭。
 *
 * 两组东西:
 * - **常规日志**:INFO / WARN / ERROR,默认开,保留 7 天(可改 30 天 / 永不清理);
 * - **详细日志**:DEBUG / TRACE,默认关,可自动关闭(默认 2 小时)。
 *
 * 这里**没有**调试记录(Inspector)的开关:那个总闸就是开发者页上的「调试模式」
 * ([DevMode]),一个开关管住「全部显示」「调试记录」入口与 Inspector 落盘三件事。
 * 两处各设一个开关只会让人分不清哪个才算开。
 *
 * 与 [DevMode] / [BackgroundSetting] 同一套做法:改完即落盘,界面状态由 Compose 状态驱动,
 * 所以正在看的页面会立刻跟着变。写盘用的 SharedPreferences 在 [init] 时取一次,
 * 之后各个 setter 不必再传 Context(日志调用点遍布整个数据层,到处传 Context 只会更容易漏)。
 */
object LogSettings {
  private const val PREFS = "log_settings"

  private const val KEY_REGULAR_ENABLED = "regular_enabled"
  private const val KEY_RETENTION_DAYS = "regular_retention_days"
  private const val KEY_DEBUG_ENABLED = "debug_enabled"
  private const val KEY_DEBUG_LEVEL = "debug_level"
  private const val KEY_DEBUG_AUTO_HOURS = "debug_auto_hours"
  private const val KEY_DEBUG_ENABLED_AT = "debug_enabled_at"

  /** 常规日志开关:默认开。 */
  var regularEnabled by mutableStateOf(true)
    private set

  /** 常规日志保留期(天):7 / 30 / 0(永不清理)。默认 7。 */
  var retentionDays by mutableStateOf(LogRules.RETENTION_7D)
    private set

  /** 详细日志开关:默认关。 */
  var debugEnabled by mutableStateOf(false)
    private set

  /** 详细日志级别:DEBUG / TRACE。默认 DEBUG。 */
  var debugLevel by mutableStateOf(LogRules.LEVEL_DEBUG)
    private set

  /** 详细日志自动关闭时长(小时):2 / 8 / 0(不自动关)。默认 2。 */
  var debugAutoCloseHours by mutableStateOf(LogRules.AUTO_CLOSE_2H)
    private set

  /** 详细日志这次是什么时候打开的(毫秒):自动关闭按它算。 */
  var debugEnabledAt by mutableStateOf(0L)
    private set

  private var prefs: SharedPreferences? = null

  /** 在主界面组合之前调用一次即可,重复调用无副作用。 */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    regularEnabled = p.getBoolean(KEY_REGULAR_ENABLED, true)
    retentionDays = p.getInt(KEY_RETENTION_DAYS, LogRules.RETENTION_7D)
    debugEnabled = p.getBoolean(KEY_DEBUG_ENABLED, false)
    debugLevel = p.getString(KEY_DEBUG_LEVEL, LogRules.LEVEL_DEBUG) ?: LogRules.LEVEL_DEBUG
    debugAutoCloseHours = p.getInt(KEY_DEBUG_AUTO_HOURS, LogRules.AUTO_CLOSE_2H)
    debugEnabledAt = p.getLong(KEY_DEBUG_ENABLED_AT, 0L)
  }

  fun updateRegularEnabled(value: Boolean) {
    regularEnabled = value
    write { it.putBoolean(KEY_REGULAR_ENABLED, value) }
  }

  fun updateRetentionDays(value: Int) {
    retentionDays = value
    write { it.putInt(KEY_RETENTION_DAYS, value) }
  }

  /**
   * 开 / 关详细日志。
   *
   * 打开时记下时间戳 —— 自动关闭按「打开那一刻 + N 小时」算;
   * 关闭时把时间戳清零,下次打开重新计时。
   */
  fun updateDebugEnabled(value: Boolean, nowMillis: Long = System.currentTimeMillis()) {
    debugEnabled = value
    debugEnabledAt = if (value) nowMillis else 0L
    write {
      it.putBoolean(KEY_DEBUG_ENABLED, value)
      it.putLong(KEY_DEBUG_ENABLED_AT, debugEnabledAt)
    }
  }

  fun updateDebugLevel(value: String) {
    val level = if (value == LogRules.LEVEL_TRACE) LogRules.LEVEL_TRACE else LogRules.LEVEL_DEBUG
    debugLevel = level
    write { it.putString(KEY_DEBUG_LEVEL, level) }
  }

  fun updateDebugAutoCloseHours(value: Int) {
    debugAutoCloseHours = value
    write { it.putInt(KEY_DEBUG_AUTO_HOURS, value) }
  }

  /**
   * 到点自动关闭详细日志;返回这次有没有真的关掉。
   *
   * 由 [LogPolicy] 在每次写日志 / 打开设置页时调用:进程可能几天没重启,
   * 不能指望「下次启动再检查」。
   */
  fun refreshAutoClose(nowMillis: Long = System.currentTimeMillis()): Boolean {
    if (!debugEnabled) return false
    if (!LogRules.autoCloseDue(debugEnabledAt, nowMillis, debugAutoCloseHours)) return false
    updateDebugEnabled(false, nowMillis)
    return true
  }

  /** 当前放行规则的一份快照。 */
  fun gate(): LogGate = LogGate(
    regularEnabled = regularEnabled,
    debugEnabled = debugEnabled,
    debugLevel = debugLevel,
  )

  private fun write(block: (SharedPreferences.Editor) -> Unit) {
    val p = prefs ?: return
    val editor = p.edit()
    block(editor)
    editor.apply()
  }
}

/**
 * 日志策略的对外门面:所有「要不要写、写不写得起」的判断都从这里走。
 *
 * 数据层调用点只需要拿 [gate] 或直接问 [allows],不必各自读一遍设置。
 */
object LogPolicy {

  /** 当前规则;读之前先处理自动关闭(过期就把详细日志关掉)。 */
  fun gate(): LogGate {
    LogSettings.refreshAutoClose()
    return LogSettings.gate()
  }

  /** 这一行现在该不该落盘。 */
  fun allows(level: LogLevel): Boolean = LogRules.allows(gate(), level)

  /** 详细通道现在是不是真的在写(开关开着且没过自动关闭时间)。 */
  fun debugActive(): Boolean = gate().debugEnabled

  /** 常规日志的保留期截断点:null 表示永不清理。 */
  fun retentionCutoff(nowMillis: Long = System.currentTimeMillis()): Long? =
    LogRules.cutoffMillis(nowMillis, LogSettings.retentionDays)
}
