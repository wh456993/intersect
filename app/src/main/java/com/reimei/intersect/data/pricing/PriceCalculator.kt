package com.reimei.intersect.data.pricing

import java.math.BigDecimal

/**
 * 一次调用的 token 拆分。
 *
 * 拆法沿用阶段 1/2 的 usage 定义:[promptTokens] 是**输入总量**,[cachedHitTokens] 是其中命中
 * 缓存的那部分,所以 `未命中 = 输入总量 - 命中`。命中数可能被脏数据顶到比总量还大,
 * 这里收敛到 `0..promptTokens` —— 否则「未命中」会算成负数,费用凭空变低。
 */
data class TokenCounts(
  val promptTokens: Long,
  val cachedHitTokens: Long,
  val uncachedTokens: Long,
  val outputTokens: Long,
) {
  val totalTokens: Long get() = promptTokens + outputTokens
}

/**
 * 一次调用的费用明细(原币种)。
 *
 * [amount] 是三项之和,三项分开留着是为了让「缓存命中到底省了多少钱」这类问题**可查**,
 * 也方便单测逐项钉住。
 */
data class CostBreakdown(
  val cachedHitTokens: Long,
  val uncachedTokens: Long,
  val outputTokens: Long,
  val cacheHitAmount: BigDecimal,
  val uncachedAmount: BigDecimal,
  val outputAmount: BigDecimal,
  val amount: BigDecimal,
  val currency: String,
  val unitTokens: Long,
)

/**
 * 通用费用计算引擎 —— **只有这一套公式**,任何服务商 / 任何规则类型都走它。
 *
 * ```
 * 未命中输入 × 未命中单价 + 命中输入 × 命中单价 + 输出 × 输出单价
 * ----------------------------------------------------------------
 *                        每多少个 token 一个计价单位
 * ```
 *
 * 定点说明:全程 [BigDecimal]([MathContext.DECIMAL128]);除以 1e6 在十进制里是精确的,
 * 只有在 `unitTokens` 不是 10 的幂时才做 34 位有效数字的四舍五入(比如「每 1000 token」)。
 */
object PriceCalculator {

  fun split(promptTokens: Int, cachedTokens: Int, completionTokens: Int): TokenCounts {
    val prompt = promptTokens.coerceAtLeast(0).toLong()
    val hit = cachedTokens.coerceAtLeast(0).toLong().coerceAtMost(prompt)
    val output = completionTokens.coerceAtLeast(0).toLong()
    return TokenCounts(
      promptTokens = prompt,
      cachedHitTokens = hit,
      uncachedTokens = prompt - hit,
      outputTokens = output,
    )
  }

  fun compute(rate: PriceRate, promptTokens: Int, cachedTokens: Int, completionTokens: Int): CostBreakdown {
    val counts = split(promptTokens, cachedTokens, completionTokens)
    val unit = if (rate.unitTokens <= 0L) DEFAULT_UNIT_TOKENS else rate.unitTokens
    val uncached = Decimal.divide(Decimal.product(rate.cacheMiss, counts.uncachedTokens), unit)
    val hit = Decimal.divide(Decimal.product(rate.cacheHit, counts.cachedHitTokens), unit)
    val output = Decimal.divide(Decimal.product(rate.output, counts.outputTokens), unit)
    return CostBreakdown(
      cachedHitTokens = counts.cachedHitTokens,
      uncachedTokens = counts.uncachedTokens,
      outputTokens = counts.outputTokens,
      cacheHitAmount = hit,
      uncachedAmount = uncached,
      outputAmount = output,
      amount = Decimal.add(Decimal.add(hit, uncached), output),
      currency = rate.currency,
      unitTokens = unit,
    )
  }
}
