package com.reimei.intersect.data.pricing

import java.math.BigDecimal

/** 一次计价的输入:匹配用的事实 + 已经拆好的 token 数。 */
data class PricingInput(
  val query: PriceQuery,
  val promptTokens: Int,
  val cachedTokens: Int,
  val completionTokens: Int,
)

/**
 * 落进流水的价格快照 —— 阶段 3 的「历史费用稳定性」全靠它。
 *
 * 快照存的是**结算当时用的那一份价格**:规则 id / 版本、各类单价、计价单位、币种、
 * 计价时区与本地时刻、算出来的原币种金额、计价状态。用户之后改配置、删规则、官方预设更新,
 * 都不会让这条历史流水的数字变一分钱。
 */
data class PricingSnapshot(
  val ruleId: String = "",
  val ruleVersion: Int = 0,
  val ruleType: String = "",
  val ruleSource: String = PriceRuleSource.UNKNOWN.id,
  val periodId: String = "",
  val periodLabel: String = "",
  val unitInput: BigDecimal? = null,
  val unitCacheHit: BigDecimal? = null,
  val unitCacheMiss: BigDecimal? = null,
  val unitOutput: BigDecimal? = null,
  val unitTokens: Long = 0L,
  val unitCurrency: String = "",
  /** 计价时区(IANA)。历史数据 / 旧口径可能为空。 */
  val timeZoneId: String = "",
  /** 请求发生时的计价本地时刻(ISO 8601 带偏移)。 */
  val localTime: String = "",
  /** 原币种金额。未估算时为 null —— **null 不是 0**。 */
  val amount: BigDecimal? = null,
  val currency: String = "",
  val status: String = PricingStatus.UNKNOWN,
  val presetId: String = "",
  val presetVersion: Int = 0,
  val note: String = "",
)

/**
 * 计价结果:快照 + 三组金额(原币种 / 估算币种 / 汇率)。
 *
 * 为什么三组都要留着:统计页与导出用的是统一口径(人民币),而「这条流水当时到底花的是
 * 美元还是人民币」是审计信息,丢掉就再也还原不出来了(见阶段 2 的 `original_*` 列)。
 */
data class PricingOutcome(
  val snapshot: PricingSnapshot,
  val originalAmount: BigDecimal? = null,
  val originalCurrency: String = "",
  val estimatedAmount: BigDecimal? = null,
  val estimatedCurrency: String = "",
  val fxRate: BigDecimal? = null,
  val fxFrom: String = "",
  val fxTo: String = "",
  val breakdown: CostBreakdown? = null,
) {
  val estimated: Boolean get() = PricingStatus.isEstimated(snapshot.status)
}

/**
 * 汇率口径。
 *
 * [rates] 是「源币种 → [targetCurrency]」的汇率表,只放**用户明确配置**过的值(或应用内置的
 * 默认值,由调用方决定)。表里没有的币种**不换算**:`estimated_*` 就按原币种记,
 * 由调用方把 `estimated_currency` 存成原币种 —— 汇总时按币种分组,绝不擅自乘一个猜出来的汇率。
 */
data class FxPolicy(
  val targetCurrency: String = "CNY",
  val rates: Map<String, BigDecimal> = emptyMap(),
  val source: String = "user",
) {
  fun rateFor(currency: String): BigDecimal? {
    if (currency.equals(targetCurrency, ignoreCase = true)) return BigDecimal.ONE
    return rates.entries.firstOrNull { it.key.equals(currency, ignoreCase = true) }?.value
  }
}

/**
 * 计价总入口(纯函数,不碰存储、不抛异常)。
 *
 * 两种来源,顺序固定:
 * 1. **价格规则**(用户配置 / 已应用的官方预设)—— 走 [PriceRuleMatcher],按优先级与档位算;
 * 2. **内置参考价**(阶段 1/2 的 [com.reimei.intersect.data.Pricing.DEFAULT_PRICES],由调用方
 *    折算成 [PriceRate] 传进来)—— 只在规则没命中时兜底,保证老用户升级后费用不会突然归零。
 *
 * 两种都没有 ⇒ [PricingStatus.UNESTIMATED_NO_RULE]:Token 照常记录,费用标记未估算,
 * **不写一个 0 假装算出来了**。
 */
object PriceEngine {

  fun price(
    input: PricingInput,
    rules: List<PriceRule>,
    fallback: PriceRate? = null,
    fx: FxPolicy = FxPolicy(),
  ): PricingOutcome = runCatching { doPrice(input, rules, fallback, fx) }
    .getOrElse { error ->
      // 计价是旁路:算不出来只标状态,绝不让异常冒到聊天主流程
      PricingOutcome(
        snapshot = PricingSnapshot(
          status = PricingStatus.UNESTIMATED_ERROR,
          timeZoneId = PricingClockAt.systemZoneId(),
          localTime = PricingClockAt.of(input.query.timestamp, PricingClockAt.systemZoneId())?.localTime.orEmpty(),
          note = "计价失败:${error.javaClass.simpleName}",
        ),
        originalCurrency = "",
        estimatedCurrency = "",
      )
    }

  private fun doPrice(
    input: PricingInput,
    rules: List<PriceRule>,
    fallback: PriceRate?,
    fx: FxPolicy,
  ): PricingOutcome {
    val match = if (rules.isEmpty()) PriceMatch.None else PriceRuleMatcher.match(input.query, rules)
    return when (match) {
      is PriceMatch.Hit -> estimated(input, match.rule, match.choice, match.clock, fx)

      is PriceMatch.Conflict -> unestimated(
        input,
        status = PricingStatus.UNESTIMATED_CONFLICT,
        ruleId = match.rules.joinToString(",") { it.id },
        ruleVersion = match.rules.maxOfOrNull { it.version } ?: 0,
        timeZoneId = PricingClockAt.systemZoneId(),
        note = "同优先级 ${match.priority} 有 ${match.rules.size} 条规则同时命中:${
          match.rules.joinToString(", ") { it.id }
        }",
      )

      is PriceMatch.InvalidZone -> unestimated(
        input,
        status = PricingStatus.UNESTIMATED_INVALID_TIMEZONE,
        ruleId = match.rule.id,
        ruleVersion = match.rule.version,
        timeZoneId = match.rule.timeZoneId,
        note = "规则的时区 '${match.rule.timeZoneId}' 不是合法的 IANA ID",
        source = match.rule.source,
      )

      PriceMatch.None -> fallback?.let { rate ->
        val zone = PricingClockAt.systemZoneId()
        val clock = PricingClockAt.of(input.query.timestamp, zone)
        estimated(
          input = input,
          rule = PriceRule(
            id = "builtin:${input.query.model}",
            version = 0,
            providerId = input.query.providerId,
            model = input.query.model,
            modelRole = input.query.modelRole,
            type = PriceRuleType.FLAT,
            baseRate = rate,
            timeZoneId = zone,
            source = PriceRuleSource.BUILTIN,
            note = "阶段 1/2 内置参考价",
          ),
          choice = RateChoice(rate, periodId = "base", periodLabel = "固定价格"),
          clock = clock ?: PricingClockAt.of(input.query.timestamp, "UTC")!!,
          fx = fx,
        )
      } ?: unestimated(
        input,
        status = PricingStatus.UNESTIMATED_NO_RULE,
        timeZoneId = PricingClockAt.systemZoneId(),
        note = "没有匹配的价格规则,也没有内置参考价",
      )
    }
  }

  private fun estimated(
    input: PricingInput,
    rule: PriceRule,
    choice: RateChoice,
    clock: PricingClock,
    fx: FxPolicy,
  ): PricingOutcome {
    val breakdown = PriceCalculator.compute(
      rate = choice.rate,
      promptTokens = input.promptTokens,
      cachedTokens = input.cachedTokens,
      completionTokens = input.completionTokens,
    )
    val currency = breakdown.currency.ifBlank { choice.rate.currency }
    val rate = fx.rateFor(currency)
    val converted = rate?.let { breakdown.amount.multiply(it, java.math.MathContext.DECIMAL128) }
    val convertedCurrency = if (converted != null) fx.targetCurrency else currency
    val snapshot = PricingSnapshot(
      ruleId = rule.id,
      ruleVersion = rule.version,
      ruleType = rule.type.id,
      ruleSource = rule.source.id,
      periodId = choice.periodId,
      periodLabel = choice.periodLabel,
      unitInput = choice.rate.input,
      unitCacheHit = choice.rate.cacheHit,
      unitCacheMiss = choice.rate.cacheMiss,
      unitOutput = choice.rate.output,
      unitTokens = breakdown.unitTokens,
      unitCurrency = currency,
      timeZoneId = clock.zoneId,
      localTime = clock.localTime,
      amount = breakdown.amount,
      currency = currency,
      status = PricingStatus.ESTIMATED,
      presetId = rule.presetId,
      presetVersion = rule.adoptedPresetVersion,
      note = if (converted == null) "无可用汇率($currency→${fx.targetCurrency}),未换算" else rule.note,
    )
    return PricingOutcome(
      snapshot = snapshot,
      originalAmount = breakdown.amount,
      originalCurrency = currency,
      estimatedAmount = converted ?: breakdown.amount,
      estimatedCurrency = convertedCurrency,
      fxRate = rate,
      fxFrom = currency,
      fxTo = convertedCurrency,
      breakdown = breakdown,
    )
  }

  private fun unestimated(
    input: PricingInput,
    status: String,
    ruleId: String = "",
    ruleVersion: Int = 0,
    timeZoneId: String,
    note: String,
    source: PriceRuleSource = PriceRuleSource.UNKNOWN,
  ): PricingOutcome {
    val clock = PricingClockAt.of(input.query.timestamp, timeZoneId.ifBlank { PricingClockAt.systemZoneId() })
    return PricingOutcome(
      snapshot = PricingSnapshot(
        ruleId = ruleId,
        ruleVersion = ruleVersion,
        ruleSource = source.id,
        timeZoneId = timeZoneId,
        localTime = clock?.localTime.orEmpty(),
        amount = null,
        currency = "",
        status = status,
        note = note,
      ),
    )
  }
}
