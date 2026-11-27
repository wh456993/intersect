package com.reimei.intersect.data.gsp.validation

import com.reimei.intersect.data.gsp.GspFixtures
import com.reimei.intersect.data.gsp.model.Availability
import com.reimei.intersect.data.gsp.model.Boundary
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
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.SpatialPosition
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校验层的规则矩阵:每条规则的正例与反例都在这里。
 *
 * 断言只认**错误码**,不认文案 —— 文案会改,错误码是二期导入工具要按它分支处理的契约。
 */
class GspValidatorTest {

  private fun validate(map: MapData) = GspValidator.validate(map)

  private fun codes(result: GspValidationResult) = result.errors.map { it.code }

  private fun warns(result: GspValidationResult) = result.warnings.map { it.code }

  // —— 正例 ——

  @Test
  fun `规范样例完全通过校验`() {
    val result = validate(GspFixtures.sampleMap())
    assertTrue("样例不应有错误:${result.summary()}", result.valid)
    assertTrue("样例不应有警告:${result.summary()}", result.warnings.isEmpty())
  }

  @Test
  fun `空地图通过校验`() {
    val empty = MapData.create(
      mapId = com.reimei.intersect.data.gsp.model.MapId("empty"),
      name = "空地图",
      now = GspFixtures.NOW,
    )
    assertTrue(validate(empty).valid)
  }

  // —— 1. 基础字段 ——

  @Test
  fun `不支持的规范版本是错误`() {
    val result = validate(GspFixtures.sampleMap().copy(schemaVersion = "2.0.0"))
    assertFalse(result.valid)
    assertTrue("SCHEMA_VERSION_UNSUPPORTED" in codes(result))
  }

  @Test
  fun `时间格式非法是错误`() {
    val result = validate(GspFixtures.sampleMap().copy(createdAt = "2026/11/22 00:00"))
    assertFalse(result.valid)
    assertTrue("TIMESTAMP_INVALID" in codes(result))
  }

  @Test
  fun `updatedAt 早于 createdAt 只是警告`() {
    // 设备时钟被回拨时也不能把人卡死在「永远保存失败」
    val result = validate(
      GspFixtures.sampleMap().copy(createdAt = "2026-11-22T02:00:00Z", updatedAt = "2026-11-22T01:00:00Z"),
    )
    assertTrue(result.valid)
    assertTrue("TIMESTAMP_ORDER" in warns(result))
  }

  @Test
  fun `地点缺来源是错误`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(source = DataSource(""))),
      ),
    )
    assertFalse(result.valid)
    assertTrue("SOURCE_REQUIRED" in codes(result))
    assertEquals(listOf("forest"), result.affectedIds)
  }

  @Test
  fun `未知来源类型只是警告`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(source = DataSource("dronescan"))),
      ),
    )
    assertTrue(result.valid)
    assertTrue("SOURCE_UNKNOWN_TYPE" in warns(result))
  }

  // —— 2. 引用 ——

  @Test
  fun `上级地点不存在是错误`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(parentId = LocationId("nowhere"))),
      ),
    )
    assertFalse(result.valid)
    assertTrue("LOCATION_PARENT_UNKNOWN" in codes(result))
  }

  @Test
  fun `上级指向自己是错误`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(parentId = LocationId("forest"))),
      ),
    )
    assertTrue("LOCATION_PARENT_SELF" in codes(result))
  }

  @Test
  fun `通行限制引用不存在的地点报错`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        travelConstraints = listOf(GspFixtures.constraint().copy(toLocationId = LocationId("atlantis"))),
      ),
    )
    assertTrue("CONSTRAINT_REF_UNKNOWN" in codes(result))
  }

  // —— 3. 空间 ——

  @Test
  fun `经纬度越界是错误`() {
    val lat = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(position = SpatialPosition.geo(95.0, 10.0))),
      ),
    )
    assertTrue("LOCATION_POSITION_RANGE" in codes(lat))

    val lon = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(position = SpatialPosition.geo(10.0, 200.0))),
      ),
    )
    assertTrue("LOCATION_POSITION_RANGE" in codes(lon))
  }

  @Test
  fun `边界顶点少于三个只是警告且不会自动补点`() {
    val boundary = Boundary.of(SpatialPosition.geo(1.0, 1.0), SpatialPosition.geo(2.0, 2.0))
    val location = GspFixtures.forest().copy(boundary = boundary)
    val result = validate(GspFixtures.minimalMap().copy(locations = listOf(location)))
    assertTrue(result.valid)
    assertTrue("LOCATION_BOUNDARY_TOO_FEW_POINTS" in warns(result))
    assertEquals(2, location.boundary?.points?.size)
  }

  @Test
  fun `精度 exact 但上下界不等是错误`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange(1.0, 5.0, "km", DistanceAccuracy.EXACT),
          ),
        ),
      ),
    )
    assertTrue("DISTANCE_EXACT_IMPLAUSIBLE" in codes(result))
  }

  @Test
  fun `精度 range 但上下界相等只是警告`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange(5.0, 5.0, "km", DistanceAccuracy.RANGE),
          ),
        ),
      ),
    )
    assertTrue(result.valid)
    assertTrue("DISTANCE_RANGE_SINGLE" in warns(result))
  }

  @Test
  fun `距离上下界颠倒与未知单位是错误`() {
    val inverted = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange(9.0, 1.0, "km", DistanceAccuracy.RANGE),
          ),
        ),
      ),
    )
    assertTrue("DISTANCE_RANGE_INVERTED" in codes(inverted))

    val badUnit = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange(1.0, 2.0, "里", DistanceAccuracy.RANGE),
          ),
        ),
      ),
    )
    assertTrue("DISTANCE_UNIT_UNKNOWN" in codes(badUnit))
  }

  @Test
  fun `同区域却记录距离是警告`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(direction = Direction.SAME_AREA),
        ),
      ),
    )
    assertTrue(result.valid)
    assertTrue("SAME_AREA_WITH_DISTANCE" in warns(result))
  }

  // —— 4. 语义 ——

  @Test
  fun `AI 来源标成高可信是警告`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(
          GspFixtures.forest().copy(
            source = DataSource(DataSourceTypes.AI_INFERRED),
            confidence = Confidence(ConfidenceLevel.HIGH),
          ),
        ),
        relations = emptyList(),
      ),
    )
    assertTrue(result.valid)
    assertTrue("AI_SOURCE_HIGH_CONFIDENCE" in warns(result))
  }

  @Test
  fun `空间距离与路线距离可能混淆时给出提示`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange.exact(5.0),
          ),
        ),
        travelConstraints = listOf(GspFixtures.constraint()),
      ),
    )
    assertTrue(result.valid)
    assertTrue("SPATIAL_NOT_ROUTE_DISTANCE" in warns(result))
  }

  @Test
  fun `通行方式为空是错误未知方式只是警告`() {
    val blank = validate(
      GspFixtures.minimalMap().copy(
        travelConstraints = listOf(GspFixtures.constraint().copy(mode = " ")),
      ),
    )
    assertTrue("CONSTRAINT_MODE_REQUIRED" in codes(blank))

    val unknown = validate(
      GspFixtures.minimalMap().copy(
        travelConstraints = listOf(GspFixtures.constraint().copy(mode = "teleport")),
      ),
    )
    assertTrue(unknown.valid)
    assertTrue("CONSTRAINT_MODE_UNKNOWN" in warns(unknown))
  }

  @Test
  fun `unknown 通行状态不会被打成警告也不会被改写`() {
    val constraint = GspFixtures.constraint().copy(availability = Availability.UNKNOWN)
    val map = GspFixtures.minimalMap().copy(travelConstraints = listOf(constraint))
    val result = validate(map)
    assertTrue(result.valid)
    assertEquals("校验器不许改动数据", Availability.UNKNOWN, map.travelConstraints.first().availability)
    assertTrue(
      "unknown 是正常状态,不该被当成问题报出来",
      result.warnings.none { it.message.contains("通行") },
    )
  }

  @Test
  fun `置信度打分越界是警告`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(GspFixtures.forest().copy(confidence = Confidence(ConfidenceLevel.HIGH, 3.5))),
      ),
    )
    assertTrue("CONFIDENCE_SCORE_RANGE" in warns(result))
  }

  @Test
  fun `非有限数值一律是错误`() {
    // NaN/Infinity 能穿过所有 < > 比较,不显式挡就会写出一份再也读不回来的文件
    val nanScore = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(
          GspFixtures.forest().copy(confidence = Confidence(ConfidenceLevel.HIGH, Double.NaN)),
        ),
      ),
    )
    assertFalse(nanScore.valid)
    assertTrue("CONFIDENCE_SCORE_NOT_FINITE" in codes(nanScore))

    val nanDistance = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(
          GspFixtures.relation().copy(
            spatialDistance = DistanceRange(Double.POSITIVE_INFINITY, 5.0, "km", DistanceAccuracy.UNKNOWN),
          ),
        ),
      ),
    )
    assertFalse(nanDistance.valid)
    assertTrue("DISTANCE_NOT_FINITE" in codes(nanDistance))

    val nanPosition = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(
          GspFixtures.forest().copy(position = SpatialPosition(31.0, 121.0, Double.NaN, 5.0)),
        ),
      ),
    )
    assertFalse(nanPosition.valid)
    assertTrue("LOCATION_POSITION_RANGE" in codes(nanPosition))
  }

  @Test
  fun `平面坐标为负是错误`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(
          GspFixtures.forest().copy(position = SpatialPosition.planar(-1.0, 20.0, "screen")),
        ),
      ),
    )
    assertFalse(result.valid)
    assertTrue("LOCATION_POSITION_RANGE" in codes(result))
  }

  @Test
  fun `AI 来源大小写不同也能识别`() {
    val result = validate(
      GspFixtures.minimalMap().copy(
        locations = listOf(
          GspFixtures.forest().copy(
            source = DataSource("AI_Inferred"),
            confidence = Confidence(ConfidenceLevel.HIGH),
          ),
        ),
      ),
    )
    assertTrue("AI_SOURCE_HIGH_CONFIDENCE" in warns(result))
    assertTrue("规范化后不该再报未知来源", "SOURCE_UNKNOWN_TYPE" !in warns(result))
  }

  @Test
  fun `同一对地点同一方向重复关系是警告`() {
    val relation = GspFixtures.relation()
    val result = validate(
      GspFixtures.minimalMap().copy(
        relations = listOf(relation, relation.copy(relationId = com.reimei.intersect.data.gsp.model.RelationId("r2"))),
      ),
    )
    assertTrue(result.valid)
    assertTrue("RELATION_DUPLICATE" in warns(result))
  }

  @Test
  fun `解析阶段的降级提示会并进校验报告`() {
    val result = GspValidator.validate(GspFixtures.sampleMap(), listOf("locations[0].type: 未知取值"))
    assertTrue(result.valid)
    assertTrue(result.warnings.any { it.code == "DECODE_WARNING" })
  }

  @Test
  fun `affectedIds 只收集出问题的实体且去重`() {
    val dup = GspFixtures.forest()
    val result = validate(
      GspFixtures.minimalMap().copy(locations = listOf(dup, dup)),
    )
    assertFalse(result.valid)
    assertEquals(listOf("forest"), result.affectedIds)
  }

  @Test
  fun `元数据空键是警告`() {
    val result = validate(GspFixtures.sampleMap().copy(metadata = mapOf("" to "x")))
    assertTrue("METADATA_KEY_BLANK" in warns(result))
  }

  @Test
  fun `校验器是纯函数不改动入参`() {
    val map = GspFixtures.sampleMap()
    val snapshot = GspFixtures.sampleMap()
    GspValidator.validate(map)
    assertEquals(snapshot, map)
  }
}
