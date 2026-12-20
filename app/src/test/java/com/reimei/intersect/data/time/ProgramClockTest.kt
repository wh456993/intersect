package com.reimei.intersect.data.time

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P0 —— 「按现实时间速率计时」的现实时间累加器(纯函数部分)。
 *
 * 只验 [ProgramClock.elapsed]:整分钟才算推进、不足一分钟的余量留到下次、回拨不产生负推进。
 * 真正写账本的部分走 [com.reimei.intersect.data.clock.UnifiedTimeAuthority],在
 * `UnifiedTimeAuthorityTest` 里测。
 */
class ProgramClockTest {

  @Test
  fun `整分钟才算推进_不足一分钟的余量留到下次`() {
    val base = 1_000_000L
    val first = ProgramClock.elapsed(base, base + 90_000L)
    assertEquals(1, first.minutes)
    // 30 秒余量不丢:下次基准是「上次基准 + 走掉的整分钟」,不是 now
    assertEquals(base + 60_000L, first.nextBase)

    // 再过 30 秒:凑满第二个整分钟
    val second = ProgramClock.elapsed(first.nextBase, base + 120_000L)
    assertEquals(1, second.minutes)
    assertEquals(base + 120_000L, second.nextBase)
  }

  @Test
  fun `时钟回拨不产生负推进`() {
    val base = 2_000_000L
    val elapsed = ProgramClock.elapsed(base, base - 50_000L)
    assertEquals(0, elapsed.minutes)
    assertEquals(base, elapsed.nextBase)
  }

  @Test
  fun `一小时正好是六十个现实分钟`() {
    assertEquals(60, ProgramClock.elapsed(0L, 60L * 60_000L).minutes)
  }
}
