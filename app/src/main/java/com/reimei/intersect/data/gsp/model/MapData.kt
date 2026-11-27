package com.reimei.intersect.data.gsp.model

import com.reimei.intersect.data.gsp.schema.GspSchema

/**
 * 地图聚合根 —— GSP-Lite 一期唯一需要整体读写的对象。
 *
 * 一个 mapId 对应**一份完整的 JSON 文档**(见 [com.reimei.intersect.data.gsp.serialization.GspCodec]),
 * 地点 / 关系 / 通行限制都在同一份文档里:任何一次修改都是「整份重写 + 原子替换」,
 * 所以不存在「改了地点、关系表还指着旧 id」这种跨表半更新状态。
 *
 * 时间字段是**ISO-8601 文本**(`2026-11-22T00:00:00Z`)而不是 Long:库里要能直接给人看、
 * 给二期导入工具用,且换时区/换设备不会改变既有数据。生成用 [com.reimei.intersect.data.gsp.GspTime],
 * 合法性由 [com.reimei.intersect.data.gsp.validation.GspValidator] 校验。
 *
 * @param schemaVersion 规范版本,根对象必带;未知版本不会被静默兼容(见 [GspSchema])。
 * @param metadata 扩展元数据:一期只接受「字符串键 → 字符串值」,复杂结构留给下一版规范。
 */
data class MapData(
  val mapId: MapId,
  val name: String,
  val createdAt: String,
  val updatedAt: String,
  val schemaVersion: String = GspSchema.CURRENT,
  val description: String? = null,
  val locations: List<Location> = emptyList(),
  val relations: List<SpatialRelation> = emptyList(),
  val travelConstraints: List<TravelConstraint> = emptyList(),
  val metadata: Map<String, String> = emptyMap(),
) {
  fun location(id: LocationId): Location? = locations.firstOrNull { it.id == id }

  /** 与某个地点相关的全部空间关系(出发或到达)。 */
  fun relationsOf(id: LocationId): List<SpatialRelation> =
    relations.filter { it.fromLocationId == id || it.toLocationId == id }

  /** 与某个地点相关的全部通行限制(出发或到达)。 */
  fun constraintsOf(id: LocationId): List<TravelConstraint> =
    travelConstraints.filter { it.fromLocationId == id || it.toLocationId == id }

  companion object {
    /**
     * 造一份空地图:时间戳由调用方给(仓储层用同一个 [com.reimei.intersect.data.gsp.GspClock] 取当前时刻),
     * 这样单测里能钉死时间、断言逐字节相等。
     */
    fun create(
      mapId: MapId,
      name: String,
      now: String,
      description: String? = null,
      schemaVersion: String = GspSchema.CURRENT,
    ): MapData = MapData(
      mapId = mapId,
      name = name,
      createdAt = now,
      updatedAt = now,
      schemaVersion = schemaVersion,
      description = description,
    )
  }
}

/** 地图 id 的强类型包装:与 [LocationId] 等互不兼容,避免把地点 id 当地图 id 传错。 */
@JvmInline
value class MapId(val value: String) {
  override fun toString(): String = value
}
