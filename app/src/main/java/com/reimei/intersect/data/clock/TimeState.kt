package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.Period
import com.reimei.intersect.data.time.PeriodNouns

/**
 * 模块 1.1 —— 时间子系统的核心状态(纯数据,不放任何行为)。
 *
 * 与 [com.reimei.intersect.data.time.ClockState] 的分工:
 * - `ClockState` 是**剧情时钟**(分钟数 + 日期锚点 + 导演补丁),由 `TimeAuthority` 唯一写入口维护,
 *   已经接在注入链上,不能动;
 * - 本类是新模块的**时钟快照**:以毫秒物理时间([currentTimeMillis])为源,带暂停状态、
 *   最后交互时间、纪年名、气象与时段的语义映射表。
 *
 * [timePeriodMap] 的默认值直接取 [PeriodNouns.DEFAULT]:时段枚举与默认名词都是既有冻结表,
 * 新模块不另造一套(`Period` 的注释里写明加时段属新任务)。
 */
data class TimeState(
  /** 当前虚拟时刻(毫秒,UTC 基准的整数换算,不含时区)。 */
  val currentTimeMillis: Long,
  /** 暂停中:虚拟时间不再推进([ClockAuthority] 负责冻结与剔除后台时间差)。 */
  val isPaused: Boolean = false,
  /** 最后一次交互时刻(毫秒)。时间回退与「用户刚说完话」的判断都用它。 */
  val lastInteractionTime: Long = currentTimeMillis,
  /** 历法纪元名(空串表示公元),只影响人读文本,不参与任何换算。 */
  val eraName: String = "",
  /** 气象信息(空串表示未设定)。 */
  val weather: String = "",
  /** 时段语义映射表:枚举 → 人读名词。缺项时回落到 [PeriodNouns] 的默认词。 */
  val timePeriodMap: Map<Period, String> = DEFAULT_PERIOD_MAP,
) {

  /** 一天内的第几分钟(0..1439)。 */
  val minuteOfDay: Int get() = TimeMath.minuteOfDay(currentTimeMillis)

  /** 当前时段。 */
  val period: Period get() = Period.fromMinute(minuteOfDay)

  /** 当前时段的语义词(如「清晨」)。 */
  val periodWord: String
    get() = timePeriodMap[period]?.takeIf { it.isNotBlank() } ?: PeriodNouns.defaultNoun(period)

  /** 1970-01-01 起算的天序号(整数,无时区)。 */
  val epochDay: Long get() = TimeMath.epochDay(currentTimeMillis)

  /** 拆好的年月日时分秒与星期。 */
  val civil: TimeMath.CivilDate get() = TimeMath.civil(currentTimeMillis)

  /** 只改时刻,交互时间跟着走(用户动作把时间推到某个点了)。 */
  fun at(millis: Long): TimeState = copy(currentTimeMillis = millis, lastInteractionTime = millis)

  /** 冻结在某个时刻。 */
  fun frozenAt(millis: Long): TimeState = copy(currentTimeMillis = millis, isPaused = true)

  /** 从暂停恢复,基准时刻为 [millis]。 */
  fun resumedAt(millis: Long): TimeState = copy(currentTimeMillis = millis, isPaused = false)

  /** 只更新交互时间(不推进时钟)。 */
  fun touch(at: Long): TimeState = copy(lastInteractionTime = at)

  fun withWeather(value: String): TimeState = copy(weather = value)

  fun withEra(name: String): TimeState = copy(eraName = name)

  companion object {
    /** 默认时段语义表:直接用既有冻结表的默认名词。 */
    val DEFAULT_PERIOD_MAP: Map<Period, String> = PeriodNouns.DEFAULT

    /** 起一个状态(交互时间默认等于当前时刻)。 */
    fun of(
      currentTimeMillis: Long,
      eraName: String = "",
      weather: String = "",
      timePeriodMap: Map<Period, String> = DEFAULT_PERIOD_MAP,
    ): TimeState = TimeState(
      currentTimeMillis = currentTimeMillis,
      lastInteractionTime = currentTimeMillis,
      eraName = eraName,
      weather = weather,
      timePeriodMap = timePeriodMap,
    )
  }
}

/**
 * 毫秒 ↔ 年月日时分秒的整数换算。
 *
 * 全部按 **UTC 基准的整数运算**处理,不碰时区、不碰 `Calendar`:与
 * [com.reimei.intersect.data.time.SceneCalendar] 同一口径(那里用日期锚点,这里用毫秒),
 * 所以同一时刻在两边算出来的年月日一致,单测在 JVM 上跑也不会因为设备时区而变。
 */
object TimeMath {
  const val MILLIS_PER_SECOND = 1_000L
  const val MILLIS_PER_MINUTE = 60 * MILLIS_PER_SECOND
  const val MILLIS_PER_HOUR = 60 * MILLIS_PER_MINUTE
  const val MILLIS_PER_DAY = 24 * MILLIS_PER_HOUR

  const val MINUTES_PER_DAY = 1_440

  /** 向下取整的除法(负数也朝 −∞ 取整;`/` 对负数是向零截断,不能直接用)。 */
  fun floorDiv(a: Long, b: Long): Long {
    val q = a / b
    return if (a % b != 0L && (a xor b) < 0) q - 1 else q
  }

  /** 非负余数(Range: 0 until b)。 */
  fun floorMod(a: Long, b: Long): Long {
    val r = a % b
    return if (r < 0) r + b else r
  }

  /** 毫秒 → 1970-01-01 起算的天序号。 */
  fun epochDay(millis: Long): Long = floorDiv(millis, MILLIS_PER_DAY)

  /** 毫秒 → 一天内的第几分钟(0..1439)。 */
  fun minuteOfDay(millis: Long): Int =
    floorMod(floorDiv(millis, MILLIS_PER_MINUTE), MINUTES_PER_DAY.toLong()).toInt()

  /** 毫秒 → 拆好的年月日时分秒 + 星期。 */
  fun civil(millis: Long): CivilDate {
    val days = epochDay(millis)
    val (year, month, day) = com.reimei.intersect.data.time.SceneCalendar.civilOf(
      days.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    )
    val secondOfDay = floorMod(floorDiv(millis, MILLIS_PER_SECOND), 86_400L).toInt()
    // 1970-01-01 是星期四:天序号 0 → 星期 4(ISO:周一 = 1)
    val weekday = (floorMod(days + 3, 7L) + 1).toInt()
    return CivilDate(
      year = year,
      month = month,
      day = day,
      hour = secondOfDay / 3_600,
      minute = secondOfDay % 3_600 / 60,
      second = secondOfDay % 60,
      weekday = weekday,
    )
  }

  /** 毫秒 + 分钟数(推进用;负数为回退)。 */
  fun plusMinutes(millis: Long, minutes: Int): Long = millis + minutes.toLong() * MILLIS_PER_MINUTE

  /** 两个时刻相差多少毫秒(可为负)。 */
  fun diffMillis(from: Long, to: Long): Long = to - from

  /** 拆好的公历日期与时刻,外加 ISO 星期(周一 = 1 ... 周日 = 7)。 */
  data class CivilDate(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val weekday: Int,
  ) {
    /** 星期名:「星期一」...「星期日」。 */
    val weekdayName: String get() = WEEKDAY_NAMES[(weekday - 1).coerceIn(0, 6)]

    private companion object {
      val WEEKDAY_NAMES = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
    }
  }
}
