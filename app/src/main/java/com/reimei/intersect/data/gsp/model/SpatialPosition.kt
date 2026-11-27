package com.reimei.intersect.data.gsp.model

/**
 * 地点位置。**全部字段可空**:一期不强制任何地点带坐标——手写的地点、从文字背景里抽出来的地点
 * 本来就没有坐标,给它们补一个 (0,0) 会让二期算出「所有地点都在同一个点」。
 *
 * 两套坐标系并存且互不换算:
 * - [latitude] / [longitude]:WGS-84 经纬度,来自真实世界地图导入;
 * - [x] / [y]:游戏/虚构地图的平面坐标,含义由 [projection] 说明(如 `screen_1024x768`)。
 *
 * 校验只查取值范围(纬度 ±90、经度 ±180、平面坐标非负),**不做任何换算或推断**。
 */
data class SpatialPosition(
  val latitude: Double? = null,
  val longitude: Double? = null,
  val x: Double? = null,
  val y: Double? = null,
  val projection: String? = null,
) {
  val hasGeo: Boolean get() = latitude != null && longitude != null

  val hasPlanar: Boolean get() = x != null && y != null

  /** 有没有任何可用的位置信息(只有投影名不算)。 */
  val isEmpty: Boolean get() = !hasGeo && !hasPlanar

  companion object {
    fun geo(latitude: Double, longitude: Double) = SpatialPosition(latitude, longitude)

    fun planar(x: Double, y: Double, projection: String? = null) =
      SpatialPosition(x = x, y = y, projection = projection)
  }
}

/**
 * 区域边界:一串顶点构成的环。一期只做**存取**,不做几何计算(不用 JTS,不算面积、不算包含关系)。
 *
 * 顶点少于三个的边界不是多边形,校验器给 warning 但**不会自动补点**
 * ——补一个点就是凭空造地图。
 */
data class Boundary(
  val points: List<SpatialPosition> = emptyList(),
  val description: String? = null,
) {
  val closedRing: Boolean
    get() = points.size >= 3 && points.first() == points.last()

  companion object {
    fun of(vararg points: SpatialPosition) = Boundary(points.toList())
  }
}
