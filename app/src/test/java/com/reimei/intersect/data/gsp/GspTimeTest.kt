package com.reimei.intersect.data.gsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 时间格式:手写实现,所以每个边界都单独验(闰年、时区偏移、非法输入)。
 *
 * 这条链路一旦错了,`updatedAt` 全库都是坏的 —— 而版本管理和「按时间取最近地图」
 * 都会踩在这串文本上。
 */
class GspTimeTest {

  @Test
  fun `epoch 零点格式化为 UTC`() {
    assertEquals("1970-01-01T00:00:00Z", GspTime.isoOf(0L))
  }

  @Test
  fun `规范样例里的时间能被解析`() {
    assertEquals(1795305600000L, GspTime.parse("2026-11-22T00:00:00Z"))
    assertTrue(GspTime.isValid("2026-11-22T00:00:00Z"))
    assertTrue(GspTime.isValid("2026-11-22T00:00:00.123Z"))
    assertTrue(GspTime.isValid("2026-11-22T08:00:00+08:00"))
  }

  @Test
  fun `格式化再解析回同一个时刻`() {
    listOf(0L, 1_000L, 1_795_305_600_000L, 4_102_444_800_000L).forEach { millis ->
      assertEquals(millis, GspTime.parse(GspTime.isoOf(millis)))
    }
  }

  @Test
  fun `时区偏移等价于同一时刻的 Z 写法`() {
    assertEquals(
      GspTime.parse("2026-11-22T00:00:00Z"),
      GspTime.parse("2026-11-22T08:00:00+08:00"),
    )
  }

  @Test
  fun `非法时间返回 null`() {
    listOf(
      "",
      "  ",
      "2026-11-22",
      "2026/11/22T00:00:00Z",
      "2026-13-22T00:00:00Z",
      "2026-11-32T00:00:00Z",
      "2026-11-22T24:00:00Z",
      "1795305600000",
      "2026-11-22T00:00:00",
      null,
    ).forEach { raw ->
      assertNull("应当判为非法:'$raw'", GspTime.parse(raw))
      assertFalse(GspTime.isValid(raw))
    }
  }

  @Test
  fun `按真实日历校验月份天数`() {
    // 只查 day in 1..31 是不够的:2026-02-30 会被 Calendar 悄悄滚到 3 月,
    // 结果是「校验通过但落盘的时刻不是用户写的那个」
    listOf(
      "2026-02-30T00:00:00Z", // 2 月没有 30 号
      "2026-02-29T00:00:00Z", // 2026 不是闰年
      "2026-04-31T00:00:00Z", // 4 月只有 30 天
      "2100-02-29T00:00:00Z", // 世纪年规则:2100 不是闰年
    ).forEach { raw ->
      assertNull("应当判为非法:'$raw'", GspTime.parse(raw))
    }
    assertTrue("2024 是闰年,2 月 29 合法", GspTime.isValid("2024-02-29T00:00:00Z"))
    assertTrue(GspTime.isValid("2000-02-29T00:00:00Z"))
    assertTrue(GspTime.isValid("2026-04-30T00:00:00Z"))
  }

  @Test
  fun `固定时钟返回给定时间`() {
    assertEquals(GspFixtures.NOW, GspClock.fixed(GspFixtures.NOW).nowIso())
  }

  @Test
  fun `系统时钟给出的是可解析的当前时间`() {
    val now = GspClock.SYSTEM.nowIso()
    assertTrue(GspTime.isValid(now))
    val parsed = GspTime.parse(now)!!
    assertTrue("系统时钟应与真实时间接近", Math.abs(parsed - System.currentTimeMillis()) < 5_000)
  }
}
