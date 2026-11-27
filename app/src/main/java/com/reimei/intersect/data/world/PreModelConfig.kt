package com.reimei.intersect.data.world

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 前置模型的工作模式。Smart 仅为兼容旧代码保留,不再提供间隔触发。
 *
 * 前置模型每次都要发一次请求(花 token、要等网络),所以它必须是用户显式打开的
 * 能力,而不是默认行为。[Off] 是出厂值 —— **默认关闭时一次请求都不发**。
 */
enum class PreModelMode(val label: String) {
  /** 关闭:不产生任何前置模型请求(出厂值)。 */
  Off("关闭(默认)"),

  /** 智能触发:每隔若干轮跑一次(间隔可配),跟着聊天节奏走。 */
  Smart("智能触发"),

  /** 每轮分析:主模型请求前运行。 */
  EveryRound("每轮分析");

  companion object {
    /** 落盘用名字(`off` / `smart` / `every_round`),读不出来一律回落到 [Off]。 */
    fun fromName(name: String?): PreModelMode = when (name?.trim()?.lowercase()) {
      // 旧版智能模式迁移到每轮分析;关闭和未知值仍保持关闭。
      "smart" -> EveryRound
      "every_round", "everyround" -> EveryRound
      else -> Off
    }

    fun nameOf(mode: PreModelMode): String = when (mode) {
      Off -> "off"
      Smart -> "smart"
      EveryRound -> "every_round"
    }
  }
}

/**
 * P1 —— 前置模型的配置(模式 / 智能触发间隔 / 用哪条 API KEY)。
 *
 * 与 [com.reimei.intersect.data.BackgroundSetting] 同一套做法:开关直接写 SharedPreferences,
 * 界面状态由 Compose 的 `mutableStateOf` 驱动,改完即生效。
 *
 * 纪律:
 * - **默认关闭**([mode] 出厂为 [PreModelMode.Off]),创建角色时不会自动调用前置模型;
 * - [apiKeyId] 为 null 表示跟随会话(与主模型同一条 API KEY),不另抄一份密钥;
 * - 前置模型只产出**提案**,正式状态必须经 [WorldProposalValidator] 与程序提交(见 `MainViewModel`)。
 */
object PreModelConfig {
  private const val PREFS = "pre_model_setting"
  private const val KEY_MODE = "mode"
  private const val KEY_INTERVAL = "interval_rounds"
  private const val KEY_API_KEY_ID = "api_key_id"

  /** 智能触发的默认间隔(轮)。与自动总结的节奏一致,免得两套节奏互相拉扯。 */
  const val DEFAULT_INTERVAL_ROUNDS = 20

  /** 可选的间隔档位(界面上就这几档,不做自由输入)。 */
  val INTERVAL_CHOICES: List<Int> = listOf(10, 20, 30, 50)

  var mode: PreModelMode by mutableStateOf(PreModelMode.Off)
    private set

  /** 智能触发的间隔(轮),恒在 [INTERVAL_CHOICES] 范围内。 */
  var intervalRounds: Int by mutableStateOf(DEFAULT_INTERVAL_ROUNDS)
    private set

  /** 用哪条 API KEY:null = 跟随会话(与主模型同一条)。 */
  var apiKeyId: String? by mutableStateOf(null)
    private set

  private var prefs: SharedPreferences? = null

  /** 前置模型是否启用。关闭时调用方不该发任何请求。 */
  val enabled: Boolean get() = mode != PreModelMode.Off

  /** 在主界面组合之前调一次即可,重复调用无副作用。 */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    mode = PreModelMode.fromName(p.getString(KEY_MODE, null))
    intervalRounds = clampInterval(p.getInt(KEY_INTERVAL, DEFAULT_INTERVAL_ROUNDS))
    apiKeyId = p.getString(KEY_API_KEY_ID, null)?.takeIf { it.isNotBlank() }
  }

  fun setMode(context: Context, value: PreModelMode) {
    mode = value
    prefsOf(context).edit().putString(KEY_MODE, PreModelMode.nameOf(value)).apply()
  }

  fun setInterval(context: Context, rounds: Int) {
    val value = clampInterval(rounds)
    intervalRounds = value
    prefsOf(context).edit().putInt(KEY_INTERVAL, value).apply()
  }

  /** 传 null 表示改回「跟随会话」。 */
  fun setApiKeyId(context: Context, id: String?) {
    apiKeyId = id?.takeIf { it.isNotBlank() }
    prefsOf(context).edit().putString(KEY_API_KEY_ID, apiKeyId).apply()
  }

  /** 间隔落到最近的合法档位:坏数据不会让「智能触发」变成每轮都跑。 */
  fun clampInterval(rounds: Int): Int =
    INTERVAL_CHOICES.minByOrNull { kotlin.math.abs(it - rounds) } ?: DEFAULT_INTERVAL_ROUNDS

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}

/**
 * P1 —— 触发判定(**纯函数**,可单测)。发不发请求只看这一处,别在别处再写一遍。
 *
 * - 关闭:永远不发,哪怕配了 KEY;
 * - 没有可用的 API KEY:发不出去,当作不发(不要拿空 KEY 去撞网络);
 * - 旧智能模式兼容为每轮分析,间隔参数不再影响触发;
 * - 每轮分析:每轮都发。
 */
object PreModelTrigger {
  fun shouldRun(
    mode: PreModelMode,
    intervalRounds: Int,
    atRound: Int,
    lastRound: Int?,
    hasApiKey: Boolean,
  ): Boolean {
    if (mode == PreModelMode.Off) return false
    if (!hasApiKey) return false
    return when (mode) {
      PreModelMode.Off -> false
      PreModelMode.EveryRound -> true
      PreModelMode.Smart -> true // 兼容旧代码持有的枚举值;不再按间隔触发。
    }
  }
}
