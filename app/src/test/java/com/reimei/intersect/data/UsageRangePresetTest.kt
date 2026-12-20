package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * 阶段 4 的时间档位([UsageRange.today] / [thisWeek] / [thisMonth] / `presetLabel`)。
 *
 * 两件事必须钉住:
 * - 新档位的边界是**本地自然日 / 自然周(周一起)/ 自然月**,不是「近 N 天」的近似;
 * - 旧的 `All` 与 `lastDays()` 的文案与行为一个字都没变(阶段 4 只加字段)。
 */
class UsageRangePresetTest {

  private val zone = TimeZone.getTimeZone("UTC")

  private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
    Calendar.getInstance(zone).apply {
      clear()
      set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

  private fun field(ms: Long, which: Int): Int =
    Calendar.getInstance(zone).apply { timeInMillis = ms }.get(which)

  @Test
  fun `今日 - 从今天零点到当天最后一毫秒`() {
    val now = at(2026, 11, 29, hour = 15, minute = 30)
    val range = UsageRange.today(now, zone)
    val day = UsageDays.today(now, zone)
    assertEquals(UsageDays.localDayStart(day, zone), range.fromMs)
    assertEquals(UsageDays.localDayStart(day + 1, zone) - 1, range.toMs)
    assertEquals("今日", range.label)
    // 自己装着自己:now 必须落在区间内
    assertTrue(now >= range.fromMs!! && now <= range.toMs!!)
    assertNull(range.presetDays)
  }

  @Test
  fun `本周 - 从周一零点到周日最后一毫秒`() {
    // 2026-11-29 是周日:本周应回溯到 11-23(周一)
    val now = at(2026, 11, 29)
    val range = UsageRange.thisWeek(now, zone)
    assertEquals(Calendar.MONDAY, field(range.fromMs!!, Calendar.DAY_OF_WEEK))
    assertEquals(2026, field(range.fromMs!!, Calendar.YEAR))
    assertEquals(11, field(range.fromMs!!, Calendar.MONTH) + 1)
    assertEquals(23, field(range.fromMs!!, Calendar.DAY_OF_MONTH))
    assertEquals("本周", range.label)
    // 跨度恰好 7 天减 1 毫秒
    assertEquals(7L * UsageDays.MILLIS_PER_DAY - 1, range.toMs!! - range.fromMs!!)
  }

  @Test
  fun `本月 - 二月是 28 天,不是 30 天`() {
    val now = at(2026, 2, 15)
    val range = UsageRange.thisMonth(now, zone)
    assertEquals(1, field(range.fromMs!!, Calendar.DAY_OF_MONTH))
    assertEquals(2, field(range.fromMs!!, Calendar.MONTH) + 1)
    assertEquals(28, field(range.toMs!!, Calendar.DAY_OF_MONTH))
    assertEquals(23, field(range.toMs!!, Calendar.HOUR_OF_DAY))
    assertEquals(59, field(range.toMs!!, Calendar.MINUTE))
    assertEquals("本月", range.label)
  }

  @Test
  fun `本月 - 跨年十二月加一个月落在次年一月`() {
    val now = at(2026, 12, 31, hour = 23)
    val range = UsageRange.thisMonth(now, zone)
    // 区间末尾是本月最后一毫秒(12-31 23:59:59.999),不是下月一号
    assertEquals(2026, field(range.toMs!!, Calendar.YEAR))
    assertEquals(12, field(range.toMs!!, Calendar.MONTH) + 1)
    assertEquals(31, field(range.toMs!!, Calendar.DAY_OF_MONTH))
    assertEquals(23, field(range.toMs!!, Calendar.HOUR_OF_DAY))
    // 下月一号零点正好是区间末尾 + 1
    val nextMonth = Calendar.getInstance(zone).apply {
      timeInMillis = range.toMs!! + 1
    }
    assertEquals(2027, nextMonth.get(Calendar.YEAR))
    assertEquals(1, nextMonth.get(Calendar.MONTH) + 1)
    assertEquals(1, nextMonth.get(Calendar.DAY_OF_MONTH))
    assertEquals(0, nextMonth.get(Calendar.HOUR_OF_DAY))
  }

  @Test
  fun `兼容 - 旧取值文案与行为不变`() {
    assertEquals("全部时间", UsageRange.All.label)
    assertEquals(false, UsageRange.All.active)
    assertEquals("近 7 天", UsageRange.lastDays(7).label)
    assertEquals(7, UsageRange.lastDays(7).presetDays)
    // 新字段默认 null,旧调用点构造出来的实例与原语义完全一致
    assertNull(UsageRange(null, null, 7).presetLabel)
  }

  @Test
  fun `兼容 - presetLabel 优先于 presetDays`() {
    assertEquals("自定义 10-01 ~ 10-07", UsageRange(presetDays = 7, presetLabel = "自定义 10-01 ~ 10-07").label)
  }
}
