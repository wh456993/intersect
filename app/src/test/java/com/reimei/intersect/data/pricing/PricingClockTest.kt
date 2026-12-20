package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * 计价时区与时段匹配的单元测试([PricingClockAt] + [PricePeriod])。
 *
 * 时段价格的每一档都按「某个时区里的星期 + 当天分钟数」匹配 —— 时区含糊一次,高峰时段就整体
 * 错一小时,而且错得看不出来。这里钉住四件事:时区换算、非法 ID 不兜底、跨午夜、夏令时。
 */
class PricingClockTest {

  /** 某个时区里的「本地墙钟时刻」→ epoch 毫秒(测试里自己算,不依赖被测代码)。 */
  private fun localMs(zoneId: String, year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    GregorianCalendar(TimeZone.getTimeZone(zoneId), Locale.US).apply {
      clear()
      set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

  @Test
  fun `北京时间 - 本地时刻、星期与当天分钟数`() {
    // 2026-11-30 是周一
    val clock = PricingClockAt.of(localMs("Asia/Shanghai", 2026, 11, 30, 10, 15), "Asia/Shanghai")
    assertNotNull(clock)
    assertEquals("2026-11-30", clock!!.date)
    assertEquals(1, clock.weekday)
    assertEquals(10 * 60 + 15, clock.minuteOfDay)
    assertEquals("2026-11-30T10:15:00+08:00", clock.localTime)
    assertEquals(7, clock.previousWeekday)
  }

  @Test
  fun `同一时刻在不同时区得到不同的星期与分钟数`() {
    val instant = localMs("UTC", 2026, 11, 30, 1, 0) // UTC 周一 01:00
    val utc = PricingClockAt.of(instant, "UTC")!!
    val newYork = PricingClockAt.of(instant, "America/New_York")!! // 周日 20:00(EST)
    val shanghai = PricingClockAt.of(instant, "Asia/Shanghai")!! // 周一 09:00
    assertEquals(1, utc.weekday)
    assertEquals(7, newYork.weekday)
    assertEquals(20 * 60, newYork.minuteOfDay)
    assertEquals(1, shanghai.weekday)
    assertEquals(9 * 60, shanghai.minuteOfDay)
  }

  @Test
  fun `非法 IANA ID 不兜底成 GMT`() {
    assertFalse(PricingClockAt.isValidZone("Asia/Shangai"))
    assertFalse(PricingClockAt.isValidZone(""))
    assertNull(PricingClockAt.of(0L, "Asia/Shangai"))
    assertTrue(PricingClockAt.isValidZone("Asia/Shanghai"))
  }

  @Test
  fun `跨午夜时段 - 覆盖当天深夜与次日凌晨`() {
    // 22:00-06:00,只在周一「开始」:覆盖周一 22:00-24:00 与周二 00:00-06:00
    val period = PricePeriod(
      id = "night",
      label = "夜间",
      days = setOf(1),
      startMinute = 22 * 60,
      endMinute = 6 * 60,
      rate = PriceRate(one, one, one, one),
    )
    assertTrue(period.wrapsMidnight)
    // 周一 23:00(当天命中)
    assertTrue(period.covers(1, 23 * 60, previousDay = 7))
    // 周二 02:00(靠「前一天是周一」命中)
    assertTrue(period.covers(2, 2 * 60, previousDay = 1))
    // 周二 23:00(周二不在 days 里,且前一天不是周一)
    assertFalse(period.covers(2, 23 * 60, previousDay = 1))
    // 周一 02:00(前一天是周日,不命中)
    assertFalse(period.covers(1, 2 * 60, previousDay = 7))
    // 结束时刻是半开区间:06:00 不算
    assertFalse(period.covers(2, 6 * 60, previousDay = 1))
    assertTrue(period.covers(2, 6 * 60 - 1, previousDay = 1))
  }

  @Test
  fun `整天时段用 00-24,不用 00-00`() {
    val period = PricePeriod("all", "全天", emptySet(), 0, 1440, PriceRate(one, one, one, one))
    assertFalse(period.wrapsMidnight)
    (0 until 1440 step 97).forEach { minute ->
      assertTrue("第 $minute 分钟应被覆盖", period.covers(3, minute, previousDay = 2))
    }
  }

  @Test
  fun `HH mm 解析 - 24 点只允许作为结束时间`() {
    assertEquals(9 * 60, PricePeriod.parseMinute("09:00", allowEndOfDay = false))
    assertEquals(18 * 60 + 30, PricePeriod.parseMinute("18:30", allowEndOfDay = false))
    assertEquals(1440, PricePeriod.parseMinute("24:00", allowEndOfDay = true))
    assertNull(PricePeriod.parseMinute("24:00", allowEndOfDay = false))
    assertNull(PricePeriod.parseMinute("25:00", allowEndOfDay = false))
    assertNull(PricePeriod.parseMinute("09:70", allowEndOfDay = false))
    assertNull(PricePeriod.parseMinute("", allowEndOfDay = false))
    assertEquals("24:00", PricePeriod.minuteText(1440))
  }

  @Test
  fun `夏令时边界 - 纽约切换日按真实偏移换算,差一小时能被看出来`() {
    // 2026-03-08 美东进入夏令时:02:00 EST → 03:00 EDT,当地 02:xx 不存在
    val beforeSwitch = localMs("UTC", 2026, 3, 8, 6, 59) // 纽约 01:59 EST(-05:00)
    val afterSwitch = localMs("UTC", 2026, 3, 8, 7, 0) // 纽约 03:00 EDT(-04:00)
    val before = PricingClockAt.of(beforeSwitch, "America/New_York")!!
    val after = PricingClockAt.of(afterSwitch, "America/New_York")!!
    assertEquals(1 * 60 + 59, before.minuteOfDay)
    assertEquals(3 * 60, after.minuteOfDay)
    assertTrue(before.localTime.endsWith("-05:00"))
    assertTrue(after.localTime.endsWith("-04:00"))
    // 两者相隔 1 分钟真实时间,但本地墙钟差了 61 分钟 —— 这正是不能用「+固定偏移」的理由
    assertEquals(1L, (afterSwitch - beforeSwitch) / 60_000)
    assertEquals(61, after.minuteOfDay - before.minuteOfDay)
  }

  @Test
  fun `startOfDay - 生效日期换算成本地零点`() {
    val start = PricingClockAt.startOfDay("2026-11-01", "Asia/Shanghai")
    assertNotNull(start)
    val clock = PricingClockAt.of(start!!, "Asia/Shanghai")!!
    assertEquals("2026-11-01", clock.date)
    assertEquals(0, clock.minuteOfDay)
    assertNull(PricingClockAt.startOfDay("2026-13-01", "Asia/Shanghai"))
    assertNull(PricingClockAt.startOfDay("2026-11-01", "Asia/Nowhere"))
  }

  private val one = java.math.BigDecimal.ONE
}
