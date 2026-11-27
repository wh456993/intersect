package com.reimei.intersect.data.gsp

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * 时间格式的唯一出口:ISO-8601 UTC(`2026-11-22T00:00:00Z`)。
 *
 * 为什么不用 `java.time`:本工程 minSdk 21 且没开脱糖(见 app/build.gradle),
 * `java.time` 在 21/22 上不存在;`SimpleDateFormat` 又对年/月/日之外的东西(尤其是 `X` 时区符)
 * 在旧 API 上支持不全。所以这里**手写解析**:格式固定、规则明确、单测能逐个边界钉死。
 *
 * 打印用 [CALENDAR] 的 UTC 时区,解析接受 `Z` 与 `±HH:MM` 偏移,
 * 但**生成的一律是 `Z`**——同一份数据在任何设备上都写出同样的字节。
 */
object GspTime {

  /** `2026-11-22T00:00:00Z`,可选毫秒、可选偏移。 */
  private val ISO = Regex(
    """^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,3}))?(Z|[+-]\d{2}:\d{2})$"""
  )

  fun nowIso(): String = isoOf(System.currentTimeMillis())

  /** epoch 毫秒 → `yyyy-MM-dd'T'HH:mm:ss'Z'`(UTC)。 */
  fun isoOf(epochMillis: Long): String {
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
    calendar.timeInMillis = epochMillis
    return String.format(
      Locale.US,
      "%04d-%02d-%02dT%02d:%02d:%02dZ",
      calendar.get(Calendar.YEAR),
      calendar.get(Calendar.MONTH) + 1,
      calendar.get(Calendar.DAY_OF_MONTH),
      calendar.get(Calendar.HOUR_OF_DAY),
      calendar.get(Calendar.MINUTE),
      calendar.get(Calendar.SECOND),
    )
  }

  /** 是不是本规范认的时间文本(月/日/闰年都按真实日历校验)。 */
  fun isValid(raw: String?): Boolean = parse(raw) != null

  /** epoch 毫秒 → ISO 文本;无法解析时返回 `null`。 */
  fun parse(raw: String?): Long? {
    val text = raw?.trim().orEmpty()
    val groups = ISO.matchEntire(text)?.groupValues ?: return null
    val year = groups[1].toIntOrNull() ?: return null
    val month = groups[2].toIntOrNull() ?: return null
    val day = groups[3].toIntOrNull() ?: return null
    val hour = groups[4].toIntOrNull() ?: return null
    val minute = groups[5].toIntOrNull() ?: return null
    val second = groups[6].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 60) return null
    // 月份天数也要按真实日历查:否则 2026-02-30 会被判成合法值,再被 Calendar 悄悄滚到 3 月,
    // 结果是「校验通过但落盘的时刻不是用户写的那个」
    if (day > daysInMonth(year, month)) return null
    val millis = groups[7].takeIf { it.isNotEmpty() }?.padEnd(3, '0')?.toIntOrNull() ?: 0
    val zone = groups[8]
    val offsetMinutes = when {
      zone == "Z" -> 0
      else -> {
        val sign = if (zone[0] == '-') -1 else 1
        val hh = zone.substring(1, 3).toIntOrNull() ?: return null
        val mm = zone.substring(4, 6).toIntOrNull() ?: return null
        if (hh > 23 || mm > 59) return null
        sign * (hh * 60 + mm)
      }
    }
    val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
    calendar.clear()
    calendar.set(year, month - 1, day, hour, minute, second)
    calendar.set(Calendar.MILLISECOND, millis)
    // 本地字段按给定偏移解释:减去偏移量才是 UTC 时刻
    return calendar.timeInMillis - offsetMinutes * 60_000L
  }

  private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
    else -> 0
  }
}

/**
 * 时钟抽象:仓储层写 `updatedAt` 的地方都走它,单测注入固定时钟即可断言逐字节相等。
 *
 * 单独抽一层是因为「直接调 `System.currentTimeMillis()`」会让 T07/T15 这类
 * 「写进去再读出来完全一样」的断言变成有时序抖动的脆弱测试。
 */
fun interface GspClock {
  fun nowIso(): String

  companion object {
    val SYSTEM = GspClock { GspTime.nowIso() }

    /** 固定时钟:所有写操作都记这个时刻。 */
    fun fixed(iso: String): GspClock = GspClock { iso }
  }
}
