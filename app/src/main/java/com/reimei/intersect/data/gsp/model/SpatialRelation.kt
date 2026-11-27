package com.reimei.intersect.data.gsp.model

/**
 * 两个地点之间的**纯空间**关系:方向 + 空间距离。**不是路线**:没有途经点、没有通行时间,
 * 也不代表「能走」——能不能走是 [TravelConstraint] 的事,两者独立存储,互不推导。
 *
 * [spatialDistance] 可空:`null` 表示**完全不知道有多远**(T11「未知距离正常保存」)。
 * 它与 `accuracy = unknown` 的区别是「有没有任何估计」,校验器不把 null 当错误。
 * 特别注意:方向未知时不会去算方向,距离未知时不会去估距离。
 */
data class SpatialRelation(
  val relationId: RelationId,
  val fromLocationId: LocationId,
  val toLocationId: LocationId,
  val direction: Direction = Direction.UNKNOWN,
  val spatialDistance: DistanceRange? = null,
  val source: DataSource = DataSource.manual(),
  val confidence: Confidence = Confidence.UNKNOWN,
)

/** 方位。八向 + 「同一片区域」+ 「未知」;未知**不等价于**同区域。 */
enum class Direction(val wire: String) {
  NORTH("north"),
  NORTHEAST("northeast"),
  EAST("east"),
  SOUTHEAST("southeast"),
  SOUTH("south"),
  SOUTHWEST("southwest"),
  WEST("west"),
  NORTHWEST("northwest"),
  SAME_AREA("same_area"),
  UNKNOWN("unknown"),
  ;

  companion object {
    fun fromWire(raw: String?): Direction? =
      entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
  }
}

/** 关系 id 的强类型包装。 */
@JvmInline
value class RelationId(val value: String) {
  override fun toString(): String = value
}
