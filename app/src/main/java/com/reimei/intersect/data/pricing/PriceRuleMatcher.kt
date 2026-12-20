package com.reimei.intersect.data.pricing

import java.util.Locale

/**
 * 一次请求要拿什么去匹配价格规则。
 *
 * 五个字段全是**事实**(来自 [com.reimei.intersect.data.UsageCall]),不含任何推断:
 * 服务商、API 配置、模型名、模型角色、请求发生的时间。
 */
data class PriceQuery(
  val timestamp: Long,
  val providerId: String,
  val apiConfigId: String,
  val model: String,
  val modelRole: String,
)

/** 命中的档位:用哪一档单价、是哪一档(高峰 / 低峰 / 节假日 / 默认)。 */
data class RateChoice(
  val rate: PriceRate,
  val periodId: String,
  val periodLabel: String,
)

/** 匹配优先级(数字越小越优先)。与阶段 3 任务书给的顺序一致。 */
object PricePriority {
  /** 1. API 配置 + 模型精确匹配 */
  const val API_CONFIG_EXACT = 1

  /** 2. 服务商 + 模型精确匹配 */
  const val PROVIDER_EXACT = 2

  /** 3. API 配置 + 模型通配规则 */
  const val API_CONFIG_WILDCARD = 3

  /** 4. 服务商 + 模型通配规则 */
  const val PROVIDER_WILDCARD = 4

  /** 5. 既没限定服务商也没限定配置的兜底规则(模型仍要匹配)。 */
  const val GLOBAL = 5
}

/** 匹配结果。**没有「随便挑一条」这个分支**:挑不出来就说挑不出来。 */
sealed class PriceMatch {
  /** 唯一命中的规则 + 当时适用的档位。 */
  data class Hit(val rule: PriceRule, val choice: RateChoice, val clock: PricingClock) : PriceMatch()

  /** 同优先级有多条有效规则:明确报冲突,绝不随机选一条。 */
  data class Conflict(val priority: Int, val rules: List<PriceRule>) : PriceMatch()

  /** 规则时区 ID 不合法(不退回 GMT,也不假装算出来了)。 */
  data class InvalidZone(val rule: PriceRule) : PriceMatch()

  /** 没有任何规则覆盖这次请求。 */
  data object None : PriceMatch()
}

/**
 * 价格规则匹配器(纯函数,无 IO,可直接单测)。
 *
 * 匹配分三步,顺序不能变:
 * 1. **筛候选**:作用域(服务商 / API 配置)、模型名、模型角色、生效时间窗口;
 * 2. **定优先级**:按 [PricePriority] 取最小的一档;同一档里「显式指定了模型角色」的规则
 *    优先于「适用任意角色」的规则 —— 这是唯一的同档细化,仍然是确定性的;
 * 3. **选档位**:节假日窗口 > 时段 > 规则默认档。时区非法时整条规则作废(返回 [PriceMatch.InvalidZone])。
 *
 * 同一优先级上还剩多条 ⇒ [PriceMatch.Conflict]。
 */
object PriceRuleMatcher {

  fun match(query: PriceQuery, rules: List<PriceRule>): PriceMatch {
    val candidates = rules.filter { applies(it, query) }
    if (candidates.isEmpty()) return PriceMatch.None
    val minPriority = candidates.minOf { priorityOf(it) }
    val topTier = candidates.filter { priorityOf(it) == minPriority }
    // 同档细化:显式角色 > 任意角色
    val roleScoped = topTier.filter { it.modelRole.isNotBlank() }
    val finalists = if (roleScoped.isNotEmpty()) roleScoped else topTier

    val resolved = finalists.map { rule ->
      val clock = PricingClockAt.of(query.timestamp, rule.timeZoneId)
      if (clock == null) null to rule else clock to rule
    }
    // 时区写错的规则排在最前:它本来该命中,却算不出来 —— 这是配置问题,要明确报出来
    resolved.firstOrNull { it.first == null }?.let { return PriceMatch.InvalidZone(it.second) }

    val hits = resolved.mapNotNull { (clock, rule) ->
      clock ?: return@mapNotNull null
      val choice = rateAt(rule, clock) ?: return@mapNotNull null
      rule to choice to clock
    }
    return when (hits.size) {
      0 -> PriceMatch.None
      1 -> {
        val (pair, clock) = hits.first()
        PriceMatch.Hit(pair.first, pair.second, clock)
      }

      else -> PriceMatch.Conflict(minPriority, hits.map { it.first.first }.sortedBy { it.id })
    }
  }

  /** 规则是否覆盖这次请求(不考虑具体时刻落在哪一档)。 */
  fun applies(rule: PriceRule, query: PriceQuery): Boolean {
    // 停用的规则不参与匹配:效果是「这笔没价格规则」→ 未估算,而不是算成 0 元
    if (!rule.enabled) return false
    if (!rule.isEffectiveAt(query.timestamp)) return false
    if (rule.apiConfigId.isNotBlank() && !rule.apiConfigId.equals(query.apiConfigId, ignoreCase = true)) return false
    if (rule.providerId.isNotBlank() && !rule.providerId.equals(query.providerId, ignoreCase = true)) return false
    if (rule.modelRole.isNotBlank() && !rule.modelRole.equals(query.modelRole, ignoreCase = true)) return false
    return ModelPattern.matches(rule.model, query.model)
  }

  /** 优先级:先看作用域,再看模型是精确还是通配。 */
  fun priorityOf(rule: PriceRule): Int {
    val exact = ModelPattern.isExact(rule.model)
    return when {
      rule.apiConfigId.isNotBlank() -> if (exact) PricePriority.API_CONFIG_EXACT else PricePriority.API_CONFIG_WILDCARD
      rule.providerId.isNotBlank() -> if (exact) PricePriority.PROVIDER_EXACT else PricePriority.PROVIDER_WILDCARD
      else -> PricePriority.GLOBAL
    }
  }

  /**
   * 某一时刻该用哪一档:**节假日窗口 → 时段 → 规则默认档**。
   *
   * 优先级这样排的理由:节假日是「这一天整体改价」,粒度比时段粗但意图更明确;
   * 时段是常规切档;两者都没命中时用 [PriceRule.baseRate] 兜底(DeepSeek 预设就是
   * 「只列高峰时段,其余全走默认档 = 低峰价」)。
   */
  fun rateAt(rule: PriceRule, clock: PricingClock): RateChoice? {
    rule.holidays.firstOrNull { holiday ->
      holiday.fromDate <= clock.date && clock.date <= holiday.toDate
    }?.let { holiday ->
      return RateChoice(holiday.rate, periodId = "holiday", periodLabel = holiday.label.ifBlank { "节假日" })
    }
    rule.periods.firstOrNull { it.covers(clock.weekday, clock.minuteOfDay, clock.previousWeekday) }?.let { period ->
      return RateChoice(period.rate, period.id, period.label.ifBlank { period.id })
    }
    val fallbackLabel = when {
      rule.periods.isNotEmpty() -> "默认档"
      rule.type == PriceRuleType.FLAT -> "固定价格"
      else -> "默认档"
    }
    return RateChoice(rule.baseRate, periodId = "base", periodLabel = fallbackLabel)
  }

  /** 某一时刻这条规则是否覆盖([day] 为 ISO 星期,分钟粒度),供冲突检测用。 */
  fun coversAt(rule: PriceRule, day: Int, minute: Int): Boolean {
    val previousDay = if (day == 1) 7 else day - 1
    return rule.periods.isEmpty() || rule.periods.any { it.covers(day, minute, previousDay) }
  }
}

/** 一条配置层面的问题(结构写错了,连匹配都不用谈)。 */
data class RuleIssue(val ruleId: String, val message: String)

/** 两条规则在同一优先级、同一范围、同一时刻都会命中 —— 运行时会得到 [PriceMatch.Conflict]。 */
data class RuleConflict(val ruleIds: List<String>, val reason: String)

/**
 * 规则校验与冲突检测(纯函数)。
 *
 * 分两类,别混:
 * - [issues]:**单条规则自身**写坏了(负价、时区非法、时段重叠......);
 * - [conflicts]:**两条规则**在同一优先级下抢同一次请求。
 *
 * 冲突检测按分钟粒度把一周 7×1440 个刻度扫一遍:规则模型本身就精确到分钟,
 * 这个粒度与运行时匹配**完全一致**,不是近似。
 */
object PriceRuleValidator {

  fun issues(rules: List<PriceRule>): List<RuleIssue> {
    val issues = mutableListOf<RuleIssue>()
    val seen = mutableSetOf<String>()
    rules.forEach { rule ->
      if (rule.id.isBlank()) issues.add(RuleIssue(rule.id, "规则 id 不能为空"))
      if (!seen.add(rule.id)) issues.add(RuleIssue(rule.id, "规则 id 重复"))
      if (!PricingClockAt.isValidZone(rule.timeZoneId)) {
        issues.add(RuleIssue(rule.id, "时区 '${rule.timeZoneId}' 不是合法的 IANA ID"))
      }
      if (rule.baseRate.currency.isBlank()) issues.add(RuleIssue(rule.id, "计价币种不能为空"))
      (listOf(rule.baseRate) + rule.periods.map { it.rate } + rule.holidays.map { it.rate }).forEach { rate ->
        if (rate.unitTokens <= 0L) issues.add(RuleIssue(rule.id, "计价单位必须大于 0"))
        if (rate.currency.isBlank()) issues.add(RuleIssue(rule.id, "计价币种不能为空"))
        if (Decimal.isNegative(rate.input) || Decimal.isNegative(rate.cacheHit) ||
          Decimal.isNegative(rate.cacheMiss) || Decimal.isNegative(rate.output)
        ) {
          issues.add(RuleIssue(rule.id, "单价不能是负数"))
        }
      }
      val from = rule.effectiveFrom
      val to = rule.effectiveTo
      if (from != null && to != null && from >= to) {
        issues.add(RuleIssue(rule.id, "生效时间必须早于失效时间"))
      }
      rule.periods.forEach { period ->
        if (period.startMinute !in 0..1439) issues.add(RuleIssue(rule.id, "时段 '${period.id}' 开始时间越界"))
        if (period.endMinute !in 0..1440) issues.add(RuleIssue(rule.id, "时段 '${period.id}' 结束时间越界"))
        if (period.startMinute == period.endMinute) {
          issues.add(RuleIssue(rule.id, "时段 '${period.id}' 开始与结束相同,覆盖不到任何时刻(整天请写 00:00-24:00)"))
        }
        if (period.days.any { it !in 1..7 }) issues.add(RuleIssue(rule.id, "时段 '${period.id}' 的星期必须在 1..7"))
      }
      if (periodsOverlap(rule))
        issues.add(RuleIssue(rule.id, "同一规则内存在重叠时段,同一时刻会有两档价"))
      rule.holidays.forEach { holiday ->
        if (!isDate(holiday.fromDate) || !isDate(holiday.toDate)) {
          issues.add(RuleIssue(rule.id, "节假日窗口日期必须是 yyyy-MM-dd"))
        } else if (holiday.fromDate > holiday.toDate) {
          issues.add(RuleIssue(rule.id, "节假日窗口开始日期晚于结束日期"))
        }
      }
    }
    return issues
  }

  /** 同一优先级下会抢同一次请求的规则对。 */
  fun conflicts(rules: List<PriceRule>): List<RuleConflict> {
    val result = mutableListOf<RuleConflict>()
    for (i in rules.indices) {
      for (j in i + 1 until rules.size) {
        val a = rules[i]
        val b = rules[j]
        if (PriceRuleMatcher.priorityOf(a) != PriceRuleMatcher.priorityOf(b)) continue
        if (a.modelRole != b.modelRole) continue
        if (normalizeModel(a.model) != normalizeModel(b.model)) continue
        if (!effectiveOverlaps(a, b)) continue
        if (!timeOverlaps(a, b)) continue
        result.add(
          RuleConflict(
            ruleIds = listOf(a.id, b.id),
            reason = "同一优先级(${PriceRuleMatcher.priorityOf(a)})下 ${a.scopeText} 与 ${b.scopeText} 会同时命中",
          )
        )
      }
    }
    return result
  }

  private fun normalizeModel(model: String): String = model.trim().lowercase(Locale.US)

  private fun periodsOverlap(rule: PriceRule): Boolean {
    val periods = rule.periods
    for (i in periods.indices) {
      for (j in i + 1 until periods.size) {
        if (overlaps(periods[i], periods[j])) return true
      }
    }
    return false
  }

  private fun overlaps(a: PricePeriod, b: PricePeriod): Boolean {
    for (day in 1..7) {
      for (minute in 0 until 1440) {
        val previous = if (day == 1) 7 else day - 1
        if (a.covers(day, minute, previous) && b.covers(day, minute, previous)) return true
      }
    }
    return false
  }

  private fun effectiveOverlaps(a: PriceRule, b: PriceRule): Boolean {
    val aFrom = a.effectiveFrom ?: Long.MIN_VALUE
    val aTo = a.effectiveTo ?: Long.MAX_VALUE
    val bFrom = b.effectiveFrom ?: Long.MIN_VALUE
    val bTo = b.effectiveTo ?: Long.MAX_VALUE
    return aFrom < bTo && bFrom < aTo
  }

  /** 时段是否会在同一时刻都生效(固定价格规则 = 全天全周)。 */
  private fun timeOverlaps(a: PriceRule, b: PriceRule): Boolean {
    for (day in 1..7) {
      for (minute in 0 until 1440) {
        if (PriceRuleMatcher.coversAt(a, day, minute) && PriceRuleMatcher.coversAt(b, day, minute)) return true
      }
    }
    return false
  }

  private fun isDate(text: String): Boolean =
    text.length == 10 && text[4] == '-' && text[7] == '-' &&
      (0 until 10).all { index -> index == 4 || index == 7 || text[index].isDigit() }
}
