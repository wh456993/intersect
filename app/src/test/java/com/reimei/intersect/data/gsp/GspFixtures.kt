package com.reimei.intersect.data.gsp

import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.Confidence
import com.reimei.intersect.data.gsp.model.ConfidenceLevel
import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.DataSource
import com.reimei.intersect.data.gsp.model.DataSourceTypes
import com.reimei.intersect.data.gsp.model.Direction
import com.reimei.intersect.data.gsp.model.DistanceAccuracy
import com.reimei.intersect.data.gsp.model.DistanceRange
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.LocationType
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.model.TravelModes

/**
 * GSP-Lite 测试夹具:规范里的**样例地图**原样搬进来,
 * 让「文档里的样例能读、能校验通过、能往返」这件事本身也是一条测试。
 */
object GspFixtures {

  const val NOW = "2026-11-22T00:00:00Z"
  const val LATER = "2026-11-22T01:30:00Z"

  val clock: GspClock = GspClock.fixed(NOW)

  val fixedClockLater: GspClock = GspClock.fixed(LATER)

  /** 规范样例 JSON(逐字来自任务书,缩进保留)。 */
  val SAMPLE_JSON = """
    {
      "schemaVersion": "1.0.0",
      "mapId": "game_world_001",
      "name": "测试游戏地图",
      "description": "GSP-Lite 测试地图",
      "createdAt": "2026-11-22T00:00:00Z",
      "updatedAt": "2026-11-22T00:00:00Z",
      "locations": [
        {
          "id": "forest",
          "name": "森林",
          "aliases": ["北部森林"],
          "type": "terrain",
          "subtype": "forest",
          "parentId": null,
          "description": "大型森林区域",
          "position": null,
          "boundary": null,
          "source": { "type": "map_import" },
          "confidence": { "level": "high", "score": null }
        },
        {
          "id": "military_base",
          "name": "军事基地",
          "aliases": [],
          "type": "facility",
          "subtype": "military_base",
          "parentId": null,
          "description": "军事设施区域",
          "position": null,
          "boundary": null,
          "source": { "type": "map_import" },
          "confidence": { "level": "high", "score": null }
        }
      ],
      "relations": [
        {
          "relationId": "relation_001",
          "fromLocationId": "military_base",
          "toLocationId": "forest",
          "direction": "north",
          "spatialDistance": {
            "min": 5,
            "max": 8,
            "unit": "km",
            "accuracy": "range"
          },
          "source": { "type": "estimated" },
          "confidence": { "level": "medium", "score": null }
        }
      ],
      "travelConstraints": [
        {
          "constraintId": "constraint_001",
          "fromLocationId": "military_base",
          "toLocationId": "forest",
          "mode": "walking",
          "availability": "available",
          "reason": null,
          "source": { "type": "manual" },
          "confidence": { "level": "medium", "score": null }
        }
      ],
      "metadata": {}
    }
  """.trimIndent()

  val MAP_ID = MapId("game_world_001")

  fun forest(): Location = Location(
    id = LocationId("forest"),
    name = "森林",
    aliases = listOf("北部森林"),
    type = LocationType.TERRAIN,
    subtype = "forest",
    description = "大型森林区域",
    source = DataSource(DataSourceTypes.MAP_IMPORT),
    confidence = Confidence(ConfidenceLevel.HIGH),
  )

  fun militaryBase(): Location = Location(
    id = LocationId("military_base"),
    name = "军事基地",
    type = LocationType.FACILITY,
    subtype = "military_base",
    description = "军事设施区域",
    source = DataSource(DataSourceTypes.MAP_IMPORT),
    confidence = Confidence(ConfidenceLevel.HIGH),
  )

  fun relation(): SpatialRelation = SpatialRelation(
    relationId = RelationId("relation_001"),
    fromLocationId = LocationId("military_base"),
    toLocationId = LocationId("forest"),
    direction = Direction.NORTH,
    spatialDistance = DistanceRange(
      min = 5.0,
      max = 8.0,
      unit = "km",
      accuracy = DistanceAccuracy.RANGE,
    ),
    source = DataSource(DataSourceTypes.ESTIMATED),
    confidence = Confidence(ConfidenceLevel.MEDIUM),
  )

  fun constraint(): TravelConstraint = TravelConstraint(
    constraintId = ConstraintId("constraint_001"),
    fromLocationId = LocationId("military_base"),
    toLocationId = LocationId("forest"),
    mode = TravelModes.WALKING,
    availability = Availability.AVAILABLE,
    source = DataSource.manual(),
    confidence = Confidence(ConfidenceLevel.MEDIUM),
  )

  /** 与 [SAMPLE_JSON] 完全等价的内存模型(用来断言「解码结果 == 手写模型」)。 */
  fun sampleMap(): MapData = MapData(
    mapId = MAP_ID,
    name = "测试游戏地图",
    createdAt = NOW,
    updatedAt = NOW,
    description = "GSP-Lite 测试地图",
    locations = listOf(forest(), militaryBase()),
    relations = listOf(relation()),
    travelConstraints = listOf(constraint()),
  )

  /** 只有两个地点、没有任何关系的空壳地图。 */
  fun minimalMap(mapId: String = "game_world_001"): MapData = MapData(
    mapId = MapId(mapId),
    name = "空地图",
    createdAt = NOW,
    updatedAt = NOW,
    locations = listOf(forest(), militaryBase()),
  )
}
