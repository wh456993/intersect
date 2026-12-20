package com.reimei.intersect.data.time

import android.content.Context
import com.reimei.intersect.data.appPrefs

/**
 * P0 —— 「按现实时间速率计时」的现实时间累加器。
 *
 * 剧情时钟([ClockState])只存剧情时间,不知道现实里过了多久。这里给每个角色记一个
 * **上次结算的现实时刻**(毫秒,prefs `program_clock`),每次结算把「现实里走过的整分钟」
 * 交给 `UnifiedTimeAuthority.advanceProgramMinutes`:它按倍率推进账本,并把虚拟时钟按同一增量镜像。
 *
 * 只累计**整分钟**:不足一分钟的余量留在基准里,下次接着算 —— 这样高频调用(每 30 秒一次)
 * 也不会把秒数反复丢掉,时间不会越走越慢。
 *
 * 暂停(进后台 / 用户输入期间 / `/time pause`)由调用方决定:暂停时不推进,只把基准推到现在
 * (暂停期间的现实时间不计入剧情)。
 */
object ProgramClock {
  private const val PREFS = "program_clock"
  private const val PREFIX = "last_"

  /** 一现实分钟的毫秒数(整分钟结算的时间单位)。 */
  const val MINUTE_MILLIS = 60_000L

  /** 一次结算的结果:[minutes] 是这段现实时间里走过的整分钟数,[nextBase] 是新的结算基准。 */
  data class Elapsed(val minutes: Int, val nextBase: Long)

  /**
   * 纯函数:距上次结算过了几个整分钟、下次从哪个时刻接着算。
   *
   * 不足一分钟的余量保留在 [Elapsed.nextBase] 里(不是直接取 now),否则每次调用都丢掉几十秒,
   * 长期下来时钟会明显慢于现实时间。时钟回拨(now < last)按 0 分钟处理并保留原基准。
   */
  fun elapsed(lastBaseMillis: Long, nowMillis: Long): Elapsed {
    val span = (nowMillis - lastBaseMillis).coerceAtLeast(0L)
    val minutes = (span / MINUTE_MILLIS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return Elapsed(minutes, lastBaseMillis + minutes.toLong() * MINUTE_MILLIS)
  }

  /** 上次结算的现实时刻;从没结算过返回 null。 */
  fun lastSync(context: Context, friendId: String): Long? {
    val prefs = context.appPrefs(PREFS)
    val key = PREFIX + friendId
    return if (prefs.contains(key)) prefs.getLong(key, 0L) else null
  }

  /** 记下新的结算基准。 */
  fun markSync(context: Context, friendId: String, realMillis: Long) {
    context.appPrefs(PREFS).edit().putLong(PREFIX + friendId, realMillis).apply()
  }

  /** 删角色时清掉记录,不留孤儿键。 */
  fun remove(context: Context, friendId: String) {
    context.appPrefs(PREFS).edit().remove(PREFIX + friendId).apply()
  }
}
