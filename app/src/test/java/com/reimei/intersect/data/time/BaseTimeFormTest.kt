package com.reimei.intersect.data.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 附录 A —— 时间管理器分字段输入的纯逻辑验收。
 *
 * 钉住四件事:
 * 1. **双模式**:纪年名为空 = 现实(公元纪年),有纪年名 = 架空;现实模式下纪年名不生效;
 * 2. **纪年名规则**:最多 10 个字、不含数字、不含「公元前 / 公元后」;解析层与界面层同一套;
 * 3. **带符号年份**:`-200` = 该纪年之前,`+500` 与 `500` 都认(解析与展示双向);
 * 4. **拼出的文本必须回到同源解析器**:`toText()` 的结果能被 [BaseTime.parse] 读回同一状态。
 */
class BaseTimeFormTest {

  @Test
  fun `出厂基准展开成现实模式的五个字段 并能原样拼回去`() {
    val form = BaseTimeForm.of(BaseTime.DEFAULT)
    assertEquals(BaseTimeMode.REAL, form.mode)
    assertEquals("", form.eraName)
    assertEquals("2026", form.year)
    assertEquals("1", form.month)
    assertEquals("1", form.day)
    assertEquals("8", form.hour)
    assertEquals("0", form.minute)
    assertNull(form.validate())
    assertEquals("2026.1.1 8:00", form.toText())
  }

  @Test
  fun `架空的纪年名与正号往返相等`() {
    val form = BaseTimeForm(
      mode = BaseTimeMode.FICTION, eraName = "第三纪",
      year = "+302", month = "5", day = "6", hour = "8", minute = "22"
    )
    assertNull(form.validate())
    assertEquals("第三纪 +302.5.6 8:22", form.toText())
    assertEquals(form, BaseTimeForm.ofText("第三纪 +302.5.6 8:22"))
  }

  @Test
  fun `正数年份带不带加号都认 且落到同一个日期`() {
    val withPlus = BaseTimeForm(
      mode = BaseTimeMode.FICTION, eraName = "第三纪",
      year = "+500", month = "5", day = "6", hour = "8", minute = "22"
    )
    val plain = withPlus.copy(year = "500")
    assertEquals("第三纪 +500.5.6 8:22", withPlus.toText())
    assertEquals("第三纪 500.5.6 8:22", plain.toText())
    assertEquals(
      requireNotNull(SceneCalendar.parse("500.5.6 8:22")).dateAnchor,
      requireNotNull(SceneCalendar.parse(withPlus.toText())).dateAnchor,
    )
    assertEquals(500, BaseTimeForm.parseYear("500")?.value)
    assertEquals(500, BaseTimeForm.parseYear("+500")?.value)
  }

  @Test
  fun `负年份就是该纪年之前 不再叠符号`() {
    val form = BaseTimeForm(
      mode = BaseTimeMode.REAL, year = "-200", month = "5", day = "6", hour = "8", minute = "22"
    )
    assertEquals("-200.5.6 8:22", form.toText())
    assertEquals(-200, BaseTimeForm.parseYear("-200")?.value)
    // 全角正负号也认
    assertEquals(-200, BaseTimeForm.parseYear("-200")?.value)
    assertEquals(500, BaseTimeForm.parseYear("+500")?.value)
  }

  @Test
  fun `纪年名规则 字数上限与禁止前后关系词`() {
    val ok = BaseTimeForm(
      mode = BaseTimeMode.FICTION, eraName = "纪".repeat(SceneConfig.ERA_NAME_MAX_CHARS),
      year = "302", month = "5", day = "6", hour = "8", minute = "22"
    )
    assertNull(ok.validate())
    assertEquals(10, SceneConfig.ERA_NAME_MAX_CHARS)
    assertEquals(
      BaseTimeForm.ERR_ERA_LONG,
      ok.copy(eraName = "纪".repeat(SceneConfig.ERA_NAME_MAX_CHARS + 1)).validate()
    )
    assertEquals(BaseTimeForm.ERR_ERA_DIGIT, ok.copy(eraName = "第3纪").validate())
    assertEquals(BaseTimeForm.ERR_ERA_ORDER, ok.copy(eraName = "公元前").validate())
    assertEquals(BaseTimeForm.ERR_ERA_ORDER, ok.copy(eraName = "罗历公元后").validate())
    assertEquals(BaseTimeForm.ERR_ERA_EMPTY, ok.copy(eraName = "  ").validate())
    // 解析层是**祖父条款**:旧的这类纪年名仍能读回来(否则老角色的时间会掉回出厂基准)
    assertEquals("公元前", requireNotNull(SceneCalendar.parse("公元前 302.5.6 8:22")).eraName)
    assertEquals(
      "罗历公元后",
      requireNotNull(SceneCalendar.parse("罗历公元后 302.5.6 8:22")).eraName
    )
    // 「公元」本身不算前后关系词(旧数据里的「公元 2026.5.6 0:05」照常认)
    assertEquals("公元", requireNotNull(SceneCalendar.parse("公元 2026.5.6 0:05")).eraName)
  }

  @Test
  fun `字段越界与不存在的日期`() {
    val base = BaseTimeForm(
      mode = BaseTimeMode.REAL, year = "2026", month = "2", day = "29", hour = "8", minute = "0"
    )
    assertEquals(BaseTimeForm.ERR_DAY, base.validate())              // 2026 不是闰年
    assertNull(base.copy(day = "28").validate())
    assertNull(base.copy(year = "2024", day = "29").validate())     // 闰年可以
    assertEquals(BaseTimeForm.ERR_MONTH, base.copy(month = "13").validate())
    assertEquals(BaseTimeForm.ERR_HOUR, base.copy(day = "1", hour = "24", minute = "1").validate())
    assertNull(base.copy(day = "1", hour = "24", minute = "0").validate())  // 24:00 归到次日
    assertEquals("2026.2.2 0:00", base.copy(day = "1", hour = "24", minute = "0").toText())
    assertEquals(BaseTimeForm.ERR_MINUTE, base.copy(day = "1", minute = "60").validate())
    assertEquals(BaseTimeForm.ERR_YEAR, base.copy(year = "99999").validate())
    assertEquals(BaseTimeForm.ERR_YEAR, base.copy(year = "abc").validate())
    assertEquals(BaseTimeForm.ERR_YEAR, base.copy(year = "").validate())
    assertNull(BaseTimeForm.parseYear("+"))
    assertNull(BaseTimeForm.parseYear("-"))
  }

  @Test
  fun `现实模式忽略纪年名 空白与看不懂的文本按出厂基准展开`() {
    val form = BaseTimeForm(
      mode = BaseTimeMode.REAL, eraName = "第三纪",
      year = "2026", month = "1", day = "1", hour = "8", minute = "0"
    )
    assertNull(form.validate())
    assertEquals("2026.1.1 8:00", form.toText())
    assertEquals(BaseTimeForm.of(BaseTime.DEFAULT), BaseTimeForm.ofText("  "))
    assertEquals(BaseTimeForm.of(BaseTime.DEFAULT), BaseTimeForm.ofText("看不懂的时间"))
    assertEquals(BaseTimeMode.FICTION, BaseTimeForm.ofText("第三纪 +302.5.6 8:22").mode)
  }

  @Test
  fun `旧角色超长或带前后关系词的纪年名 祖父条款下仍能保存与读回`() {
    val legacy = "纪".repeat(SceneConfig.ERA_NAME_LEGACY_MAX_CHARS)   // 旧规则允许的 12 个字
    assertEquals(12, SceneConfig.ERA_NAME_LEGACY_MAX_CHARS)
    val form = BaseTimeForm(
      mode = BaseTimeMode.FICTION, eraName = legacy,
      year = "302", month = "5", day = "6", hour = "8", minute = "22"
    )
    // 按新规则这是超长的
    assertEquals(BaseTimeForm.ERR_ERA_LONG, form.validate())
    // 旧名字原样保留时放行,拼出的文本能原样读回同一年代
    assertNull(form.validate(legacy))
    val saved = requireNotNull(form.toText(legacy))
    assertEquals(legacy, saved.substringBefore(" "))
    assertEquals(form, BaseTimeForm.ofText(saved))
    // 换成另一种超长名字就不再豁免
    assertEquals(BaseTimeForm.ERR_ERA_LONG, form.copy(eraName = "新$legacy").validate(legacy))
    // 带「公元前」的旧名字同理
    val ordered = form.copy(eraName = "公元前罗历")
    assertEquals(BaseTimeForm.ERR_ERA_ORDER, ordered.validate())
    assertNull(ordered.validate("公元前罗历"))
    assertEquals(ordered, BaseTimeForm.ofText(ordered.toText("公元前罗历")))
    // 超过旧上限(真的读不回来)的一律拒
    assertNull(SceneCalendar.parse("纪".repeat(SceneConfig.ERA_NAME_LEGACY_MAX_CHARS + 1) + "302.5.6 8:22"))
  }

  @Test
  fun `表单拼出的文本能被 BaseTime 解析回同一状态`() {
    val form = BaseTimeForm(
      mode = BaseTimeMode.FICTION, eraName = "罗历",
      year = "-302", month = "5", day = "6", hour = "8", minute = "22"
    )
    val state = requireNotNull(BaseTime.parse(form.toText()))
    assertEquals("罗历", state.eraName)
    assertEquals(8 * 60 + 22, state.exactTime)
    assertEquals(form, BaseTimeForm.of(state))
  }
}
