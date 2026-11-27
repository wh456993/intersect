package com.reimei.intersect.data.gsp.model

/**
 * 通行限制:从 A 到 B **能不能走**(按交通方式分别记)。
 *
 * 三条硬约定:
 * 1. **没有通行信息就是 [Availability.UNKNOWN]**,不许因为「没写」就当成不可通行;
 * 2. `unknown` 不会被自动改写成 `available` 或 `unavailable`,也不会被二期寻路当成可走;
 * 3. 通行限制**不含**距离与时间:走多远看 [SpatialRelation.spatialDistance],走多久一期不算。
 *
 * [mode] 是自由文本 + [TravelModes] 常量,加一种交通工具不用升规范版本。
 */
data class TravelConstraint(
  val constraintId: ConstraintId,
  val fromLocationId: LocationId,
  val toLocationId: LocationId,
  val mode: String = TravelModes.OTHER,
  val availability: Availability = Availability.UNKNOWN,
  val reason: String? = null,
  val source: DataSource = DataSource.manual(),
  val confidence: Confidence = Confidence.UNKNOWN,
)

/** 通行可行性。 */
enum class Availability(val wire: String) {
  AVAILABLE("available"),
  UNAVAILABLE("unavailable"),
  UNKNOWN("unknown"),
  ;

  companion object {
    fun fromWire(raw: String?): Availability? =
      entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
  }
}

/** 交通方式初始取值;不认识的字符串照样能存,只在校验时给 warning。 */
object TravelModes {
  const val WALKING = "walking"
  const val VEHICLE = "vehicle"
  const val AIRCRAFT = "aircraft"
  const val BOAT = "boat"
  const val OTHER = "other"

  val KNOWN = listOf(WALKING, VEHICLE, AIRCRAFT, BOAT, OTHER)

  /** 规范化:大小写与首尾空白不影响判断。 */
  fun canonical(mode: String): String = mode.trim().lowercase()

  fun isValid(mode: String): Boolean = canonical(mode) in KNOWN
}

/** 通行限制 id 的强类型包装。 */
@JvmInline
value class ConstraintId(val value: String) {
  override fun toString(): String = value
}
