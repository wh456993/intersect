package com.reimei.intersect.data.pricing

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * 请求发生时在**某个计价时区**里的本地时间。
 *
 * 为什么要专门一个类型:时段价格的每一档都按「星期 + 当天的分钟数」匹配,而星期与分钟数
 * 只有定了时区才有意义。用户可能在上海、服务商可能按太平洋时间公布价格,两边算出来的
 * 高峰时段完全不同 —— 时区一旦含糊,费用就是错的,而且错得看不出来。
 */
data class PricingClock(
  val epochMs: Long,
  val zoneId: String,
  /** ISO 8601 带偏移的本地时刻,如 `2026-11-29T10:15:00+08:00`。 */
  val localTime: String,
  /** `yyyy-MM-dd` 的本地日期(节假日窗口按它比)。 */
  val date: String,
  /** ISO 星期:周一 = 1 ...... 周日 = 7。 */
  val weekday: Int,
  /** 当天 0:00 起算的分钟数,0..1439。 */
  val minuteOfDay: Int,
) {
  val previousWeekday: Int get() = if (weekday == 1) 7 else weekday - 1
}

/**
 * 时区换算。**只用 `java.util`**:minSdk 21 上没有 `java.time`(除非开 desugaring,
 * 本工程没开),而 [TimeZone] + [GregorianCalendar] 本身就带完整的 tzdata 与夏令时规则。
 *
 * 两条硬规矩:
 * 1. **非法 IANA ID 不做兜底**:`TimeZone.getTimeZone("Asia/Shangai")` 会静默返回 GMT,
 *    那会把「配置写错」伪装成「价格算对了但差 8 小时」。这里显式判非法,交给调用方标成
 *    [PricingStatus.UNESTIMATED_INVALID_TIMEZONE]。
 * 2. **夏令时按真实偏移算**:字段全部从带时区的 [GregorianCalendar] 取,不自己做 `+8 小时`
 *    之类的算术 —— 有夏令时的地区(如 America/New_York)在切换日会差一小时。
 */
object PricingClockAt {
  /** `TimeZone.getAvailableIDs()` 每次调用都要拷一份数组,缓存成集合。 */
  private val availableIds: Set<String> by lazy { TimeZone.getAvailableIDs().toSet() }

  fun isValidZone(zoneId: String?): Boolean {
    val id = zoneId?.trim().orEmpty()
    return id.isNotEmpty() && availableIds.contains(id)
  }

  /** 设备的系统时区 id(旧价格口径没有规则时区,按它记录当时的计价时区)。 */
  fun systemZoneId(): String = TimeZone.getDefault().id

  /**
   * [epochMs] 在 [zoneId] 下的本地时间;**时区非法返回 null**(不返回 GMT 时间)。
   */
  fun of(epochMs: Long, zoneId: String): PricingClock? {
    val id = zoneId.trim()
    if (!isValidZone(id)) return null
    val zone = TimeZone.getTimeZone(id)
    val calendar = GregorianCalendar(zone, Locale.US).apply { timeInMillis = epochMs }
    val weekday = isoWeekday(calendar.get(Calendar.DAY_OF_WEEK))
    val minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
    val date = String.format(
      Locale.US,
      "%04d-%02d-%02d",
      calendar.get(Calendar.YEAR),
      calendar.get(Calendar.MONTH) + 1,
      calendar.get(Calendar.DAY_OF_MONTH),
    )
    val offset = zone.getOffset(epochMs)
    val localTime = String.format(
      Locale.US,
      "%sT%02d:%02d:%02d%s",
      date,
      calendar.get(Calendar.HOUR_OF_DAY),
      calendar.get(Calendar.MINUTE),
      calendar.get(Calendar.SECOND),
      offsetText(offset),
    )
    return PricingClock(
      epochMs = epochMs,
      zoneId = id,
      localTime = localTime,
      date = date,
      weekday = weekday,
      minuteOfDay = minuteOfDay,
    )
  }

  /**
   * `yyyy-MM-dd` 本地零点的时间戳(epoch ms);时区非法或日期写坏返回 null。
   *
   * 官方预设里的「价格生效日期」是**日历日**,落成规则要换算成时间戳才有意义。
   */
  fun startOfDay(date: String, zoneId: String): Long? {
    if (!isValidZone(zoneId)) return null
    val parts = date.trim().split('-')
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null
    val calendar = GregorianCalendar(TimeZone.getTimeZone(zoneId.trim()), Locale.US)
    calendar.clear()
    calendar.set(year, month - 1, day, 0, 0, 0)
    // 夏令时切换日 00:00 可能不存在:Calendar 会自动顺延,这里接受它的结果
    return calendar.timeInMillis
  }

  /** `Calendar.SUNDAY=1` → ISO 的 `周日=7`;其余 `dow - 1` 即 ISO 星期。 */
  private fun isoWeekday(calendarDayOfWeek: Int): Int =
    if (calendarDayOfWeek == Calendar.SUNDAY) 7 else calendarDayOfWeek - 1

  /** `+08:00` / `-05:00` / `+00:00`。自己拼,不依赖 `SimpleDateFormat` 的 `X` 模式(API 24 才有)。 */
  private fun offsetText(offsetMillis: Int): String {
    val sign = if (offsetMillis < 0) '-' else '+'
    val totalMinutes = Math.abs(offsetMillis) / 60_000
    return String.format(Locale.US, "%c%02d:%02d", sign, totalMinutes / 60, totalMinutes % 60)
  }
}
