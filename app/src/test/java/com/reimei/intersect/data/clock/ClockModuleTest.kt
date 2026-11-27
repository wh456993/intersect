package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.SceneCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 1.1–1.4 验收 —— 钉住四件事:
 *
 * 1. 四种格式化各是各的形态,且 `formatForModel` **不含阿拉伯数字**;
 * 2. 时钟暂停后不随物理时间走,恢复时**剔除后台流逝的时间差**;
 * 3. 回退只在「当前时刻比最后一条消息晚 >= 5 分钟」时产生事件;
 * 4. 节流门控 6 分钟(0.1h)才放行一次。
 */
class ClockModuleTest {

  /** 2026-05-06 08:22:31 的毫秒(UTC 整数换算,与 TimeMath 同一口径)。 */
  private fun sampleMillis(hour: Int = 8, minute: Int = 22, second: Int = 31): Long =
    SceneCalendar.daysFromCivil(2026, 5, 6).toLong() * TimeMath.MILLIS_PER_DAY +
      (hour * 60L + minute) * TimeMath.MILLIS_PER_MINUTE +
      second * TimeMath.MILLIS_PER_SECOND

  @Test
  fun `界面显式带时段词`() {
    val state = TimeState.of(sampleMillis())
    assertEquals("8时22分 (上午)", TimeFormatter.formatUiExplicit(state))
  }

  @Test
  fun `界面隐式只有时刻`() {
    val state = TimeState.of(sampleMillis())
    assertEquals("8时22分", TimeFormatter.formatUiImplicit(state))
  }

  @Test
  fun `注入模型用中文数字且不带阿拉伯数字`() {
    val text = TimeFormatter.formatForModel(TimeState.of(sampleMillis()))
    assertEquals("五月六日 星期三 [上午]", text)
    assertFalse(TimeFormatter.hasArabicDigit(text))
  }

  @Test
  fun `系统底层格式带历法`() {
    val state = TimeState.of(sampleMillis(), eraName = "第三纪")
    assertEquals("第三纪 2026年,5月,6日,8时22分31秒", TimeFormatter.formatSystemRaw(state))
    // 没有纪年时只有年份
    assertEquals(
      "2026年,5月,6日,8时22分31秒",
      TimeFormatter.formatSystemRaw(TimeState.of(sampleMillis()))
    )
  }

  @Test
  fun `时段映射表缺项时回落到默认名词`() {
    val state = TimeState.of(sampleMillis()).copy(
      timePeriodMap = mapOf(com.reimei.intersect.data.time.Period.MORNING to "早上")
    )
    assertEquals("早上", state.periodWord)
  }

  @Test
  fun `暂停后物理时间照样走但虚拟时间不动`() {
    var now = 1_000L
    val authority = ClockAuthority(systemClock = { now })
    assertEquals(1_000L, authority.currentTimeMillis())

    now += TimeMath.MILLIS_PER_MINUTE
    assertEquals(61_000L, authority.currentTimeMillis())

    authority.pause()
    assertTrue(authority.isPaused)
    now += TimeMath.MILLIS_PER_HOUR
    assertEquals(61_000L, authority.currentTimeMillis())
  }

  @Test
  fun `恢复时剔除后台流逝的时间差`() {
    var now = 1_000L
    val authority = ClockAuthority(systemClock = { now })
    now += 60_000L
    authority.pause()
    now += 2 * TimeMath.MILLIS_PER_HOUR
    authority.resume()
    assertFalse(authority.isPaused)
    // 后台的两小时被整段剔除:恢复后仍是暂停时的那一刻
    assertEquals(61_000L, authority.currentTimeMillis())
    now += 5_000L
    assertEquals(66_000L, authority.currentTimeMillis())
  }

  @Test
  fun `暂停中推进是空操作运行中推进按分钟`() {
    var now = 0L
    val authority = ClockAuthority(systemClock = { now })
    authority.advance(30)
    assertEquals(30 * TimeMath.MILLIS_PER_MINUTE, authority.currentTimeMillis())
    authority.pause()
    authority.advance(60)
    assertEquals(30 * TimeMath.MILLIS_PER_MINUTE, authority.currentTimeMillis())
  }

  @Test
  fun `回退覆写把虚拟时间强制改成目标时刻`() {
    var now = 0L
    val authority = ClockAuthority(systemClock = { now })
    authority.setTime(12_345L)
    assertEquals(12_345L, authority.currentTimeMillis())
    now += 1_000L
    assertEquals(13_345L, authority.currentTimeMillis())
    assertEquals(12_345L, authority.snapshot().lastInteractionTime)
  }

  @Test
  fun `快照带着暂停与气象字段`() {
    val state = ClockAuthority(systemClock = { 0L }).run {
      setWeather("阴雨")
      setEra("第三纪")
      pause()
    }
    assertTrue(state.isPaused)
    assertEquals("阴雨", state.weather)
    assertEquals("第三纪", state.eraName)
  }

  @Test
  fun `回退只在差值达到阈值时触发`() {
    val last = 1_000_000L
    assertNull(RollbackEvaluator.evaluate(last + 4 * TimeMath.MILLIS_PER_MINUTE, last))
    val event = RollbackEvaluator.evaluate(last + 5 * TimeMath.MILLIS_PER_MINUTE, last)
    assertNotNull(event)
    assertEquals(5L, event!!.diffMinutes)
    assertEquals(last, RollbackEvaluator.rollbackTarget(event))
  }

  @Test
  fun `回退的边界情况一律不触发`() {
    assertNull(RollbackEvaluator.evaluate(10_000L, 0L))
    assertNull(RollbackEvaluator.evaluate(1_000L, 5_000L))
    assertNull(RollbackEvaluator.evaluate(5_000L, 5_000L))
  }

  @Test
  fun `节流门控六分钟才放行一次`() {
    val last = 1_000_000L
    assertTrue(RefreshGate.canRefresh(last + TimeMath.MILLIS_PER_MINUTE, 0L))
    assertFalse(RefreshGate.canRefresh(last + 5 * TimeMath.MILLIS_PER_MINUTE, last))
    assertTrue(RefreshGate.canRefresh(last + 6 * TimeMath.MILLIS_PER_MINUTE, last))
    assertEquals(2L, RefreshGate.elapsedIntervals(last + 13 * TimeMath.MILLIS_PER_MINUTE, last))
  }
}
