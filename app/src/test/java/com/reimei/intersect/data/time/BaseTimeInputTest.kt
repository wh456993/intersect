package com.reimei.intersect.data.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 基准时间单行掩码输入(U2)的纯逻辑验收。
 *
 * 盯住四件事:1输入过滤;2掩码串怎么长出来;3掩码串拆回五个字段后校验/拼文本与原口径一致;
 * 4掩码串与原串之间的游标偏移(最容易算错、错了只表现成「光标跳一下」)。
 */
class BaseTimeInputTest {

  // ── 输入过滤 ──

  @Test
  fun `只留数字与前导正负号`() {
    assertEquals("200612181919", BaseTimeInput.sanitize("200612181919"))
    // 整段带分隔符的文本粘进来也一样:分隔符是显示层补的,不是输入的一部分
    assertEquals("200612181919", BaseTimeInput.sanitize("2006/12/18/19:19/"))
    assertEquals("-200601010000", BaseTimeInput.sanitize("-2006-01-01 00:00"))
    assertEquals("+030205060822", BaseTimeInput.sanitize("+0302/05/06 08:22"))
    // 正负号只认首位:中间出现的负号照旧当无意义字符丢掉
    assertEquals("20060101", BaseTimeInput.sanitize("2006-01-01"))
    assertEquals("", BaseTimeInput.sanitize("abc"))
    assertEquals("-", BaseTimeInput.sanitize("-"))
  }

  @Test
  fun `数字超过十二位就截断`() {
    assertEquals("123456789012", BaseTimeInput.sanitize("123456789012345678"))
    assertEquals(BaseTimeInput.MAX_DIGITS, BaseTimeInput.sanitize("9999999999999999").length)
  }

  // ── 掩码串 ──

  @Test
  fun `空输入就是占位串`() {
    assertEquals("XXXX/XX/XX/XX:XX/", BaseTimeInput.display(""))
    assertEquals(BaseTimeInput.PLACEHOLDER, BaseTimeInput.display(""))
  }

  @Test
  fun `十二位数字自动补斜杠与冒号`() {
    assertEquals("2006/12/18/19:19/", BaseTimeInput.display("200612181919"))
  }

  @Test
  fun `没填的位留着 X 占位`() {
    assertEquals("2006/XX/XX/XX:XX/", BaseTimeInput.display("2006"))
    assertEquals("2006/1X/XX/XX:XX/", BaseTimeInput.display("20061"))
    assertEquals("2006/12/18/19:19/", BaseTimeInput.display("200612181919"))
  }

  @Test
  fun `年份带正负号时掩码串前面多一位`() {
    assertEquals("-0200/05/06/08:22/", BaseTimeInput.display("-020005060822"))
    assertEquals("+0500/XX/XX/XX:XX/", BaseTimeInput.display("+0500"))
  }

  // ── 拆字段 ──

  @Test
  fun `掩码串拆回五个字段`() {
    assertEquals(
      BaseTimeInput.Fields("2006", "12", "18", "19", "19"),
      BaseTimeInput.fields("200612181919")
    )
    assertEquals(BaseTimeInput.Fields(year = "2006"), BaseTimeInput.fields("2006"))
    assertEquals(
      BaseTimeInput.Fields("-2006", "01", "01", "00", "00"),
      BaseTimeInput.fields("-200601010000")
    )
    assertEquals(
      BaseTimeInput.Fields("+0302", "05", "06", "08", "22"),
      BaseTimeInput.fields("+030205060822")
    )
  }

  @Test
  fun `没填满就交回原校验的话术`() {
    val half = BaseTimeInput.applyTo(BaseTimeForm(), "2006")
    assertEquals(BaseTimeForm.ERR_MONTH, half.validate())
    val signOnly = BaseTimeInput.applyTo(BaseTimeForm(), "-")
    assertEquals(BaseTimeForm.ERR_YEAR, signOnly.validate())
    val badDay = BaseTimeInput.applyTo(BaseTimeForm(), "202602310830")
    assertEquals(BaseTimeForm.ERR_DAY, badDay.validate())
  }

  @Test
  fun `模式与纪年名照原样带过去`() {
    val base = BaseTimeForm(mode = BaseTimeMode.FICTION, eraName = "第三纪")
    val form = BaseTimeInput.applyTo(base, "030205060822")
    assertEquals(BaseTimeMode.FICTION, form.mode)
    assertEquals("第三纪", form.eraName)
    assertNull(form.validate())
    assertEquals("第三纪 302.5.6 8:22", form.toText())
  }

  // ── 表单 → 原串(进来时的初值) ──

  @Test
  fun `进来的文本还原成掩码串再算回去是同一段文本`() {
    val samples = listOf(
      "2026.1.1 8:00",
      "第三纪 +302.5.6 8:22",
      "第三纪 500.5.6 8:22",
      "-200.5.6 8:22",
    )
    for (text in samples) {
      val initial = BaseTimeForm.ofText(text)
      val raw = BaseTimeInput.rawOf(initial)
      val form = BaseTimeInput.applyTo(initial, raw)
      assertNull("$text 还原后应仍通过校验", form.validate())
      assertEquals(text, form.toText())
    }
  }

  @Test
  fun `年份按四位左补零 其余按两位`() {
    val form = BaseTimeForm(
      mode = BaseTimeMode.FICTION,
      eraName = "第三纪",
      year = "+302",
      month = "5",
      day = "6",
      hour = "8",
      minute = "22",
    )
    assertEquals("+030205060822", BaseTimeInput.rawOf(form))
    assertEquals("+0302/05/06/08:22/", BaseTimeInput.display(BaseTimeInput.rawOf(form)))
  }

  @Test
  fun `年份读不成数字就没有初值`() {
    assertEquals("", BaseTimeInput.rawOf(BaseTimeForm(year = "abc")))
  }

  // ── 游标偏移 ──

  @Test
  fun `原串游标搬到掩码串`() {
    val raw = "200612181919"
    assertEquals(0, BaseTimeInput.rawToDisplay(raw, 0))
    // 打完「2006」:掩码串里也是第 4 位
    assertEquals(4, BaseTimeInput.rawToDisplay(raw, 4))
    // 打完「200612」:中间多了一个斜杠,游标要往后挪一位
    assertEquals(7, BaseTimeInput.rawToDisplay(raw, 6))
    // 十二位全填满:游标停在最后一个数字之后、末尾斜杠之前
    assertEquals(16, BaseTimeInput.rawToDisplay(raw, 12))
    // 越界不算崩,夹回去
    assertEquals(16, BaseTimeInput.rawToDisplay(raw, 99))
  }

  @Test
  fun `掩码串游标搬回原串`() {
    val raw = "200612181919"
    assertEquals(0, BaseTimeInput.displayToRaw(raw, 0))
    assertEquals(4, BaseTimeInput.displayToRaw(raw, 4))
    // 落在分隔符上(或分隔符之后)的游标归到它前面那个数字之后
    assertEquals(4, BaseTimeInput.displayToRaw(raw, 5))
    assertEquals(6, BaseTimeInput.displayToRaw(raw, 7))
    // 冒号之后的游标:前面已经有十位数字,归到原串的第 10 位
    assertEquals(10, BaseTimeInput.displayToRaw(raw, 14))
    assertEquals(12, BaseTimeInput.displayToRaw(raw, 16))
    assertEquals(12, BaseTimeInput.displayToRaw(raw, 17))
    assertEquals(12, BaseTimeInput.displayToRaw(raw, 999))
  }

  @Test
  fun `空串的游标映射是恒等零`() {
    assertEquals(0, BaseTimeInput.rawToDisplay("", 0))
    assertEquals(0, BaseTimeInput.displayToRaw("", 0))
    assertEquals(0, BaseTimeInput.displayToRaw("", 5))
  }

  @Test
  fun `带正负号的串也能来回映射`() {
    val raw = "+030205060822"
    assertEquals(1, BaseTimeInput.rawToDisplay(raw, 1))
    assertEquals(5, BaseTimeInput.rawToDisplay(raw, 5))
    assertEquals(5, BaseTimeInput.displayToRaw(raw, 6))
    assertTrue(BaseTimeInput.displayToRaw(raw, 18) == 13)
  }
}
