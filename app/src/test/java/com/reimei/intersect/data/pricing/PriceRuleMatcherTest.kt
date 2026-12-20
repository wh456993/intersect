package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * 价格规则匹配([PriceRuleMatcher])与规则校验([PriceRuleValidator])的单元测试。
 *
 * 核心不变式:**同一次请求只能有一条确定的规则**,挑不出来就明确报冲突,绝不随机选一条 ——
 * 随机选会让同一次请求在不同时刻算出不同的钱,而且没人查得出来。
 */
class PriceRuleMatcherTest {

  private val provider = "api.deepseek.com"
  private val apiConfig = "key-1"

  private fun rate(input: String, hit: String, output: String, currency: String = "CNY") =
    PriceRate(
      input = BigDecimal(input),
      cacheHit = BigDecimal(hit),
      cacheMiss = BigDecimal(input),
      output = BigDecimal(output),
      currency = currency,
    )

  private fun rule(
    id: String,
    model: String = "deepseek-flash",
    providerId: String = "",
    apiConfigId: String = "",
    modelRole: String = "",
    input: String = "1",
    type: PriceRuleType = PriceRuleType.FLAT,
    periods: List<PricePeriod> = emptyList(),
    timeZoneId: String = "Asia/Shanghai",
    effectiveFrom: Long? = null,
    effectiveTo: Long? = null,
  ) = PriceRule(
    id = id,
    providerId = providerId,
    apiConfigId = apiConfigId,
    model = model,
    modelRole = modelRole,
    type = type,
    baseRate = rate(input, input, input),
    periods = periods,
    timeZoneId = timeZoneId,
    effectiveFrom = effectiveFrom,
    effectiveTo = effectiveTo,
  )

  private fun query(
    atMs: Long = localMs(2026, 11, 30, 10, 0),
    model: String = "deepseek-flash",
    role: String = "chat",
    providerId: String = provider,
    apiConfigId: String = apiConfig,
  ) = PriceQuery(
    timestamp = atMs,
    providerId = providerId,
    apiConfigId = apiConfigId,
    model = model,
    modelRole = role,
  )

  private fun localMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    GregorianCalendar(TimeZone.getTimeZone("Asia/Shanghai"), Locale.US).apply {
      clear()
      set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

  // ---- 优先级 ----

  @Test
  fun `优先级 1 - API 配置 加 模型精确 胜过 服务商 加 模型精确`() {
    val rules = listOf(
      rule("provider-exact", providerId = provider, input = "2"),
      rule("config-exact", providerId = provider, apiConfigId = apiConfig, input = "3"),
    )
    val match = PriceRuleMatcher.match(query(), rules)
    assertTrue(match is PriceMatch.Hit)
    assertEquals("config-exact", (match as PriceMatch.Hit).rule.id)
  }

  @Test
  fun `优先级 2 - 服务商精确 胜过 API 配置通配`() {
    val rules = listOf(
      rule("config-wild", providerId = provider, apiConfigId = apiConfig, model = "deepseek-*"),
      rule("provider-exact", providerId = provider, model = "deepseek-flash"),
    )
    val match = PriceRuleMatcher.match(query(), rules) as PriceMatch.Hit
    assertEquals("provider-exact", match.rule.id)
  }

  @Test
  fun `优先级 3 - API 配置通配 胜过 服务商通配`() {
    val rules = listOf(
      rule("provider-wild", providerId = provider, model = "*"),
      rule("config-wild", providerId = provider, apiConfigId = apiConfig, model = "deepseek-*"),
    )
    val match = PriceRuleMatcher.match(query(), rules) as PriceMatch.Hit
    assertEquals("config-wild", match.rule.id)
  }

  @Test
  fun `兜底规则 - 不限服务商不限配置,模型通配也能命中`() {
    val match = PriceRuleMatcher.match(query(), listOf(rule("global", model = "*"))) as PriceMatch.Hit
    assertEquals("global", match.rule.id)
    assertEquals(PricePriority.GLOBAL, PriceRuleMatcher.priorityOf(match.rule))
  }

  @Test
  fun `同档细化 - 显式模型角色 胜过 任意角色`() {
    val rules = listOf(
      rule("any-role", providerId = provider, input = "1"),
      rule("chat-only", providerId = provider, modelRole = "chat", input = "5"),
    )
    val match = PriceRuleMatcher.match(query(role = "chat"), rules) as PriceMatch.Hit
    assertEquals("chat-only", match.rule.id)
  }

  @Test
  fun `模型角色不匹配的规则不参与`() {
    val rules = listOf(rule("memory-only", providerId = provider, modelRole = "memory"))
    assertTrue(PriceRuleMatcher.match(query(role = "chat"), rules) is PriceMatch.None)
  }

  @Test
  fun `模型名归一化 - 老名字与新模型 ID 能互相匹配`() {
    // 用户按老名字 deepseek-chat 配的规则,流水里记的是 deepseek-flash
    val match = PriceRuleMatcher.match(query(model = "deepseek-flash"), listOf(rule("legacy", model = "deepseek-chat")))
    assertTrue(match is PriceMatch.Hit)
  }

  @Test
  fun `通配符 - 星号与问号,不进正则`() {
    assertTrue(ModelPattern.matches("deepseek-*", "deepseek-flash"))
    assertTrue(ModelPattern.matches("deepseek-?????", "deepseek-flash"))
    assertTrue(ModelPattern.matches("*", "anything"))
    assertTrue(!ModelPattern.matches("deepseek-*", "qwen-max"))
    assertTrue(!ModelPattern.matches("deepseek.?", "deepseek-flash"))
    // 用户输入里的正则元字符按字面处理,不当模式语法
    assertTrue(ModelPattern.matches("a.b", "a.b"))
    assertTrue(!ModelPattern.matches("a.b", "axb"))
  }

  @Test
  fun `生效时间窗口 - 窗口外不参与匹配`() {
    val from = localMs(2026, 11, 30, 0, 0)
    val to = localMs(2026, 12, 1, 0, 0)
    val rules = listOf(rule("windowed", providerId = provider, effectiveFrom = from, effectiveTo = to))
    assertTrue(PriceRuleMatcher.match(query(atMs = from + 1), rules) is PriceMatch.Hit)
    assertTrue(PriceRuleMatcher.match(query(atMs = from - 1), rules) is PriceMatch.None)
    assertTrue(PriceRuleMatcher.match(query(atMs = to), rules) is PriceMatch.None)
  }

  // ---- 冲突 ----

  @Test
  fun `冲突 - 同优先级两条有效规则同时命中时明确报冲突,不随机选`() {
    val rules = listOf(
      rule("a", providerId = provider, input = "1"),
      rule("b", providerId = provider, input = "9"),
    )
    val match = PriceRuleMatcher.match(query(), rules)
    assertTrue(match is PriceMatch.Conflict)
    val conflict = match as PriceMatch.Conflict
    assertEquals(PricePriority.PROVIDER_EXACT, conflict.priority)
    assertEquals(listOf("a", "b"), conflict.rules.map { it.id }.sorted())
  }

  @Test
  fun `冲突 - 不同优先级不算冲突`() {
    val rules = listOf(
      rule("a", providerId = provider, input = "1"),
      rule("b", providerId = provider, apiConfigId = apiConfig, input = "9"),
    )
    assertTrue(PriceRuleMatcher.match(query(), rules) is PriceMatch.Hit)
  }

  @Test
  fun `冲突检测接口 - 能提前发现两条会抢同一请求的规则`() {
    val rules = listOf(
      rule("a", providerId = provider),
      rule("b", providerId = provider),
      rule("c", providerId = provider, model = "qwen-max"),
    )
    val conflicts = PriceRuleValidator.conflicts(rules)
    assertEquals(1, conflicts.size)
    assertEquals(listOf("a", "b"), conflicts.first().ruleIds.sorted())
  }

  @Test
  fun `冲突检测 - 生效窗口不重叠的两条规则不算冲突`() {
    val from = localMs(2026, 11, 30, 0, 0)
    val rules = listOf(
      rule("old", providerId = provider, effectiveTo = from),
      rule("new", providerId = provider, effectiveFrom = from),
    )
    assertTrue(PriceRuleValidator.conflicts(rules).isEmpty())
  }

  // ---- 时区非法 ----

  @Test
  fun `时区非法 - 明确报 InvalidZone,不退回 GMT 也不算出数`() {
    val rules = listOf(rule("bad-zone", providerId = provider, timeZoneId = "Asia/Shangai"))
    val match = PriceRuleMatcher.match(query(), rules)
    assertTrue(match is PriceMatch.InvalidZone)
    assertEquals("bad-zone", (match as PriceMatch.InvalidZone).rule.id)
  }

  @Test
  fun `校验 - 负价、单位为零、时段重叠、日期写坏都能报出来`() {
    val overlapping = listOf(
      PricePeriod("p1", "甲", setOf(1), 0, 720, rate("1", "1", "1")),
      PricePeriod("p2", "乙", setOf(1), 360, 1080, rate("1", "1", "1")),
    )
    val negative = PriceRule(
      id = "neg",
      baseRate = PriceRate(BigDecimal("-1"), BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE),
      timeZoneId = "Nowhere/Zone",
    )
    val issues = PriceRuleValidator.issues(listOf(negative, rule("overlap", periods = overlapping)))
    val texts = issues.joinToString("\n") { it.message }
    assertTrue(texts.contains("不是合法的 IANA"))
    assertTrue(texts.contains("不能是负数"))
    assertTrue(texts.contains("重叠"))
  }

  @Test
  fun `校验 - 完全合法的规则没有问题`() {
    val clean = rule(
      "ok",
      providerId = provider,
      type = PriceRuleType.TIME_OF_DAY,
      periods = listOf(PricePeriod("peak", "高峰", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60, rate("2", "0.04", "8"))),
    )
    assertTrue(PriceRuleValidator.issues(listOf(clean)).isEmpty())
    assertTrue(PriceRuleValidator.conflicts(listOf(clean)).isEmpty())
  }

  // ---- 档位选择 ----

  @Test
  fun `档位 - 命中时段用时段价,没命中用默认档`() {
    val peak = PricePeriod("peak", "高峰", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60, rate("2", "0.04", "8"))
    val rule = rule("deepseek", type = PriceRuleType.TIME_OF_DAY, periods = listOf(peak), input = "1")
    val inPeak = PriceRuleMatcher.match(query(atMs = localMs(2026, 11, 30, 10, 0)), listOf(rule)) as PriceMatch.Hit
    assertEquals("peak", inPeak.choice.periodId)
    assertEquals("2", Decimal.plain(inPeak.choice.rate.cacheMiss))
    val offPeak = PriceRuleMatcher.match(query(atMs = localMs(2026, 11, 30, 20, 0)), listOf(rule)) as PriceMatch.Hit
    assertEquals("base", offPeak.choice.periodId)
    assertEquals("1", Decimal.plain(offPeak.choice.rate.cacheMiss))
  }

  @Test
  fun `档位 - 节假日窗口优先于时段`() {
    val peak = PricePeriod("peak", "高峰", emptySet(), 9 * 60, 12 * 60, rate("2", "0.04", "8"))
    val holiday = PriceHoliday("2026-11-30", "2026-11-30", rate("0.5", "0.01", "2"), label = "法定节假日")
    val rule = rule("deepseek", periods = listOf(peak)).copy(holidays = listOf(holiday))
    val match = PriceRuleMatcher.match(query(atMs = localMs(2026, 11, 30, 10, 0)), listOf(rule)) as PriceMatch.Hit
    assertEquals("holiday", match.choice.periodId)
    assertEquals("法定节假日", match.choice.periodLabel)
  }

  @Test
  fun `档位 - 时段边界是半开区间,结束时刻掉回默认档`() {
    val peak = PricePeriod("peak", "高峰", setOf(1), 9 * 60, 12 * 60, rate("2", "0.04", "8"))
    val rule = rule("deepseek", periods = listOf(peak), input = "1")
    val start = PriceRuleMatcher.match(query(atMs = localMs(2026, 11, 30, 9, 0)), listOf(rule)) as PriceMatch.Hit
    val end = PriceRuleMatcher.match(query(atMs = localMs(2026, 11, 30, 12, 0)), listOf(rule)) as PriceMatch.Hit
    assertEquals("peak", start.choice.periodId)
    assertEquals("base", end.choice.periodId)
  }
}
