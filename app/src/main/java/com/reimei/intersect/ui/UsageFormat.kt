package com.reimei.intersect.ui

import com.reimei.intersect.data.PriceConfig
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * 统计页的数字格式。
 *
 * 统一放一处:卡片上的大数字、图表轴标签、分组行里的零碎数字必须是同一套口径,
 * 否则同一笔费用在图里与在列表里会显示成两个样子。
 */
internal object UsageFmt {
  /** 金额。[config] 决定币种与汇率换算(库里存的是人民币)。 */
  fun money(cny: Double, config: PriceConfig): String =
    config.currencySymbol + fixed(config.displayAmount(sanitize(cny)), 2)

  /* -------------------- 阶段 4:多币种、不换算 -------------------- */

  /**
   * 按原币种显示金额(不做任何汇率换算)。
   *
   * 三条硬规则:
   * - 较小但非零的金额不许塌成 `0.00`(一次请求可能只有 0.0004 元),显示 `<0.01`;
   * - 金额精确到分的十进制,不经过 Double,避免 0.1 + 0.2 那类误差;
   * - 币种未知(空串 / `unknown`)时明确写「未知」,不冒充人民币。
   */
  fun money(amount: BigDecimal, currency: String): String {
    val known = knownCurrency(currency)
    val abs = amount.abs()
    val body = if (abs.signum() != 0 && abs < SMALLEST) "<0.01" else fixedAmount(abs)
    return if (known == null) "未知 $body" else symbolOf(known) + body
  }

  /** 图表纵轴标签:位数更少,长金额用 k / M 缩写。 */
  fun moneyAxis(amount: BigDecimal, currency: String): String {
    val known = knownCurrency(currency)
    val prefix = if (known == null) "" else symbolOf(known)
    val abs = amount.abs()
    val text = when {
      abs >= BigDecimal("1000000") -> fixed2(abs.divide(BigDecimal("1000000"), 1, RoundingMode.HALF_UP)) + "M"
      abs >= BigDecimal("1000") -> fixed2(abs.divide(BigDecimal("1000"), 1, RoundingMode.HALF_UP)) + "k"
      abs.signum() == 0 -> "0"
      abs < SMALLEST -> "<0.01"
      abs >= BigDecimal("10") -> fixed2(abs.setScale(0, RoundingMode.HALF_UP))
      else -> fixed2(abs.setScale(2, RoundingMode.HALF_UP))
    }
    return prefix + text
  }

  /** 币种显示名:已知的给符号,未知的给「未知」。 */
  fun currencyLabel(currency: String): String = knownCurrency(currency) ?: "未知"

  /** 未估算说明:**不显示 0.00**,把条数说清楚。 */
  fun unestimated(count: Long): String = if (count <= 0L) "" else "未估算 $count 条"

  /** 未计量说明(与未估算严格区分:这里连 token 都没有)。 */
  fun unmetered(count: Long): String = if (count <= 0L) "" else "未计量 $count 条"

  private val SMALLEST: BigDecimal = BigDecimal("0.01")

  /** 只认两个真有符号的币种(`Pricing` 里就这两种);其余一律当作未知,不去猜。 */
  private fun knownCurrency(currency: String): String? = when (currency.trim().uppercase(Locale.US)) {
    "CNY", "RMB" -> "CNY"
    "USD" -> "USD"
    else -> null
  }

  private fun symbolOf(currency: String): String = if (currency == "USD") "$" else "¥"

  private fun fixedAmount(amount: BigDecimal): String =
    amount.setScale(2, RoundingMode.HALF_UP).toPlainString()

  private fun fixed2(amount: BigDecimal): String = amount.toPlainString()

  /** 只带符号的金额(图表轴标签用,位数更少)。 */
  fun moneyAxis(cny: Double, config: PriceConfig): String {
    val amount = config.displayAmount(sanitize(cny))
    return config.currencySymbol + when {
      amount >= 1000 -> compact(amount)
      amount >= 1 -> fixed(amount, if (amount >= 100) 0 else 1)
      amount <= 0 -> "0"
      else -> fixed(amount, 2)
    }
  }

  /** token 数:K / M 缩写,和图里的 5.6M 一个写法。 */
  fun tokens(value: Long): String = when {
    value >= 1_000_000_000L -> fixed(value / 1_000_000_000.0, 2) + "B"
    value >= 1_000_000L -> fixed(value / 1_000_000.0, 1) + "M"
    value >= 1_000L -> fixed(value / 1_000.0, 1) + "K"
    else -> value.toString()
  }

  /** 百分比,保留一位小数(缓存率 83.2% 这种精度)。 */
  fun percent(part: Long, total: Long): String =
    if (total <= 0L) "—" else fixed(part * 100.0 / total, 1) + "%"

  fun percent(ratio: Double): String =
    if (ratio.isNaN() || ratio <= 0.0) "0%" else fixed(ratio * 100.0, 1) + "%"

  /** 时长:天 / 小时 / 分钟。 */
  fun duration(millis: Long): String {
    val minutes = millis / 60_000L
    if (minutes <= 0L) return "不足 1 分钟"
    val days = minutes / (60 * 24)
    val hours = (minutes % (60 * 24)) / 60
    val rest = minutes % 60
    return when {
      days > 0 -> "$days 天 $hours 小时"
      hours > 0 -> "$hours 小时 $rest 分钟"
      else -> "$rest 分钟"
    }
  }

  /** 缓存命中是输入的子集;异常数据不应让环图各段超过总量。 */
  fun tokenComposition(prompt: Long, cached: Long, output: Long): List<Long> {
    val input = prompt.coerceAtLeast(0L)
    val hit = cached.coerceIn(0L, input)
    return listOf(hit, input - hit, output.coerceAtLeast(0L))
  }

  /** 图表纵轴刻度:从 0 到 max 的三个标签(上 / 中 / 下)。 */
  fun axis(max: Long): List<String> {
    val half = BigDecimal.valueOf(max).divide(BigDecimal.valueOf(2))
    // 奇数的中线含 0.5;缩写时保留完整精度,不能把它四舍五入到另一条刻度。
    val midpoint = if (max % 2L != 0L && half >= BigDecimal("1000")) {
      val (unit, suffix) = when {
        half >= BigDecimal("1000000000") -> BigDecimal("1000000000") to "B"
        half >= BigDecimal("1000000") -> BigDecimal("1000000") to "M"
        else -> BigDecimal("1000") to "K"
      }
      half.divide(unit).stripTrailingZeros().toPlainString() + suffix
    } else when {
      half >= BigDecimal("1000000000") -> half.divide(BigDecimal("1000000000"), 2, RoundingMode.HALF_UP).toPlainString() + "B"
      half >= BigDecimal("1000000") -> half.divide(BigDecimal("1000000"), 1, RoundingMode.HALF_UP).toPlainString() + "M"
      half >= BigDecimal("1000") -> half.divide(BigDecimal("1000"), 1, RoundingMode.HALF_UP).toPlainString() + "K"
      else -> half.stripTrailingZeros().toPlainString()
    }
    return listOf(tokens(max), midpoint, "0")
  }

  fun axis(max: Double, config: PriceConfig): List<String> =
    listOf(moneyAxis(max, config), moneyAxis(max / 2, config), config.currencySymbol + "0")

  /** 编辑框里的初始文本:整数不拖 ".0",小数最多留 4 位。 */
  fun numberText(value: Double): String {
    if (value <= 0.0 || value.isNaN() || value.isInfinite()) return "0"
    return fixed(value, 4).trimEnd('0').trimEnd('.').ifEmpty { "0" }
  }

  fun parseNumber(text: String): Double =
    text.trim().toDoubleOrNull()?.takeIf { it >= 0.0 && !it.isInfinite() && !it.isNaN() } ?: 0.0

  private fun sanitize(value: Double): Double =
    if (value.isNaN() || value.isInfinite() || value < 0.0) 0.0 else value

  private fun fixed(value: Double, digits: Int): String =
    String.format(Locale.US, "%.${digits}f", value)

  private fun compact(value: Double): String =
    if (value >= 1_000_000) fixed(value / 1_000_000, 1) + "M" else fixed(value / 1_000, 1) + "k"
}
