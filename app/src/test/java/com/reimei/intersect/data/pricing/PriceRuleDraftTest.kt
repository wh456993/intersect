package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 价格草稿层([RuleDraftCodec] / [PriceDates] / [PriceText])的单元测试。
 *
 * 这一层的意义:界面输入框里永远是文本,用户还会打出 `2.` / `25:00` / `2026-02-30` 这种半成品。
 * 文本 → 规则的转换必须是可单测的纯函数,否则「负价能不能存」「22:00-06:00 算不算跨午夜」
 * 只能靠肉眼点界面验证。
 */
class PriceRuleDraftTest {

  /** 一档合法单价:时段 / 节假日的草稿里必须带上它,否则报的会是「输入价不能为空」。 */
  private val goodRate = RateDraft(input = "2", output = "8")

  private fun period(
    id: String = "",
    label: String = "",
    days: Set<Int> = emptySet(),
    start: String = "09:00",
    end: String = "18:00",
  ) = PeriodDraft(id = id, label = label, days = days, start = start, end = end, rate = goodRate)

  /* -------------------- 金额 -------------------- */

  @Test
  fun `金额按十进制解析 不经浮点`() {
    val parsed = RuleDraftCodec.parseRate(
      RateDraft(input = "0.003", cacheHit = "", cacheMiss = "", output = "0.06", currency = "usd", unitTokens = "1000000")
    )
    assertNotNull(parsed.rateOrNull)
    val rate = parsed.rateOrNull!!
    assertEquals(BigDecimal("0.003"), rate.input)
    assertEquals(BigDecimal("0.06"), rate.output)
    assertEquals("USD", rate.currency)
    assertEquals(1_000_000L, rate.unitTokens)
  }

  @Test
  fun `缓存命中与未命中留空时沿用输入价`() {
    val rate = RuleDraftCodec.parseRate(
      RateDraft(input = "2", cacheHit = "", cacheMiss = "", output = "8")
    ).rateOrNull!!
    assertEquals(BigDecimal("2"), rate.cacheHit)
    assertEquals(BigDecimal("2"), rate.cacheMiss)
  }

  @Test
  fun `负价与非法数字被拒绝 而不是静默当 0`() {
    val negative = RuleDraftCodec.parseRate(RateDraft(input = "-1", output = "8"))
    assertNull(negative.rateOrNull)
    assertTrue(negative.problems.any { it.contains("不能是负数") })

    val garbage = RuleDraftCodec.parseRate(RateDraft(input = "两个点", output = "8"))
    assertNull("非法文本不能当金额存进去", garbage.rateOrNull)
    assertTrue(garbage.problems.any { it.contains("不是合法数字") })

    val empty = RuleDraftCodec.parseRate(RateDraft(input = "", output = ""))
    assertNull(empty.rateOrNull)
    assertTrue(empty.problems.any { it.contains("不能为空") })
  }

  @Test
  fun `计价单位必须是正整数 币种不能是 unknown`() {
    val badUnit = RuleDraftCodec.parseRate(RateDraft(input = "1", output = "2", unitTokens = "0"))
    assertNull(badUnit.rateOrNull)
    assertTrue(badUnit.problems.any { it.contains("计价单位") })

    val badCurrency = RuleDraftCodec.parseRate(RateDraft(input = "1", output = "2", currency = "unknown"))
    assertNull(badCurrency.rateOrNull)
    assertTrue(badCurrency.problems.any { it.contains("币种") })
  }

  /* -------------------- 时段 -------------------- */

  @Test
  fun `普通时段按分钟解析`() {
    val period = RuleDraftCodec.parsePeriod(period(label = "高峰", days = setOf(1, 2, 3, 4, 5), start = "09:00", end = "12:00"), 0)
      .getOrNull()!!
    assertEquals(9 * 60, period.startMinute)
    assertEquals(12 * 60, period.endMinute)
    assertFalse(period.wrapsMidnight)
    assertEquals("09:00-12:00", PriceText.window(period))
  }

  @Test
  fun `结束早于开始即为跨午夜 并显示次日`() {
    val period = RuleDraftCodec.parsePeriod(period(start = "22:00", end = "06:00"), 0).getOrNull()!!
    assertTrue(period.wrapsMidnight)
    assertEquals("22:00-次日 06:00", PriceText.window(period))
    // 覆盖判断:22:30 当天算,01:00 次日也算
    assertTrue(period.covers(day = 1, minute = 22 * 60 + 30, previousDay = 7))
    assertTrue(period.covers(day = 2, minute = 60, previousDay = 1))
    assertFalse(period.covers(day = 2, minute = 12 * 60, previousDay = 1))
  }

  @Test
  fun `24_00 只允许作为结束时刻`() {
    val ok = RuleDraftCodec.parsePeriod(period(start = "00:00", end = "24:00"), 0)
    assertNotNull(ok.getOrNull())
    assertEquals(24 * 60, ok.getOrNull()!!.endMinute)

    val bad = RuleDraftCodec.parsePeriod(period(start = "24:00", end = "06:00"), 0)
    assertNull(bad.getOrNull())
  }

  @Test
  fun `开始等于结束 与 非法时刻都报错`() {
    val same = RuleDraftCodec.periodProblems(period(start = "09:00", end = "09:00"), 0)
    assertTrue(same.any { it.contains("覆盖不到任何时刻") })

    val illegal = RuleDraftCodec.periodProblems(period(start = "25:00", end = "18:00"), 0)
    assertTrue("非法时刻要报错:$illegal", illegal.any { it.contains("开始时间") })
  }

  @Test
  fun `星期为空表示每天`() {
    val period = RuleDraftCodec.parsePeriod(period(start = "00:00", end = "24:00"), 0).getOrNull()!!
    assertTrue(period.days.isEmpty())
    assertEquals("每天", PriceText.days(period.days))
    assertEquals("周一,周五", PriceText.days(setOf(1, 5)))
  }

  /* -------------------- 节假日 -------------------- */

  @Test
  fun `节假日窗口是闭区间且日期必须真实存在`() {
    val ok = RuleDraftCodec.parseHoliday(
      HolidayDraft(from = "2026-02-17", to = "2026-02-23", label = "春节", rate = goodRate),
      0,
    )
    assertNotNull(ok.getOrNull())
    assertEquals("2026-02-17", ok.getOrNull()!!.fromDate)

    assertTrue(RuleDraftCodec.holidayProblems(HolidayDraft("2026-02-30", "2026-03-01", rate = goodRate), 0).isNotEmpty())
    assertTrue(
      RuleDraftCodec.holidayProblems(HolidayDraft("2026-03-01", "2026-02-01", rate = goodRate), 0).any { it.contains("晚于") }
    )
  }

  @Test
  fun `日期校验不吃宽松日历`() {
    assertTrue(PriceDates.isRealDate("2026-02-28"))
    assertFalse(PriceDates.isRealDate("2026-02-29"))
    assertFalse(PriceDates.isRealDate("2026-13-01"))
    assertFalse(PriceDates.isRealDate("26-01-01"))
    assertEquals("2026-03-01", PriceDates.dayAfter("2026-02-28"))
    assertEquals("2027-01-01", PriceDates.dayAfter("2026-12-31"))
  }

  /* -------------------- 整条规则 -------------------- */

  @Test
  fun `空白草稿能建出一条规则 并保留 enabled`() {
    val draft = RuleDraft.blank("user:1").let {
      it.copy(baseRate = it.baseRate.copy(input = "2", output = "8"))
    }
    val built = RuleDraftCodec.build(draft)
    assertNotNull(built.ruleOrNull)
    val rule = built.ruleOrNull!!
    assertEquals("*", rule.model)
    assertTrue(rule.enabled)
    assertNull(rule.effectiveFrom)
    assertNull(rule.effectiveTo)
  }

  @Test
  fun `失效日期含当天 落库时转成次日零点`() {
    val draft = RuleDraft.blank("user:1").let {
      it.copy(
        baseRate = it.baseRate.copy(input = "2", output = "8"),
        effectiveFrom = "2026-01-01",
        effectiveTo = "2026-01-31",
      )
    }
    val rule = RuleDraftCodec.build(draft).ruleOrNull!!
    assertEquals("2026-01-01", PriceDates.dateOf(rule.effectiveFrom!!, "Asia/Shanghai"))
    assertEquals("2026-02-01", PriceDates.dateOf(rule.effectiveTo!!, "Asia/Shanghai"))
  }

  @Test
  fun `生效期倒置与非法时区都被拒绝`() {
    val inverted = RuleDraft.blank("user:1").let {
      it.copy(
        baseRate = it.baseRate.copy(input = "2", output = "8"),
        effectiveFrom = "2026-03-01",
        effectiveTo = "2026-02-01",
      )
    }
    assertTrue(RuleDraftCodec.build(inverted).problems.any { it.contains("早于") })

    val badZone = RuleDraft.blank("user:1").let {
      it.copy(baseRate = it.baseRate.copy(input = "2", output = "8"), timeZoneId = "Asia/Shangai")
    }
    assertTrue(RuleDraftCodec.build(badZone).problems.any { it.contains("IANA") })
  }

  @Test
  fun `重叠时段由阶段 3 的校验器报出来`() {
    val draft = RuleDraft.blank("user:1").let {
      it.copy(
        baseRate = it.baseRate.copy(input = "2", output = "8"),
        periods = listOf(
          period(id = "a", label = "早", start = "09:00", end = "12:00"),
          period(id = "b", label = "午", start = "11:00", end = "14:00"),
        ),
      )
    }
    val problems = RuleDraftCodec.build(draft).problems
    assertTrue("重叠时段必须被拒绝:$problems", problems.isNotEmpty())
  }

  @Test
  fun `新建与改动的差异文案说清改了什么`() {
    val before = RuleDraftCodec.build(
      RuleDraft.blank("user:1").let { it.copy(baseRate = it.baseRate.copy(input = "2", output = "8")) }
    ).ruleOrNull!!
    val after = before.copy(baseRate = before.baseRate.copy(output = BigDecimal("9")), enabled = false)

    val created = PriceRuleDiff.describe(null, before)
    assertTrue(created.any { it.contains("新建规则") })

    val changes = PriceRuleDiff.describe(before, after)
    assertTrue("停用要出现在差异里:$changes", changes.any { it.contains("停用") })
    assertTrue("改价要出现在差异里:$changes", changes.any { it.contains("输出") })
    assertTrue(PriceRuleDiff.describe(before, before).isEmpty())
  }

  @Test
  fun `草稿与规则互转不丢来源信息`() {
    val rule = PriceRule(
      id = "preset:deepseek-chat",
      version = 3,
      providerId = "api.deepseek.com",
      providerName = "DeepSeek",
      model = "deepseek-chat",
      baseRate = PriceRate(BigDecimal("2"), BigDecimal("0.2"), BigDecimal("2"), BigDecimal("8")),
      timeZoneId = "Asia/Shanghai",
      source = PriceRuleSource.OFFICIAL_ADOPTED,
      sourceUrl = "https://api-docs.deepseek.com/zh-cn/quick_start/pricing",
      verifiedOn = "2026-11-29",
      presetId = "deepseek-chat",
      adoptedPresetVersion = 3,
      userModified = true,
      enabled = false,
    )
    val draft = RuleDraft.of(rule)
    assertEquals("https://api-docs.deepseek.com/zh-cn/quick_start/pricing", draft.sourceUrl)
    assertEquals("2026-11-29", draft.verifiedOn)
    assertEquals(3, draft.adoptedPresetVersion)
    assertTrue(draft.userModified)
    assertFalse(draft.enabled)

    // 原样转回去:只有 updatedAt 是落库时才盖的,这里还没写
    val back = RuleDraftCodec.build(draft).ruleOrNull!!
    assertEquals(rule.id, back.id)
    assertEquals(rule.baseRate.input, back.baseRate.input)
    assertEquals(rule.source, back.source)
    assertFalse(back.enabled)
  }
}
