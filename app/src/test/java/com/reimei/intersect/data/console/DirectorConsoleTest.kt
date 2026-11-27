package com.reimei.intersect.data.console

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 3.1 验收 —— 五条语法各解析成对应的语义单元,非法输入(括号不匹配 / 指令空置 /
 * 数量不合法)一律 null。
 */
class DirectorConsoleTest {

  @Test
  fun `快进时间认分钟小时与天`() {
    assertEquals(30, (DirectorConsole.parse("快进时间 <#30>") as ConsoleCommand.AdvanceTime).minutes)
    assertEquals(120, (DirectorConsole.parse("<#2小时>") as ConsoleCommand.AdvanceTime).minutes)
    assertEquals(1440, (DirectorConsole.parse("<#1天>") as ConsoleCommand.AdvanceTime).minutes)
    assertEquals(45, (DirectorConsole.parse("<#45分>") as ConsoleCommand.AdvanceTime).minutes)
  }

  @Test
  fun `时间量不合法一律 null`() {
    assertNull(DirectorConsole.parse("<#0>"))
    assertNull(DirectorConsole.parse("<#-5>"))
    assertNull(DirectorConsole.parse("<#99999>"))
    assertNull(DirectorConsole.parse("<#很久以后>"))
  }

  @Test
  fun `引用物品`() {
    val command = DirectorConsole.parse("引用物品 <[手电筒]>") as ConsoleCommand.ReferenceItem
    assertEquals("手电筒", command.name)
    assertNull(DirectorConsole.parse("<[]>"))
  }

  @Test
  fun `修改地点`() {
    val command = DirectorConsole.parse("修改地点:<*废弃医院>") as ConsoleCommand.ChangeLocation
    assertEquals("废弃医院", command.name)
    assertNull(DirectorConsole.parse("<*>"))
  }

  @Test
  fun `手动调用角色吃掉前导逗号`() {
    val command = DirectorConsole.parse("手动调用角色: <@, 林医生>") as ConsoleCommand.InvokeCharacter
    assertEquals("林医生", command.name)
    assertNull(DirectorConsole.parse("<@,>"))
  }

  @Test
  fun `变量计算的两种形态`() {
    val number = DirectorConsole.parse("<VN+数值=3>") as ConsoleCommand.VarUpdate
    assertEquals("VN", number.name)
    assertEquals(ConsoleCommand.VarUnit.NUMBER, number.unit)
    assertEquals("3", number.value)

    val time = DirectorConsole.parse("<饱食度+时间=2个面包>") as ConsoleCommand.VarUpdate
    assertEquals("饱食度", time.name)
    assertEquals(ConsoleCommand.VarUnit.TIME, time.unit)
    assertEquals("面包", time.item)
  }

  @Test
  fun `括号不匹配与空指令一律 null`() {
    assertNull(DirectorConsole.parse(null))
    assertNull(DirectorConsole.parse("   "))
    assertNull(DirectorConsole.parse("<#30"))
    assertNull(DirectorConsole.parse("#30>"))
    assertNull(DirectorConsole.parse("<a><b>"))
    assertNull(DirectorConsole.parse("<>"))
    assertNull(DirectorConsole.parse("<xyz>"))
    assertNull(DirectorConsole.parse("<VN+其它=3>"))
  }

  @Test
  fun `指令回显套上导演模式前缀`() {
    val command = DirectorConsole.parse("<*废弃医院>")!!
    assertEquals("[导演模式:地点变更为废弃医院]", DirectorConsole.notice(command))
    assertTrue(DirectorConsole.notice(command).endsWith("]"))
  }
}
