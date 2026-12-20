package com.reimei.intersect.data

import com.reimei.intersect.data.time.ClockState
import com.reimei.intersect.data.time.SceneCalendar
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P0 —— 角色代入的时间读剧情时钟账本([SceneTime.LedgerFictionClock])。
 *
 * 以前角色代入下 [SceneTime.DefaultFictionClock] 恒返回 null,请求体里看到的是手填的
 * [MetaInfo.time];现在传账本时钟就读账本,口径与角色信息页「基准时间」完全一致
 * (精确到分钟 + 带符号纪年)。账本为空时仍回落到手填值。
 */
class SceneLedgerClockTest {

  @Test
  fun `角色代入的时间读剧情时钟账本_带纪年与分钟`() {
    val state = ClockState(
      dateAnchor = 0,
      exactTime = 8 * 60 + 22,
      eraName = "第三纪",
      eraPlusSign = true,
    )
    val meta = MetaInfo(friendId = "f1", time = "手填的黄昏")
    val applied = SceneTime.applyTo(
      meta,
      RoleplayMode.AVATAR_BASED,
      fiction = SceneTime.LedgerFictionClock(state),
    )
    assertEquals("第三纪 +2026.1.1 8:22", applied.time)
    assertEquals(SceneCalendar.label(state), applied.time)
  }

  @Test
  fun `账本为空时回落到手填时间`() {
    val meta = MetaInfo(friendId = "f1", time = "黄昏")
    val applied = SceneTime.applyTo(
      meta,
      RoleplayMode.AVATAR_BASED,
      fiction = SceneTime.LedgerFictionClock(null),
    )
    assertEquals("黄昏", applied.time)
  }
}
