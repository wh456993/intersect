package com.reimei.intersect.data.gsp.model

/**
 * 距离区间。**纯空间距离**,不是道路距离、也不是路线距离或通行时间——
 * 这三者在一期各自独立(通行时间一期根本不存),混用会让二期算路直接算错。
 *
 * 用区间而不是单值:地图上「大概五到八公里」是常态,强行塞一个数就是编造。
 * `min == max` 时才允许标成 [DistanceAccuracy.EXACT],这条由校验器强制
 * (`unknown` 精度不许伪装成 `exact` 的同一类问题)。
 *
 * @param min 下界,非负;单位见 [unit]。
 * @param max 上界,不小于 [min]。
 * @param unit 标准单位标识,[DistanceUnits.KNOWN] 之外的单位校验直接报错(量纲不明无法比较)。
 */
data class DistanceRange(
  val min: Double,
  val max: Double,
  val unit: String = DistanceUnits.KM,
  val accuracy: DistanceAccuracy = DistanceAccuracy.UNKNOWN,
) {
  companion object {
    /** 只知道「大概这么远」:给一个值当上下界,精度标 approximate。 */
    fun approximate(value: Double, unit: String = DistanceUnits.KM): DistanceRange =
      DistanceRange(value, value, unit, DistanceAccuracy.APPROXIMATE)

    /** 精确值:上下界相等且精度 exact。 */
    fun exact(value: Double, unit: String = DistanceUnits.KM): DistanceRange =
      DistanceRange(value, value, unit, DistanceAccuracy.EXACT)
  }
}

/**
 * 距离精度。
 *
 * - [EXACT]:确定值,`min == max`;
 * - [APPROXIMATE]:单点估计,知道大概是多少但不保证;
 * - [RANGE]:区间估计,`min < max`;
 * - [UNKNOWN]:知道有这么一段距离,但精度说不清 —— **不许改写成上面任何一种**。
 */
enum class DistanceAccuracy(val wire: String) {
  EXACT("exact"),
  APPROXIMATE("approximate"),
  RANGE("range"),
  UNKNOWN("unknown"),
  ;

  companion object {
    fun fromWire(raw: String?): DistanceAccuracy? =
      entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
  }
}

/**
 * 距离单位标准标识。只放**可换算**的公制/英制长度单位;
 * 「一箭之地」这种语义单位属于描述,不属于距离。
 */
object DistanceUnits {
  const val MM = "mm"
  const val CM = "cm"
  const val M = "m"
  const val KM = "km"
  const val MI = "mi"
  const val YD = "yd"
  const val FT = "ft"
  const val NMI = "nmi"

  val KNOWN = listOf(MM, CM, M, KM, MI, YD, FT, NMI)

  fun isValid(unit: String): Boolean = unit.trim().lowercase() in KNOWN
}
