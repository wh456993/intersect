package com.reimei.intersect.data.gsp.validation

import com.reimei.intersect.data.gsp.GspTime
import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.ConfidenceLevel
import com.reimei.intersect.data.gsp.model.DataSourceTypes
import com.reimei.intersect.data.gsp.model.Direction
import com.reimei.intersect.data.gsp.model.DistanceAccuracy
import com.reimei.intersect.data.gsp.model.DistanceRange
import com.reimei.intersect.data.gsp.model.DistanceUnits
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationType
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.SpatialPosition
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.model.TravelModes
import com.reimei.intersect.data.gsp.schema.GspSchema
import com.reimei.intersect.data.gsp.schema.SchemaCheck

/**
 * 结构 + 引用 + 空间 + 语义四组校验,全部是**纯函数**(不读盘、不联网、不改入参)。
 *
 * 设计原则:**只报告,不修正**。校验器绝不补坐标、不补距离、不把 `unknown` 改成 `unavailable`、
 * 不把重复 id 改成 `id_2` —— 自动修正会把「数据有问题」变成「数据看起来没问题」,
 * 而二期算路只要吃到一次被篡改的事实就会给出荒谬的结论。
 *
 * 这个对象也被仓储层当作写入门禁:任何 CRUD 在落盘前都跑一遍,不通过就整体拒绝(一个字节都不写)。
 */
object GspValidator {

  /** 允许的置信度打分区间。 */
  private val SCORE_RANGE = 0.0..1.0

  /**
   * 完整校验。
   *
   * @param decodeWarnings 解析阶段收集到的退化提示(未知枚举、忽略的字段等),
   *   原样并进 warnings —— 读取宽容但**必须可见**。
   */
  fun validate(
    map: MapData,
    decodeWarnings: List<String> = emptyList(),
    migrations: List<com.reimei.intersect.data.gsp.schema.MapMigration> = GspSchema.MIGRATIONS,
  ): GspValidationResult {
    val errors = mutableListOf<GspIssue>()
    val warnings = decodeWarnings.mapTo(mutableListOf()) { GspIssue("DECODE_WARNING", it) }

    validateEnvelope(map, migrations, errors, warnings)

    val locationIds = map.locations.map { it.id }.toSet()
    map.locations.forEach { validateLocation(it, locationIds, errors, warnings) }
    map.relations.forEach { validateRelation(map, it, locationIds, errors, warnings) }
    map.travelConstraints.forEach { validateConstraint(it, locationIds, errors, warnings) }

    validateDuplicates(map, errors, warnings)
    validateMetadata(map, warnings)

    return GspValidationResult(errors.distinct(), warnings.distinct())
  }

  // —— 1. 基础字段 ——

  private fun validateEnvelope(
    map: MapData,
    migrations: List<com.reimei.intersect.data.gsp.schema.MapMigration>,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    val mapId = map.mapId.value.trim()
    if (mapId.isEmpty()) errors += issue("MAP_ID_REQUIRED", "地图缺少 mapId", null)
    if (map.name.isBlank()) warnings += issue("MAP_NAME_MISSING", "地图缺少名称", mapId)

    when (val check = GspSchema.check(map.schemaVersion, migrations)) {
      is SchemaCheck.Supported -> Unit
      is SchemaCheck.NeedsMigration -> warnings += issue(
        "SCHEMA_MIGRATION_PENDING",
        "文档版本 ${check.from} 需要迁移到 ${check.to}",
        mapId,
      )

      is SchemaCheck.Unsupported -> errors += issue(
        "SCHEMA_VERSION_UNSUPPORTED",
        "不支持的规范版本 '${map.schemaVersion}':${check.reason}",
        mapId,
      )
    }

    if (!GspTime.isValid(map.createdAt)) {
      errors += issue("TIMESTAMP_INVALID", "createdAt 不是合法的 ISO-8601 时间:'${map.createdAt}'", mapId)
    }
    if (!GspTime.isValid(map.updatedAt)) {
      errors += issue("TIMESTAMP_INVALID", "updatedAt 不是合法的 ISO-8601 时间:'${map.updatedAt}'", mapId)
    }
    val created = GspTime.parse(map.createdAt)
    val updated = GspTime.parse(map.updatedAt)
    if (created != null && updated != null && updated < created) {
      // 只是 warning:设备时钟回拨过也照样得能写,别把人卡死在「永远保存失败」上
      warnings += issue("TIMESTAMP_ORDER", "updatedAt 早于 createdAt(设备时钟可能被回拨过)", mapId)
    }
  }

  // —— 2+3. 地点:基础字段、坐标范围、边界、来源与置信度 ——

  private fun validateLocation(
    location: Location,
    locationIds: Set<com.reimei.intersect.data.gsp.model.LocationId>,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    val id = location.id.value
    if (id.isBlank()) {
      errors += issue("LOCATION_ID_REQUIRED", "存在没有 id 的地点", null)
    }
    if (location.name.isBlank()) {
      warnings += issue("LOCATION_NAME_MISSING", "地点没有名称", id)
    }
    if (location.type == LocationType.OTHER && location.subtype.isNullOrBlank()) {
      warnings += issue("LOCATION_TYPE_VAGUE", "地点类型为 other 且没有 subtype,二期无法分类", id)
    }

    val parentId = location.parentId
    if (parentId != null) {
      if (parentId.value == id) {
        errors += issue("LOCATION_PARENT_SELF", "地点的上级指向自己", id)
      } else if (parentId !in locationIds) {
        errors += issue("LOCATION_PARENT_UNKNOWN", "上级地点 '${parentId.value}' 不存在", id)
      }
    }

    location.position?.let { position ->
      positionError(position)?.let { reason ->
        errors += issue("LOCATION_POSITION_RANGE", "坐标超出合法范围:$reason", id)
      }
    }
    location.boundary?.let { boundary ->
      if (boundary.points.size in 1..2) {
        warnings += issue(
          "LOCATION_BOUNDARY_TOO_FEW_POINTS",
          "边界只有 ${boundary.points.size} 个顶点,不构成多边形(不会自动补点)",
          id,
        )
      }
      boundary.points.forEach { point ->
        positionError(point)?.let { reason ->
          errors += issue("LOCATION_POSITION_RANGE", "边界顶点坐标超出合法范围:$reason", id)
        }
      }
    }

    validateSource(location.source.type, location.confidence.level, id, errors, warnings)
    validateConfidenceScore(location.confidence.score, id, errors, warnings)
  }

  /**
   * 坐标合法性:纬度 ±90、经度 ±180、平面坐标非负,并且**一律不许是 NaN/Infinity**
   * (非有限值在比较里全为 false,不显式挡就会被当成合法值,落盘后文件直接读不回来)。
   * 只查给定的那几项,不要求经纬成对。
   */
  private fun positionError(position: SpatialPosition): String? {
    val values = listOf(
      "纬度" to position.latitude,
      "经度" to position.longitude,
      "x" to position.x,
      "y" to position.y,
    )
    values.forEach { (name, value) ->
      if (value != null && !value.isFinite()) return "$name 不是有限数($value)"
    }
    val latitude = position.latitude
    if (latitude != null && (latitude < -90.0 || latitude > 90.0)) {
      return "纬度 $latitude 不在 ±90 之间"
    }
    val longitude = position.longitude
    if (longitude != null && (longitude < -180.0 || longitude > 180.0)) {
      return "经度 $longitude 不在 ±180 之间"
    }
    val x = position.x
    if (x != null && x < 0.0) return "平面坐标 x 为负($x)"
    val y = position.y
    if (y != null && y < 0.0) return "平面坐标 y 为负($y)"
    return null
  }

  private fun validateSource(
    type: String,
    level: ConfidenceLevel,
    id: String,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    if (type.isBlank()) {
      errors += issue("SOURCE_REQUIRED", "缺少数据来源(source.type 为空)", id)
      return
    }
    if (!DataSourceTypes.isKnown(type)) {
      warnings += issue("SOURCE_UNKNOWN_TYPE", "未知来源类型 '$type'(可扩展,不阻断)", id)
    }
    if (DataSourceTypes.isAi(type) && level == ConfidenceLevel.HIGH) {
      // AI 推断结果不能直接当成确定地图事实
      warnings += issue(
        "AI_SOURCE_HIGH_CONFIDENCE",
        "AI 推断来源被标成高可信,该数据不应直接作为确定事实",
        id,
      )
    }
  }

  // —— 2+3. 空间关系 ——

  private fun validateRelation(
    map: MapData,
    relation: com.reimei.intersect.data.gsp.model.SpatialRelation,
    locationIds: Set<com.reimei.intersect.data.gsp.model.LocationId>,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    val id = relation.relationId.value
    if (id.isBlank()) errors += issue("RELATION_ID_REQUIRED", "存在没有 relationId 的空间关系", null)
    val path = "${relation.fromLocationId.value}→${relation.toLocationId.value}"

    if (relation.fromLocationId !in locationIds) {
      errors += issue("RELATION_REF_UNKNOWN", "出发地点 '${relation.fromLocationId.value}' 不存在($path)", id)
    }
    if (relation.toLocationId !in locationIds) {
      errors += issue("RELATION_REF_UNKNOWN", "到达地点 '${relation.toLocationId.value}' 不存在($path)", id)
    }
    if (relation.fromLocationId == relation.toLocationId && relation.fromLocationId.value.isNotBlank()) {
      warnings += issue("RELATION_SELF", "空间关系的起点与终点是同一个地点($path)", id)
    }

    validateSource(relation.source.type, relation.confidence.level, id, errors, warnings)
    validateConfidenceScore(relation.confidence.score, id, errors, warnings)

    val distance = relation.spatialDistance
    if (distance == null) {
      // 一期允许「不知道有多远」;只是提示,不阻断
      warnings += issue("DISTANCE_MISSING", "空间关系没有距离信息($path)", id)
      return
    }
    validateDistance(distance, id, path, errors, warnings)
    if (relation.direction == Direction.SAME_AREA && distance.max > 0.0) {
      warnings += issue("SAME_AREA_WITH_DISTANCE", "方向标记为同一片区域却记录了距离($path)", id)
    }
    // 语义提醒:这里存的是空间距离,不是路线距离
    if (map.travelConstraints.any { sameEndpoints(it, relation) } && distance.accuracy == DistanceAccuracy.EXACT) {
      warnings += issue(
        "SPATIAL_NOT_ROUTE_DISTANCE",
        "同一对地点既有通行限制又有精确空间距离:空间距离不等于路线距离,二期不得直接当行程距离用($path)",
        id,
      )
    }
  }

  private fun sameEndpoints(
    constraint: TravelConstraint,
    relation: com.reimei.intersect.data.gsp.model.SpatialRelation,
  ): Boolean = constraint.fromLocationId == relation.fromLocationId &&
    constraint.toLocationId == relation.toLocationId

  private fun validateDistance(
    distance: DistanceRange,
    id: String,
    path: String,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    if (!distance.min.isFinite() || !distance.max.isFinite()) {
      // NaN/Infinity 能穿过所有 <、> 比较,必须在比较之前挡住
      errors += issue("DISTANCE_NOT_FINITE", "距离含非有限值(${distance.min}~${distance.max})($path)", id)
      return
    }
    if (distance.min < 0.0) {
      errors += issue("DISTANCE_NEGATIVE", "距离下界为负(${distance.min})($path)", id)
    }
    if (distance.max < 0.0) {
      errors += issue("DISTANCE_NEGATIVE", "距离上界为负(${distance.max})($path)", id)
    }
    if (distance.min > distance.max) {
      errors += issue("DISTANCE_RANGE_INVERTED", "距离区间下界大于上界(${distance.min} > ${distance.max})($path)", id)
    }
    if (!DistanceUnits.isValid(distance.unit)) {
      errors += issue("DISTANCE_UNIT_UNKNOWN", "距离单位 '${distance.unit}' 不在标准单位里($path)", id)
    }
    when (distance.accuracy) {
      // 精度说「精确」就必须真的只有一个值,否则是伪装
      DistanceAccuracy.EXACT -> if (distance.min != distance.max) {
        errors += issue(
          "DISTANCE_EXACT_IMPLAUSIBLE",
          "精度标为 exact 但上下界不等(${distance.min}~${distance.max}),不能伪装成精确值($path)",
          id,
        )
      }

      DistanceAccuracy.RANGE -> if (distance.min == distance.max) {
        warnings += issue("DISTANCE_RANGE_SINGLE", "精度标为 range 但上下界相等(${distance.min})($path)", id)
      }

      DistanceAccuracy.APPROXIMATE, DistanceAccuracy.UNKNOWN -> Unit
    }
  }

  // —— 2+4. 通行限制 ——

  private fun validateConstraint(
    constraint: TravelConstraint,
    locationIds: Set<com.reimei.intersect.data.gsp.model.LocationId>,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    val id = constraint.constraintId.value
    if (id.isBlank()) errors += issue("CONSTRAINT_ID_REQUIRED", "存在没有 constraintId 的通行限制", null)
    val path = "${constraint.fromLocationId.value}→${constraint.toLocationId.value}"

    if (constraint.fromLocationId !in locationIds) {
      errors += issue("CONSTRAINT_REF_UNKNOWN", "出发地点 '${constraint.fromLocationId.value}' 不存在($path)", id)
    }
    if (constraint.toLocationId !in locationIds) {
      errors += issue("CONSTRAINT_REF_UNKNOWN", "到达地点 '${constraint.toLocationId.value}' 不存在($path)", id)
    }

    validateSource(constraint.source.type, constraint.confidence.level, id, errors, warnings)
    validateConfidenceScore(constraint.confidence.score, id, errors, warnings)

    if (constraint.mode.isBlank()) {
      errors += issue("CONSTRAINT_MODE_REQUIRED", "通行方式为空($path)", id)
    } else if (!TravelModes.isValid(constraint.mode)) {
      warnings += issue("CONSTRAINT_MODE_UNKNOWN", "未知通行方式 '${constraint.mode}'(可扩展,不阻断)", id)
    }
    if (constraint.availability == Availability.UNAVAILABLE && constraint.fromLocationId == constraint.toLocationId) {
      warnings += issue("CONSTRAINT_SELF_BLOCKED", "把地点自己标成了不可到达($path)", id)
    }
  }

  private fun validateConfidenceScore(
    score: Double?,
    id: String,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    if (score == null) return
    if (!score.isFinite()) {
      // 非有限值写成 JSON 会产出无法解析的文件,所以这里必须是 error,不能只记 warning
      errors += issue("CONFIDENCE_SCORE_NOT_FINITE", "置信度打分不是有限数($score)", id)
      return
    }
    if (score !in SCORE_RANGE) {
      warnings += issue("CONFIDENCE_SCORE_RANGE", "置信度打分 $score 不在 0~1 之间", id)
    }
  }

  // —— 唯一性 ——

  private fun validateDuplicates(
    map: MapData,
    errors: MutableList<GspIssue>,
    warnings: MutableList<GspIssue>,
  ) {
    map.locations.groupBy { it.id }.filterValues { it.size > 1 }.forEach { (id, dup) ->
      errors += issue("LOCATION_ID_DUPLICATE", "地点 id 重复 ${dup.size} 次", id.value)
    }
    map.relations.groupBy { it.relationId }.filterValues { it.size > 1 }.forEach { (id, dup) ->
      errors += issue("RELATION_ID_DUPLICATE", "空间关系 id 重复 ${dup.size} 次", id.value)
    }
    map.travelConstraints.groupBy { it.constraintId }.filterValues { it.size > 1 }.forEach { (id, dup) ->
      errors += issue("CONSTRAINT_ID_DUPLICATE", "通行限制 id 重复 ${dup.size} 次", id.value)
    }
    map.relations
      .groupBy { Triple(it.fromLocationId, it.toLocationId, it.direction) }
      .filterValues { it.size > 1 }
      .forEach { (key, dup) ->
        warnings += issue(
          "RELATION_DUPLICATE",
          "同一对地点同一方向有 ${dup.size} 条关系(${key.first}→${key.second})",
          dup.first().relationId.value,
        )
      }
    map.travelConstraints
      .groupBy { Triple(it.fromLocationId, it.toLocationId, TravelModes.canonical(it.mode)) }
      .filterValues { it.size > 1 }
      .forEach { (key, dup) ->
        warnings += issue(
          "CONSTRAINT_DUPLICATE",
          "同一对地点同一通行方式有 ${dup.size} 条限制(${key.first}→${key.second})",
          dup.first().constraintId.value,
        )
      }
  }

  private fun validateMetadata(map: MapData, warnings: MutableList<GspIssue>) {
    map.metadata.keys.filter { it.isBlank() }.forEach {
      warnings += issue("METADATA_KEY_BLANK", "元数据存在空键", map.mapId.value)
    }
  }

  private fun issue(code: String, message: String, affectedId: String?): GspIssue =
    GspIssue(code, message, affectedId)
}
