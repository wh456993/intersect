package com.reimei.intersect.data.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 日志规则的契约:**哪个通道放行、保留期怎么算、详细日志什么时候自动关**。
 *
 * 这三件事决定了「日志里能出现什么」,不能靠界面状态去推,必须有测试钉住。
 */
class LogRulesTest {

  private val HOUR = 60L * 60L * 1000L
  private val DAY = 24L * HOUR

  @Test
  fun `常规通道只看常规开关`() {
    val off = LogGate(regularEnabled = false, debugEnabled = true)
    assertFalse(LogRules.allows(off, LogLevel.INFO))
    assertFalse(LogRules.allows(off, LogLevel.WARN))
    assertFalse(LogRules.allows(off, LogLevel.ERROR))
    // 常规开关不影响详细通道
    assertTrue(LogRules.allows(off, LogLevel.DEBUG))

    val on = LogGate(regularEnabled = true, debugEnabled = false)
    assertTrue(LogRules.allows(on, LogLevel.INFO))
    // 详细通道关着时 DEBUG / TRACE 一行都不写
    assertFalse(LogRules.allows(on, LogLevel.DEBUG))
    assertFalse(LogRules.allows(on, LogLevel.TRACE))
  }

  @Test
  fun `级别门限选 DEBUG 时 TRACE 被挡掉`() {
    val gate = LogGate(regularEnabled = true, debugEnabled = true, debugLevel = "DEBUG")
    assertTrue(LogRules.allows(gate, LogLevel.DEBUG))
    assertFalse(LogRules.allows(gate, LogLevel.TRACE))

    val trace = gate.copy(debugLevel = "TRACE")
    assertTrue(LogRules.allows(trace, LogLevel.DEBUG))
    assertTrue(LogRules.allows(trace, LogLevel.TRACE))
  }

  @Test
  fun `级别写法不认识时按最严的 DEBUG 处理`() {
    val gate = LogGate(regularEnabled = true, debugEnabled = true, debugLevel = "verbose")
    assertEquals(LogLevel.DEBUG, LogRules.levelOf(gate.debugLevel))
    assertFalse(LogRules.allows(gate, LogLevel.TRACE))
  }

  @Test
  fun `保留期 7 天与 30 天各自算出截断点 永不清理返回 null`() {
    val now = 1_700_000_000_000L
    assertEquals(now - 7 * DAY, LogRules.cutoffMillis(now, LogRules.RETENTION_7D))
    assertEquals(now - 30 * DAY, LogRules.cutoffMillis(now, LogRules.RETENTION_30D))
    assertNull(LogRules.cutoffMillis(now, LogRules.RETENTION_NEVER))
  }

  @Test
  fun `保留期判定 过期的行被丢 解析不出的行留着`() {
    val now = 1_700_000_000_000L
    val cutoff = LogRules.cutoffMillis(now, LogRules.RETENTION_7D)!!
    assertFalse(LogRules.keep(now - 8 * DAY, cutoff))
    assertTrue(LogRules.keep(now - 1 * DAY, cutoff))
    // 续行 / 坏行(时间戳为 0)不当成过期:读不懂不等于该删
    assertTrue(LogRules.keep(0L, cutoff))
    // 永不清理时一切照留
    assertTrue(LogRules.keep(now - 400 * DAY, null))
  }

  @Test
  fun `行首时间戳能写能读`() {
    val millis = 1_700_000_123_456L
    val stamp = LogRules.formatStamp(millis)
    assertEquals(23, stamp.length)
    assertEquals(millis, LogRules.parseStamp("$stamp INFO 网络 ok"))
    assertEquals(0L, LogRules.parseStamp("INFO 网络 ok"))
  }

  @Test
  fun `详细日志按小时自动关闭 0 小时表示不自动关`() {
    val now = 1_700_000_000_000L
    val enabledAt = now - 3 * HOUR
    assertTrue(LogRules.autoCloseDue(enabledAt, now, LogRules.AUTO_CLOSE_2H))
    assertFalse(LogRules.autoCloseDue(enabledAt, now, LogRules.AUTO_CLOSE_8H))
    assertFalse(LogRules.autoCloseDue(enabledAt, now, LogRules.AUTO_CLOSE_NEVER))
    // 从没开过(时间戳 0)时不该被判成过期
    assertFalse(LogRules.autoCloseDue(0L, now, LogRules.AUTO_CLOSE_2H))
  }

  @Test
  fun `通道归属 级别名决定写哪个文件`() {
    assertEquals(true, LogLevel.DEBUG.debugChannel)
    assertEquals(true, LogLevel.TRACE.debugChannel)
    assertEquals(false, LogLevel.INFO.debugChannel)
    assertEquals(false, LogLevel.WARN.debugChannel)
    assertEquals(false, LogLevel.ERROR.debugChannel)
    assertEquals(LogLevel.WARN, LogLevel.of("warn"))
    assertNull(LogLevel.of("nope"))
  }
}
