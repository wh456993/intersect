package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.ClockState
import com.reimei.intersect.data.time.Period
import com.reimei.intersect.data.time.SceneCalendar
import com.reimei.intersect.data.time.SceneConfig

/**
 * P0 —— 两套时钟之间的**换算桥**(纯函数,无状态,可单测)。
 *
 * 为什么需要它:项目里有两个时间表示,口径本来就不同 ——
 * - 剧情时钟([ClockState]):`dateAnchor`(0 = [SceneConfig] 纪元日,即 2026-01-01)+ `exactTime`(一天的分钟数);
 * - 虚拟时钟([TimeState]):从 1970-01-01 起算的毫秒整数([TimeMath] 口径)。
 *
 * 两者其实是同一个历法,只差一个常量偏移,所以这里只做「天序号 ↔ 毫秒」的平移,
 * 不引入任何新的历法算法:天序号用 [SceneCalendar.daysFromCivil],分钟/天序号用 [TimeMath]。
 *
 * **只用来算差值**(见 [UnifiedTimeAuthority]):把虚拟时钟的绝对基准搬到剧情日期会让
 * `WorldTick` 一下算出几个月的时间差,角色当场饿死。所以这里提供 [deltaMillis] / [deltaMinutes],
 * 绝对换算([millisOf] / [dateAnchorOf] / [minuteOfDayOf])只在调试与断言里用。
 */
object ClockBridge {

  /** 纪元的「1970-01-01 起算天序号」:`dateAnchor = 0` 对应的那一天。 */
  val EPOCH_DAY_INDEX: Int = SceneCalendar.daysFromCivil(
    SceneConfig.EPOCH_YEAR,
    SceneConfig.EPOCH_MONTH,
    SceneConfig.EPOCH_DAY,
  )

  /** 剧情时钟 → 毫秒(以 [TimeMath] 口径,UTC 整数换算,不含时区)。 */
  fun millisOf(state: ClockState): Long = millisOf(state.dateAnchor, state.exactTime)

  /** 日期锚点 + 一天的分钟数 → 毫秒。分钟数先归一(`24:00` 与 `0:00` 同一时刻)。 */
  fun millisOf(dateAnchor: Int, minuteOfDay: Int): Long =
    (EPOCH_DAY_INDEX.toLong() + dateAnchor) * TimeMath.MILLIS_PER_DAY +
      Period.normalize(minuteOfDay).toLong() * TimeMath.MILLIS_PER_MINUTE

  /** 毫秒 → 日期锚点(超出 Int 的极端值夹住,不让一次坏数据把账本打崩)。 */
  fun dateAnchorOf(millis: Long): Int =
    (TimeMath.epochDay(millis) - EPOCH_DAY_INDEX.toLong())
      .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
      .toInt()

  /** 毫秒 → 一天的分钟数(0..1439)。 */
  fun minuteOfDayOf(millis: Long): Int = TimeMath.minuteOfDay(millis)

  /** 两个剧情状态相差多少毫秒(可为负)。时间字段都是分钟对齐的,结果是整分钟。 */
  fun deltaMillis(before: ClockState, after: ClockState): Long = millisOf(after) - millisOf(before)

  /** 两个剧情状态相差多少分钟(可为负)。 */
  fun deltaMinutes(before: ClockState, after: ClockState): Long =
    deltaMillis(before, after) / TimeMath.MILLIS_PER_MINUTE
}
