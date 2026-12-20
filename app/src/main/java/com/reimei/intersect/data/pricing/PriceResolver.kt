package com.reimei.intersect.data.pricing

import android.content.Context
import com.reimei.intersect.data.ModelPrice
import com.reimei.intersect.data.PriceConfigStore
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.data.UsageCall

/**
 * 价格配置与计价引擎的粘合层:配置从哪来、旧口径怎么兜底、结果怎么不炸。
 *
 * [price] 是纯函数(没有 Context,可以单测);[resolve] 才碰 SharedPreferences。
 *
 * 兜底顺序写死在这里,别在调用点各写一份:
 * 1. 用户配置里的价格规则(含已应用的官方预设);
 * 2. 阶段 1/2 的内置参考价 —— 也就是老的 `Pricing.DEFAULT_PRICES` + 用户改过的单价,
 *    换算成一条 `builtin:` 虚拟规则。**这一步保证老用户升级后费用不会突然全变未估算**;
 * 3. 都没有 ⇒ 未估算(金额留空,状态写明原因)。
 */
object PriceResolver {

  fun price(
    config: PriceRuleConfig,
    call: UsageCall,
    fallbackPrice: ModelPrice? = null,
    fx: FxPolicy = config.fxPolicy(),
  ): PricingOutcome {
    val usage = call.usage
      ?: return PricingOutcome(
        snapshot = PricingSnapshot(
          status = PricingStatus.UNESTIMATED_NO_RULE,
          timeZoneId = PricingClockAt.systemZoneId(),
          localTime = PricingClockAt.of(call.timestamp, PricingClockAt.systemZoneId())?.localTime.orEmpty(),
          note = "没有 usage,无从计价",
        )
      )
    val input = PricingInput(
      query = PriceQuery(
        timestamp = call.timestamp,
        providerId = call.providerId.orEmpty(),
        apiConfigId = call.keyGroupId,
        model = call.model,
        modelRole = call.modelRole,
      ),
      promptTokens = usage.promptTokens,
      cachedTokens = usage.cachedTokens,
      completionTokens = usage.completionTokens,
    )
    return PriceEngine.price(
      input = input,
      rules = config.rules,
      fallback = fallbackPrice?.let { toRate(it) },
      fx = fx,
    )
  }

  /**
   * Android 侧入口:**任何异常都只变成「未估算」**,绝不把异常扔回聊天主流程。
   *
   * 阶段 3 的验收项「计价异常不影响聊天」就是靠这一层兜住的。
   */
  fun resolve(context: Context, call: UsageCall): PricingOutcome = runCatching {
    val config = PriceRuleStore.load(context)
    val legacy = PriceConfigStore.load(context)
    val fallback = legacy.priceOf(call.model).takeIf { it != Pricing.UNKNOWN_PRICE }
    // 汇率:配置里明确写过的优先,其次老的 usdToCny(它在设置页可见、可改,是用户能改的那份)
    val fx = FxPolicy(
      targetCurrency = config.targetCurrency,
      rates = mapOf("USD" to Decimal.of(legacy.usdToCny)) + config.fxRates,
      source = "user",
    )
    price(config, call, fallback, fx)
  }.getOrElse { error ->
    PricingOutcome(
      snapshot = PricingSnapshot(
        status = PricingStatus.UNESTIMATED_ERROR,
        timeZoneId = PricingClockAt.systemZoneId(),
        localTime = PricingClockAt.of(call.timestamp, PricingClockAt.systemZoneId())?.localTime.orEmpty(),
        note = "计价失败:${error.javaClass.simpleName}",
      )
    )
  }

  /** 阶段 1/2 的 [ModelPrice] → 新模型的单价。Double 到这里就为止了,后面全是十进制。 */
  fun toRate(price: ModelPrice): PriceRate = PriceRate(
    input = Decimal.of(price.input),
    cacheHit = Decimal.of(price.cacheRead),
    cacheMiss = Decimal.of(price.input),
    output = Decimal.of(price.output),
    currency = price.currency,
    unitTokens = Pricing.TOKENS_PER_UNIT.toLong(),
  )
}
