package com.reimei.intersect.data.memory

import com.reimei.intersect.data.console.ConsoleCommand
import com.reimei.intersect.data.console.DirectorConsole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 4.2 的**编排层纯函数**验收 —— 钉住「第几轮该拦」这条边界。
 *
 * 这条边界曾经把整个阻塞总结做成死代码:send() 用「已完成 + 1」判到期,而
 * `isBlockingDue` 内部又用「已完成」判了一次,19 轮时两边都得到 false,请求一次都发不出去。
 * 现在到期判定只剩 [MemoryPipeline.isBlockingRound] 一处,四个边界在这里钉死。
 */
class BlockingRoundTest {

  @Test
  fun `只有即将发出的那一轮是 20 的倍数才拦`() {
    // 已完成 18 轮 → 这条是第 19 轮:不拦
    assertFalse(MemoryPipeline.isBlockingRound(18))
    // 已完成 19 轮 → 这条是第 20 轮:拦
    assertTrue(MemoryPipeline.isBlockingRound(19))
    // 已完成 20 轮 → 这条是第 21 轮:不拦
    assertFalse(MemoryPipeline.isBlockingRound(20))
    // 已完成 39 轮 → 这条是第 40 轮:拦
    assertTrue(MemoryPipeline.isBlockingRound(39))
    // 第一轮不拦(轮数 0 不是 20 的倍数)
    assertFalse(MemoryPipeline.isBlockingRound(0))
  }

  @Test
  fun `总结状态机的三态与阻塞语义`() {
    assertFalse(SummaryState.Idle.isBlocking)
    assertTrue(SummaryState.Loading.isBlocking)
    assertFalse(SummaryState.Error("x").isBlocking)
    assertEquals("x", SummaryState.Error("x").message)
  }

  @Test
  fun `变量计算的回显不重复量词`() {
    val time = DirectorConsole.parse("<饱食度+时间=2个面包>")!!
    assertEquals("变量 饱食度 记录 2个面包", time.describe())
    val number = DirectorConsole.parse("<生命+数值=3>")!!
    assertEquals("变量 生命 增加 3", number.describe())
    assertTrue(time is ConsoleCommand.VarUpdate)
  }

  @Test
  fun `变量名首字符不能是数字`() {
    assertEquals(null, DirectorConsole.parse("<3+数值=1>"))
    assertTrue(DirectorConsole.parse("<hp+数值=1>") is ConsoleCommand.VarUpdate)
  }
}
