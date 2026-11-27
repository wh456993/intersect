package com.reimei.intersect.data.gsp.serialization

import com.reimei.intersect.data.gsp.GspException
import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.Boundary
import com.reimei.intersect.data.gsp.model.Confidence
import com.reimei.intersect.data.gsp.model.ConfidenceLevel
import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.DataSource
import com.reimei.intersect.data.gsp.model.Direction
import com.reimei.intersect.data.gsp.model.DistanceAccuracy
import com.reimei.intersect.data.gsp.model.DistanceRange
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.LocationType
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.model.SpatialPosition
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.model.TravelModes
import com.reimei.intersect.data.gsp.schema.GspSchema
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.doubleField
import com.reimei.intersect.data.time.jarr
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.strField
import kotlin.math.abs

/**
 * 一次解析的完整结果。
 *
 * [unreadable] 统计的是**读不出来、也无法在写回时保留**的内容处数:
 * 跳过整条实体(缺主键)、整表结构不对(`locations` 写成对象)、距离缺上下界、别名/元数据里的非字符串值。
 * 它和「未知字段(忽略)」「未知枚举值(退化成 unknown)」这类**无害退化**不是一回事 ——
 * 后者照常可写,前者一旦被整份覆盖写就等于把数据删了。
 *
 * 仓储层据此守门:[unreadable] 大于零的地图**拒绝写入**,只允许读。
 */
data class GspDecoded(
  val map: MapData,
  val warnings: List<String>,
  val unreadable: Int,
) {
  /** 有没有「读不出来的内容」(有的话不允许整份写回)。 */
  val hasLoss: Boolean get() = unreadable > 0
}

/**
 * 地图文档 ↔ JSON 的唯一入口。
 *
 * 复用时间子系统那套**纯 Kotlin** [Json](`data/time/MiniJson.kt`)而不是 `org.json`:
 * 本工程的单测全跑在 JVM 上,`android.jar` 里的 `org.json` 是空实现,
 * 用它写的序列化一行都测不到——而序列化恰恰是最需要往返断言的地方。
 *
 * 两条读写口径:
 * - **写**是确定的:字段顺序固定、整数距离不带 `.0`、可空字段显式写 `null`,
 *   同一份模型永远写出同一串字节(便于 diff 与二期做文件级比对);
 * - **读**是宽容的:未知字段忽略、未知枚举值退化成各自的 `unknown/other` 并记 warning、
 *   缺失的可选字段用默认值。**唯一不容忍的是坏 JSON 结构**,那会抛 [GspException.Format]。
 *
 * 宽容不等于静默:所有退化都写进 [GspDecoded.warnings];其中「读不出来」的那些还会被
 * 计进 [GspDecoded.unreadable],让仓储层能拒绝把残缺内容覆盖回磁盘。
 */
object GspCodec {

  private val MAP_KEYS = setOf(
    "schemaVersion", "mapId", "name", "description", "createdAt", "updatedAt",
    "locations", "relations", "travelConstraints", "metadata",
  )
  private val LOCATION_KEYS = setOf(
    "id", "name", "aliases", "type", "subtype", "parentId", "description",
    "position", "boundary", "source", "confidence",
  )
  private val RELATION_KEYS = setOf(
    "relationId", "fromLocationId", "toLocationId", "direction", "spatialDistance",
    "source", "confidence",
  )
  private val CONSTRAINT_KEYS = setOf(
    "constraintId", "fromLocationId", "toLocationId", "mode", "availability",
    "reason", "source", "confidence",
  )
  private val DISTANCE_KEYS = setOf("min", "max", "unit", "accuracy")
  private val POSITION_KEYS = setOf("latitude", "longitude", "x", "y", "projection")
  private val BOUNDARY_KEYS = setOf("points", "description")
  private val CONFIDENCE_KEYS = setOf("level", "score", "reasoning")

  // —— 写 ——

  /** 单行 JSON(传输/比对用)。 */
  fun encodeMap(map: MapData): String = encodeMapValue(map).encode()

  /** 缩进两格的 JSON(落盘用:出问题时人眼能直接看)。 */
  fun encodeMapPretty(map: MapData): String = pretty(encodeMapValue(map))

  fun encodeMapValue(map: MapData): JsonValue.Obj = jobj(
    "schemaVersion" to jstr(map.schemaVersion),
    "mapId" to jstr(map.mapId.value),
    "name" to jstr(map.name),
    "description" to (map.description?.let { jstr(it) } ?: JsonValue.Null),
    "createdAt" to jstr(map.createdAt),
    "updatedAt" to jstr(map.updatedAt),
    "locations" to jarr(map.locations.map(::encodeLocation)),
    "relations" to jarr(map.relations.map(::encodeRelation)),
    "travelConstraints" to jarr(map.travelConstraints.map(::encodeConstraint)),
    "metadata" to jobj(*map.metadata.map { (key, value) -> key to jstr(value) }.toTypedArray()),
  )

  private fun encodeLocation(location: Location): JsonValue.Obj = jobj(
    "id" to jstr(location.id.value),
    "name" to jstr(location.name),
    "aliases" to jarr(location.aliases.map { jstr(it) }),
    "type" to jstr(location.type.wire),
    "subtype" to (location.subtype?.let { jstr(it) } ?: JsonValue.Null),
    "parentId" to (location.parentId?.let { jstr(it.value) } ?: JsonValue.Null),
    "description" to (location.description?.let { jstr(it) } ?: JsonValue.Null),
    "position" to (location.position?.let(::encodePosition) ?: JsonValue.Null),
    "boundary" to (location.boundary?.let(::encodeBoundary) ?: JsonValue.Null),
    "source" to encodeSource(location.source),
    "confidence" to encodeConfidence(location.confidence),
  )

  private fun encodeRelation(relation: SpatialRelation): JsonValue.Obj = jobj(
    "relationId" to jstr(relation.relationId.value),
    "fromLocationId" to jstr(relation.fromLocationId.value),
    "toLocationId" to jstr(relation.toLocationId.value),
    "direction" to jstr(relation.direction.wire),
    "spatialDistance" to (relation.spatialDistance?.let(::encodeDistance) ?: JsonValue.Null),
    "source" to encodeSource(relation.source),
    "confidence" to encodeConfidence(relation.confidence),
  )

  private fun encodeConstraint(constraint: TravelConstraint): JsonValue.Obj = jobj(
    "constraintId" to jstr(constraint.constraintId.value),
    "fromLocationId" to jstr(constraint.fromLocationId.value),
    "toLocationId" to jstr(constraint.toLocationId.value),
    "mode" to jstr(constraint.mode),
    "availability" to jstr(constraint.availability.wire),
    "reason" to (constraint.reason?.let { jstr(it) } ?: JsonValue.Null),
    "source" to encodeSource(constraint.source),
    "confidence" to encodeConfidence(constraint.confidence),
  )

  private fun encodeDistance(distance: DistanceRange): JsonValue.Obj = jobj(
    "min" to num(distance.min),
    "max" to num(distance.max),
    "unit" to jstr(distance.unit),
    "accuracy" to jstr(distance.accuracy.wire),
  )

  private fun encodePosition(position: SpatialPosition): JsonValue.Obj = jobj(
    "latitude" to (position.latitude?.let { num(it) } ?: JsonValue.Null),
    "longitude" to (position.longitude?.let { num(it) } ?: JsonValue.Null),
    "x" to (position.x?.let { num(it) } ?: JsonValue.Null),
    "y" to (position.y?.let { num(it) } ?: JsonValue.Null),
    "projection" to (position.projection?.let { jstr(it) } ?: JsonValue.Null),
  )

  private fun encodeBoundary(boundary: Boundary): JsonValue.Obj = jobj(
    "points" to jarr(boundary.points.map(::encodePosition)),
    "description" to (boundary.description?.let { jstr(it) } ?: JsonValue.Null),
  )

  private fun encodeSource(source: DataSource): JsonValue.Obj = jobj("type" to jstr(source.type))

  private fun encodeConfidence(confidence: Confidence): JsonValue.Obj = jobj(
    "level" to jstr(confidence.level.wire),
    "score" to (confidence.score?.let { num(it) } ?: JsonValue.Null),
    "reasoning" to (confidence.reasoning?.let { jstr(it) } ?: JsonValue.Null),
  )

  /**
   * 数字写法:整数值写成 `5` 而不是 `5.0`。
   *
   * 与逻辑无关,纯粹为了**人读得懂**:规范样例里就是 `"min": 5`。
   * 解析回来仍然是 `Double`,模型相等性不受影响(`5.0 == 5.0`)。
   *
   * `NaN` / `Infinity` **直接拒绝**:它们写不进合法 JSON(MiniJson 解析器见到 `N`/`I` 就报错),
   * 真落盘了这张地图从此再也读不回来 —— 宁可写失败,也不能写出一份打不开的文件。
   */
  private fun num(value: Double): JsonValue {
    if (!value.isFinite()) {
      throw GspException.Format("数值 $value 不是有限数,不能写进 JSON")
    }
    if (abs(value) < 1e15 && value % 1.0 == 0.0) {
      return JsonValue.Num(value.toLong().toString())
    }
    return JsonValue.Num(value.toString())
  }

  // —— 读 ——

  /**
   * JSON 文本 → 地图。坏 JSON 抛 [GspException.Format];宽容退化写进 [warnings]。
   *
   * 注意:**这个入口不返回损失计数**。写入前的守门必须用 [decodeMapDetailed]
   * (否则「有内容读不出来」这件事会被当成正常文档写回去)。
   */
  fun decodeMap(text: String, warnings: MutableList<String> = mutableListOf()): MapData =
    decodeMapDetailed(text, warnings).map

  /** 带损失统计的解析(仓储层用的就是它)。 */
  fun decodeMapDetailed(
    text: String,
    warnings: MutableList<String> = mutableListOf(),
  ): GspDecoded {
    val root = try {
      Json.parse(text)
    } catch (e: IllegalArgumentException) {
      throw GspException.Format(e.message ?: "不是合法 JSON", e)
    }
    return decodeMapValueDetailed(root, warnings)
  }

  /** 同 [decodeMap]:不返回损失计数,写入前守门请用 [decodeMapValueDetailed]。 */
  fun decodeMapValue(root: JsonValue, warnings: MutableList<String> = mutableListOf()): MapData =
    decodeMapValueDetailed(root, warnings).map

  fun decodeMapValueDetailed(
    root: JsonValue,
    warnings: MutableList<String> = mutableListOf(),
  ): GspDecoded {
    val sink = Sink()
    val map = decodeMapWithSink(root, sink)
    warnings += sink.warnings
    return GspDecoded(map, sink.warnings.toList(), sink.unreadable)
  }

  /** 解析过程中的告警与「读不出来的内容」计数。 */
  private class Sink {
    val warnings = mutableListOf<String>()
    var unreadable = 0

    /** 只是退化(数据还在,写回时按本端认识的形式存)。 */
    fun warn(message: String) {
      warnings += message
    }

    /** 读不出来:内容会丢,写回前必须拦住。 */
    fun loss(message: String) {
      warnings += message
      unreadable++
    }
  }

  private fun decodeMapWithSink(root: JsonValue, sink: Sink): MapData {
    val obj = root as? JsonValue.Obj
      ?: throw GspException.Format("根对象不是 JSON object")
    warnUnknown(obj, MAP_KEYS, "map", sink)

    val mapId = obj.strField("mapId")?.trim().orEmpty()
    if (mapId.isEmpty()) throw GspException.Format("根对象缺少 mapId")

    val locations = obj.arrayField("locations", "map.locations", sink)
      .mapIndexedNotNull { index, value -> decodeLocation(value, "locations[$index]", sink) }
    val relations = obj.arrayField("relations", "map.relations", sink)
      .mapIndexedNotNull { index, value -> decodeRelation(value, "relations[$index]", sink) }
    val constraints = obj.arrayField("travelConstraints", "map.travelConstraints", sink)
      .mapIndexedNotNull { index, value ->
        decodeConstraint(value, "travelConstraints[$index]", sink)
      }

    val schemaVersion = obj.strField("schemaVersion")
    if (schemaVersion == null) {
      sink.warn("map.schemaVersion: 缺失,解析层按 ${GspSchema.CURRENT} 处理(仓储层会拒绝这种文档)")
    }

    return MapData(
      mapId = MapId(mapId),
      name = obj.strField("name").orEmpty(),
      createdAt = obj.strField("createdAt").orEmpty(),
      updatedAt = obj.strField("updatedAt").orEmpty(),
      schemaVersion = schemaVersion ?: GspSchema.CURRENT,
      description = obj.strField("description"),
      locations = locations,
      relations = relations,
      travelConstraints = constraints,
      metadata = decodeMetadata(obj.fieldOf("metadata"), sink),
    )
  }

  private fun decodeLocation(value: JsonValue, path: String, sink: Sink): Location? {
    val obj = value as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path: 不是对象,已跳过")
      return null
    }
    warnUnknown(obj, LOCATION_KEYS, path, sink)
    val id = obj.strField("id")?.trim().orEmpty()
    if (id.isEmpty()) {
      sink.loss("$path: 缺少 id,已跳过")
      return null
    }
    val aliases = obj.arrayField("aliases", "$path.aliases", sink)
      .mapNotNull { item ->
        val alias = (item as? JsonValue.Str)?.value?.trim()
        if (alias == null) sink.loss("$path.aliases: 存在非字符串项,已跳过该项")
        alias
      }
      .filter { it.isNotEmpty() }
    return Location(
      id = LocationId(id),
      name = obj.strField("name").orEmpty(),
      aliases = aliases,
      type = enumOf(
        obj.strField("type"), LocationType::fromWire, LocationType.OTHER,
        "$path.type", sink,
      ),
      subtype = obj.strField("subtype")?.takeIf { it.isNotBlank() },
      parentId = obj.strField("parentId")?.trim()?.takeIf { it.isNotEmpty() }?.let { LocationId(it) },
      description = obj.strField("description"),
      position = decodePosition(obj.fieldOf("position"), "$path.position", sink),
      boundary = decodeBoundary(obj.fieldOf("boundary"), "$path.boundary", sink),
      source = decodeSource(obj.fieldOf("source"), "$path.source", sink),
      confidence = decodeConfidence(obj.fieldOf("confidence"), "$path.confidence", sink),
    )
  }

  private fun decodeRelation(value: JsonValue, path: String, sink: Sink): SpatialRelation? {
    val obj = value as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path: 不是对象,已跳过")
      return null
    }
    warnUnknown(obj, RELATION_KEYS, path, sink)
    val id = obj.strField("relationId")?.trim().orEmpty()
    if (id.isEmpty()) {
      sink.loss("$path: 缺少 relationId,已跳过")
      return null
    }
    return SpatialRelation(
      relationId = RelationId(id),
      fromLocationId = LocationId(obj.strField("fromLocationId").orEmpty()),
      toLocationId = LocationId(obj.strField("toLocationId").orEmpty()),
      direction = enumOf(
        obj.strField("direction"), Direction::fromWire, Direction.UNKNOWN,
        "$path.direction", sink,
      ),
      spatialDistance = decodeDistance(obj, path, sink),
      source = decodeSource(obj.fieldOf("source"), "$path.source", sink),
      confidence = decodeConfidence(obj.fieldOf("confidence"), "$path.confidence", sink),
    )
  }

  private fun decodeConstraint(value: JsonValue, path: String, sink: Sink): TravelConstraint? {
    val obj = value as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path: 不是对象,已跳过")
      return null
    }
    warnUnknown(obj, CONSTRAINT_KEYS, path, sink)
    val id = obj.strField("constraintId")?.trim().orEmpty()
    if (id.isEmpty()) {
      sink.loss("$path: 缺少 constraintId,已跳过")
      return null
    }
    return TravelConstraint(
      constraintId = ConstraintId(id),
      fromLocationId = LocationId(obj.strField("fromLocationId").orEmpty()),
      toLocationId = LocationId(obj.strField("toLocationId").orEmpty()),
      mode = obj.strField("mode")?.trim()?.takeIf { it.isNotEmpty() } ?: TravelModes.OTHER,
      availability = enumOf(
        obj.strField("availability"), Availability::fromWire, Availability.UNKNOWN,
        "$path.availability", sink,
      ),
      reason = obj.strField("reason"),
      source = decodeSource(obj.fieldOf("source"), "$path.source", sink),
      confidence = decodeConfidence(obj.fieldOf("confidence"), "$path.confidence", sink),
    )
  }

  /**
   * 距离。
   *
   * - 缺 `min` / `max`:整段判为「无距离信息」并**计为损失**(不能补 0 —— 那是凭空造事实,
   *   也不能悄悄丢 —— 那等于把别人的数据删了,所以让仓储拒绝覆盖写)。
   * - 缺 `unit`:保留上下界、单位留空,校验器会报 `DISTANCE_UNIT_UNKNOWN` 把写入拦下来。
   *   补一个 `km` 等于把「5 里」当成「5 公里」,二期会直接算错,绝不能做。
   */
  private fun decodeDistance(relation: JsonValue.Obj, path: String, sink: Sink): DistanceRange? {
    val raw = relation.fieldOf("spatialDistance")
    if (raw == null || raw is JsonValue.Null) return null
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path.spatialDistance: 不是对象,内容无法读取")
      return null
    }
    warnUnknown(obj, DISTANCE_KEYS, "$path.spatialDistance", sink)
    val min = obj.doubleField("min")
    val max = obj.doubleField("max")
    if (min == null || max == null) {
      sink.loss("$path.spatialDistance: 缺少 min 或 max,内容无法读取")
      return null
    }
    if (!min.isFinite() || !max.isFinite()) {
      // 例如 1e999 会被解析成 Infinity:本端读不懂这个值,不能当成正常数字写回去
      sink.warn("$path.spatialDistance: 含非有限数值($min~$max),写入会被校验拦下")
    }
    val unit = obj.strField("unit")?.trim().orEmpty()
    if (unit.isEmpty()) {
      sink.warn("$path.spatialDistance: 缺少 unit(量纲不明),写入会被校验拦下,不会默认成 km")
    }
    return DistanceRange(
      min = min,
      max = max,
      unit = unit,
      accuracy = enumOf(
        obj.strField("accuracy"), DistanceAccuracy::fromWire, DistanceAccuracy.UNKNOWN,
        "$path.spatialDistance.accuracy", sink,
      ),
    )
  }

  private fun decodePosition(raw: JsonValue?, path: String, sink: Sink): SpatialPosition? {
    if (raw == null || raw is JsonValue.Null) return null
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path: 不是对象,内容无法读取")
      return null
    }
    warnUnknown(obj, POSITION_KEYS, path, sink)
    val position = SpatialPosition(
      latitude = obj.doubleField("latitude"),
      longitude = obj.doubleField("longitude"),
      x = obj.doubleField("x"),
      y = obj.doubleField("y"),
      projection = obj.strField("projection")?.takeIf { it.isNotBlank() },
    )
    // 一个字段都没有的空对象等于「没有位置」,不保留空壳
    return if (position.isEmpty && position.projection == null) null else position
  }

  private fun decodeBoundary(raw: JsonValue?, path: String, sink: Sink): Boundary? {
    if (raw == null || raw is JsonValue.Null) return null
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.loss("$path: 不是对象,内容无法读取")
      return null
    }
    warnUnknown(obj, BOUNDARY_KEYS, path, sink)
    val points = obj.arrayField("points", "$path.points", sink).mapIndexedNotNull { index, item ->
      decodePosition(item, "$path.points[$index]", sink)
    }
    val description = obj.strField("description")
    return if (points.isEmpty() && description == null) null else Boundary(points, description)
  }

  private fun decodeSource(raw: JsonValue?, path: String, sink: Sink): DataSource {
    if (raw == null || raw is JsonValue.Null) {
      sink.warn("$path: 缺少来源,按未知来源处理")
      return DataSource("")
    }
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.warn("$path: 不是对象,按未知来源处理")
      return DataSource("")
    }
    val type = obj.strField("type")?.trim().orEmpty()
    if (type.isEmpty()) sink.warn("$path: 来源类型为空")
    return DataSource(type)
  }

  private fun decodeConfidence(raw: JsonValue?, path: String, sink: Sink): Confidence {
    if (raw == null || raw is JsonValue.Null) return Confidence.UNKNOWN
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.warn("$path: 不是对象,按未知置信度处理")
      return Confidence.UNKNOWN
    }
    warnUnknown(obj, CONFIDENCE_KEYS, path, sink)
    return Confidence(
      level = enumOf(
        obj.strField("level"), ConfidenceLevel::fromWire, ConfidenceLevel.UNKNOWN,
        "$path.level", sink,
      ),
      score = obj.doubleField("score"),
      reasoning = obj.strField("reasoning"),
    )
  }

  private fun decodeMetadata(raw: JsonValue?, sink: Sink): Map<String, String> {
    if (raw == null || raw is JsonValue.Null) return emptyMap()
    val obj = raw as? JsonValue.Obj
    if (obj == null) {
      sink.loss("map.metadata: 不是对象,内容无法读取")
      return emptyMap()
    }
    val out = LinkedHashMap<String, String>()
    obj.keys().forEach { key ->
      val value = obj[key]
      if (value is JsonValue.Str) {
        out[key] = value.value
      } else {
        // 一期元数据只接受字符串值:丢掉的别的东西算损失,不能装作没发生
        sink.loss("map.metadata.$key: 一期元数据只接受字符串值,该键无法保留")
      }
    }
    return out
  }

  // —— 往返一致性 ——

  /** `encode` 之后再 `decode`,用于断言「写出去的东西读得回来」。 */
  fun roundTrip(map: MapData): MapData = decodeMap(encodeMap(map))

  /** 往返后是否与原模型完全相等(结构自检 / 二期导入前的守门)。 */
  fun verifyRoundTrip(map: MapData): Boolean =
    try {
      roundTrip(map) == map
    } catch (e: GspException) {
      false
    }

  // —— 缩进输出 ——

  /** 把 [JsonValue] 渲染成带缩进的多行文本(纯展示,不影响解析)。 */
  fun pretty(value: JsonValue, indent: String = "  "): String {
    val out = StringBuilder()
    writePretty(value, out, indent, 0)
    return out.toString()
  }

  private fun writePretty(value: JsonValue, out: StringBuilder, indent: String, depth: Int) {
    when (value) {
      is JsonValue.Obj -> {
        if (value.fields.isEmpty()) {
          out.append("{}")
          return
        }
        out.append("{\n")
        val entries = value.fields.entries.toList()
        entries.forEachIndexed { index, (key, item) ->
          out.append(indent.repeat(depth + 1))
          // 键也走 MiniJson 的引号转义:metadata 的键来自外部数据,
          // 里面出现控制字符时会把文件写成非法 JSON
          JsonValue.Str(key).writeTo(out)
          out.append(": ")
          writePretty(item, out, indent, depth + 1)
          if (index != entries.lastIndex) out.append(',')
          out.append('\n')
        }
        out.append(indent.repeat(depth)).append('}')
      }

      is JsonValue.Arr -> {
        if (value.items.isEmpty()) {
          out.append("[]")
          return
        }
        out.append("[\n")
        value.items.forEachIndexed { index, item ->
          out.append(indent.repeat(depth + 1))
          writePretty(item, out, indent, depth + 1)
          if (index != value.items.lastIndex) out.append(',')
          out.append('\n')
        }
        out.append(indent.repeat(depth)).append(']')
      }

      else -> value.writeTo(out)
    }
  }

  // —— 小工具 ——

  private fun JsonValue.fieldOf(name: String): JsonValue? = (this as? JsonValue.Obj)?.fields?.get(name)

  /**
   * 取数组字段。
   *
   * 键不存在或显式 `null` → 空表(没有数据,不算损失);
   * 键存在但不是数组 → 内容无从读取,记一条损失(整表都不能写回)。
   */
  private fun JsonValue.arrayField(name: String, path: String, sink: Sink): List<JsonValue> {
    val raw = (this as? JsonValue.Obj)?.fields?.get(name)
    if (raw == null || raw is JsonValue.Null) return emptyList()
    val arr = raw as? JsonValue.Arr
    if (arr == null) {
      sink.loss("$path: 不是数组,内容无法读取")
      return emptyList()
    }
    return arr.items
  }

  private fun warnUnknown(obj: JsonValue.Obj, known: Set<String>, path: String, sink: Sink) {
    obj.keys().filter { it !in known }.forEach { key ->
      sink.warn("$path.$key: 未知字段(已忽略,不影响解析)")
    }
  }

  private fun <T> enumOf(
    raw: String?,
    parse: (String?) -> T?,
    fallback: T,
    path: String,
    sink: Sink,
  ): T {
    if (raw == null) return fallback
    val parsed = parse(raw)
    if (parsed == null) sink.warn("$path: 未知取值 '$raw',按 $fallback 处理")
    return parsed ?: fallback
  }
}
