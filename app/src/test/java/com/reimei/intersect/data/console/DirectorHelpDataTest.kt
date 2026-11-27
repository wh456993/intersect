package com.reimei.intersect.data.console

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 指令帮助表的数据测试。
 *
 * 这张表是**给人点的**入口:点一行就把 [CommandHelpItem.example] 填进输入框,用户按发送。
 * 所以这里测的不是排版,而是那条不变式 —— 每一条示例都必须真的是一条合法指令:
 * 一旦解析器改了语法而忘了改示例,界面上就会变成「点了却什么都没发生」,从界面本身很难发现。
 */
class DirectorHelpDataTest {

  /** 五种标记:时间 # / 地点 * / 物品 [ / 角色 @ / 变量 V(变量自身不是标记,但它是唯一的分支入口)。 */
  private val markers = setOf('#', '*', '[', '@', 'V')

  @Test
  fun `每一条示例都能被解析器解析`() {
    DirectorHelpData.items.forEach { item ->
      val parsed = DirectorConsole.parse(item.example)
      assertNotNull("「${item.command}」的示例 ${item.example} 解析不出来", parsed)
      // 解析出来的还得能拼成 System 通知,否则指令生效了却没回显
      assertTrue(
        "「${item.command}」的通知文案不对:${DirectorConsole.notice(parsed!!)}",
        DirectorConsole.notice(parsed).startsWith(DirectorConsole.NOTICE_PREFIX)
      )
    }
  }

  @Test
  fun `示例覆盖解析器支持的全部指令种类`() {
    val kinds = DirectorHelpData.items.mapNotNull { item ->
      DirectorConsole.parse(item.example)?.let { it::class }
    }.toSet()
    val expected = setOf(
      ConsoleCommand.AdvanceTime::class,
      ConsoleCommand.ChangeLocation::class,
      ConsoleCommand.ReferenceItem::class,
      ConsoleCommand.InvokeCharacter::class,
      ConsoleCommand.VarUpdate::class,
    )
    assertEquals("帮助表没有覆盖全部指令种类(少了或多了)", expected, kinds)
  }

  @Test
  fun `五种标记都在表里`() {
    val covered = DirectorHelpData.items
      .map { DirectorConsole.bracketBody(it.example) }
      .filterNotNull()
      .map { it.first() }
      .toSet()
    // filter 在 Iterable 上返回 List,这里转回 Set 再比:比的是「覆盖了哪些标记」,不是顺序
    assertEquals("标记覆盖不全", markers, covered.filter { it in markers }.toSet())
  }

  @Test
  fun `变量指令的两种单位都有示例`() {
    val units = DirectorHelpData.items.mapNotNull { item ->
      (DirectorConsole.parse(item.example) as? ConsoleCommand.VarUpdate)?.unit
    }.toSet()
    assertEquals("变量指令的单位覆盖不全", ConsoleCommand.VarUnit.values().toSet(), units)
  }

  @Test
  fun `语法模板与示例的标记一致`() {
    DirectorHelpData.items.forEach { item ->
      listOf("语法" to item.syntax, "示例" to item.example).forEach { (label, text) ->
        assertEquals("「${item.command}」的$label 不是一对尖括号:$text", 1, text.count { it == '<' })
        assertEquals("「${item.command}」的$label 不是一对尖括号:$text", 1, text.count { it == '>' })
        assertTrue("「${item.command}」的$label 不是尖括号开头:$text", text.startsWith("<"))
        assertTrue("「${item.command}」的$label 不是尖括号结尾:$text", text.endsWith(">"))
      }
      assertEquals(
        "「${item.command}」的语法与示例用了不同标记:${item.syntax} / ${item.example}",
        item.syntax[1],
        item.example[1]
      )
    }
  }

  @Test
  fun `字段都填了且指令名不重复`() {
    val names = DirectorHelpData.items.map { it.command }
    assertEquals("指令名有重复:$names", names.size, names.toSet().size)
    DirectorHelpData.items.forEach { item ->
      listOf(item.command, item.syntax, item.example, item.description).forEach { field ->
        assertTrue("「${item.command}」有空字段", field.isNotBlank())
      }
      // 填进输入框的内容就是示例原文:前后多一个空格都会让「点了却发不出去」难以解释
      assertEquals("「${item.command}」的示例带多余空白", item.example.trim(), item.example)
    }
  }

  @Test
  fun `按指令名能查到条目`() {
    assertEquals("<#30>", DirectorHelpData.find("时间推进")?.example)
    assertNull(DirectorHelpData.find("没有这条指令"))
  }
}
