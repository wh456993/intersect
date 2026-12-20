package com.reimei.intersect.data.pricing

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * 金额与单价的十进制运算入口。
 *
 * 阶段 3 的硬约束是「金额一律精确十进制,不用 Float / Double 计算」:像 `0.003` 这样的单价
 * 在二进制浮点里并不是 0.003,乘上百万级 token 之后误差会跑到小数点后十几位;而一次请求的
 * 费用常常只有 1e-5 量级,误差足以把有效数字吃掉。
 *
 * 所以:计算全程走 [BigDecimal]([MathContext.DECIMAL128],34 位有效数字),只在写进 v1 就有的
 * `REAL` 列(`cost` / `estimated_amount` / `original_amount`)时降级成 Double —— 那三列的类型
 * 是历史账的一部分,改类型等于重写全部历史。精确值另有文本列(`price_amount_text`)可查。
 */
object Decimal {
  /** 内部保留的小数位数(仅用于需要落成文本 / 展示的地方,计算本身不截断)。 */
  const val SCALE = 12

  val ZERO: BigDecimal = BigDecimal.ZERO

  private val MC = MathContext.DECIMAL128

  /** 文本 → 十进制;空白、null、写坏了都返回 null(读坏数据不抛)。 */
  fun parse(text: String?): BigDecimal? {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return runCatching { BigDecimal(raw) }.getOrNull()
  }

  fun of(value: Long): BigDecimal = BigDecimal.valueOf(value)

  fun of(value: Int): BigDecimal = BigDecimal.valueOf(value.toLong())

  /**
   * Double → 十进制,走 `Double.toString`(即人写出来的那个十进制数)。
   *
   * `BigDecimal(0.1)` 会得到 0.1000000000000000055511151231257827,那是把浮点误差当真相;
   * `BigDecimal.valueOf(0.1)` 得到 0.1。接旧价格配置的入口只用这个。
   */
  fun of(value: Double): BigDecimal = BigDecimal.valueOf(value)

  fun product(price: BigDecimal, tokens: Long): BigDecimal =
    price.multiply(BigDecimal.valueOf(tokens), MC)

  fun divide(value: BigDecimal, divisor: Long): BigDecimal =
    if (divisor <= 0L) ZERO else value.divide(BigDecimal.valueOf(divisor), MC)

  fun add(a: BigDecimal, b: BigDecimal): BigDecimal = a.add(b, MC)

  fun isPositive(value: BigDecimal): Boolean = value.signum() > 0

  fun isNegative(value: BigDecimal): Boolean = value.signum() < 0

  fun maxOf(a: BigDecimal, b: BigDecimal): BigDecimal = if (a >= b) a else b

  /** 落成文本:定点写法(不用科学计数法),去掉无意义的尾零;0 一律是 `"0"`。 */
  fun plain(value: BigDecimal): String {
    val stripped = value.stripTrailingZeros()
    return if (stripped.signum() == 0) "0" else stripped.toPlainString()
  }

  /** 四舍五入到 [scale] 位(展示 / 导出用;不参与计算)。 */
  fun round(value: BigDecimal, scale: Int = SCALE): BigDecimal =
    value.setScale(scale, RoundingMode.HALF_UP)

  /** 降级成 Double,只给 v1 的 `REAL` 列用。NaN / 无穷不可能出现在 [BigDecimal] 里,不必兜。 */
  fun toDouble(value: BigDecimal): Double = value.round(MathContext(17)).toDouble()

  fun toLong(value: BigDecimal): Long = runCatching { value.toLong() }.getOrDefault(0L)
}
