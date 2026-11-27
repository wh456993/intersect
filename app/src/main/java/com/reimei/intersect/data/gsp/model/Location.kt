package com.reimei.intersect.data.gsp.model

/**
 * 一个地点。[type] 是粗分类(枚举),[subtype] 是自由文本的细分(如 `forest` / `military_base`):
 * 枚举只放**稳定的、二期算法要分支处理的**类别,细分留给数据本身,加细分不用升版本号。
 *
 * [parentId] 表达「属于哪个上级区域」,只存一层引用、不做环检测以外的推断;
 * 校验器会查它指向的地点是否存在,以及会不会自己指自己。
 */
data class Location(
  val id: LocationId,
  val name: String,
  val aliases: List<String> = emptyList(),
  val type: LocationType = LocationType.OTHER,
  val subtype: String? = null,
  val parentId: LocationId? = null,
  val description: String? = null,
  val position: SpatialPosition? = null,
  val boundary: Boundary? = null,
  val source: DataSource = DataSource.manual(),
  val confidence: Confidence = Confidence.UNKNOWN,
)

/** 地点粗分类。字符串是**存储/交换用的线上值**,改它等于改规范。 */
enum class LocationType(val wire: String) {
  REGION("region"),
  TERRAIN("terrain"),
  POI("poi"),
  SETTLEMENT("settlement"),
  FACILITY("facility"),
  OTHER("other"),
  ;

  companion object {
    fun fromWire(raw: String?): LocationType? =
      entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
  }
}

/** 地点 id 的强类型包装。 */
@JvmInline
value class LocationId(val value: String) {
  override fun toString(): String = value
}
