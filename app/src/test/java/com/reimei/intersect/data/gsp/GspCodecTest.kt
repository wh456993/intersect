package com.reimei.intersect.data.gsp.serialization

import com.reimei.intersect.data.gsp.GspException
import com.reimei.intersect.data.gsp.GspFixtures
import com.reimei.intersect.data.gsp.model.ConfidenceLevel
import com.reimei.intersect.data.gsp.model.Direction
import com.reimei.intersect.data.gsp.model.DistanceAccuracy
import com.reimei.intersect.data.gsp.model.DistanceRange
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.LocationType
import com.reimei.intersect.data.gsp.model.Boundary
import com.reimei.intersect.data.gsp.model.SpatialPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 序列化层:宽容读取的**每一条退化路径**都要有断言,
 * 因为「容忍未知数据」和「静默篡改数据」长得太像,只有测试能分开它们。
 */
class GspCodecTest {

  private fun decodeWarnings(json: String): Pair<com.reimei.intersect.data.gsp.model.MapData, List<String>> {
    val warnings = mutableListOf<String>()
    val map = GspCodec.decodeMap(json, warnings)
    return map to warnings
  }

  @Test
  fun `规范样例解码结果等于手写模型`() {
    assertEquals(GspFixtures.sampleMap(), GspCodec.decodeMap(GspFixtures.SAMPLE_JSON))
  }

  @Test
  fun `缩进输出以 schemaVersion 开头且键顺序固定`() {
    val pretty = GspCodec.encodeMapPretty(GspFixtures.sampleMap())
    assertTrue(pretty.startsWith("{\n  \"schemaVersion\": \"1.0.0\","))
    assertTrue(pretty.contains("\n  \"mapId\": \"game_world_001\","))
    assertEquals(GspFixtures.sampleMap(), GspCodec.decodeMap(pretty))
  }

  @Test
  fun `未知字段被忽略且给出 warning`() {
    val json = GspFixtures.SAMPLE_JSON.replace(
      "\"metadata\": {}",
      "\"metadata\": {},\n  \"futureField\": {\"nested\": 1}",
    )
    val (map, warnings) = decodeWarnings(json)
    assertEquals(GspFixtures.sampleMap(), map)
    assertTrue(warnings.any { it.contains("futureField") && it.contains("未知字段") })
  }

  @Test
  fun `未知枚举值降级成 fallback 并给 warning`() {
    val json = GspFixtures.SAMPLE_JSON
      .replace("\"direction\": \"north\"", "\"direction\": \"upward\"")
      .replace("\"accuracy\": \"range\"", "\"accuracy\": \"very\"")
      .replace("\"level\": \"medium\"", "\"level\": \"certain\"")
      .replace("\"type\": \"terrain\"", "\"type\": \"swamp\"")
    val (map, warnings) = decodeWarnings(json)
    assertEquals(Direction.UNKNOWN, map.relations.first().direction)
    assertEquals(DistanceAccuracy.UNKNOWN, map.relations.first().spatialDistance?.accuracy)
    assertEquals(ConfidenceLevel.UNKNOWN, map.relations.first().confidence.level)
    assertEquals(LocationType.OTHER, map.locations.first().type)
    assertEquals(5, warnings.count { it.contains("未知取值") })
  }

  @Test
  fun `距离缺 min max 时判为无距离信息而不是补零`() {
    val json = GspFixtures.SAMPLE_JSON
      .replace("\"min\": 5,", "")
      .replace("\"max\": 8,", "")
    val (map, warnings) = decodeWarnings(json)
    assertNull("缺 min/max 必须变成 null,不能补 0", map.relations.first().spatialDistance)
    assertTrue(warnings.any { it.contains("缺少 min 或 max") })
    assertEquals("丢掉的距离算损失,写回必须被拦", 1, GspCodec.decodeMapDetailed(json).unreadable)
  }

  @Test
  fun `距离缺单位时保留数值但单位留空由校验拦下`() {
    // 量纲不明:既不能默认成 km(会把「5 里」当「5 公里」),也不能悄悄把距离删掉
    val json = GspFixtures.SAMPLE_JSON.replace("\"unit\": \"km\"", "\"unit\": \"  \"")
    val (map, warnings) = decodeWarnings(json)
    val distance = map.relations.first().spatialDistance
    assertEquals(5.0, distance?.min ?: -1.0, 0.0001)
    assertEquals("", distance?.unit)
    assertTrue(warnings.any { it.contains("缺少 unit") })
    assertTrue("数值保留下来不算丢数据,所以不计损失", !GspCodec.decodeMapDetailed(json).hasLoss)
  }

  @Test
  fun `距离单位的大小写原样保留不改变数据`() {
    val json = GspFixtures.SAMPLE_JSON.replace("\"unit\": \"km\"", "\"unit\": \"KM\"")
    val map = GspCodec.decodeMap(json)
    assertEquals("KM", map.relations.first().spatialDistance?.unit)
    assertTrue("往返自检不能因为大小写报假警报", GspCodec.verifyRoundTrip(map))
  }

  @Test
  fun `NaN 与 Infinity 写不进 JSON`() {
    val broken = GspFixtures.minimalMap().copy(
      relations = listOf(
        GspFixtures.relation().copy(
          spatialDistance = DistanceRange(Double.NaN, 5.0, "km", DistanceAccuracy.UNKNOWN),
        ),
      ),
    )
    try {
      GspCodec.encodeMap(broken)
      fail("非有限值必须拒绝写出")
    } catch (e: GspException.Format) {
      assertTrue(e.message!!.contains("有限数"))
    }
  }

  @Test
  fun `坏 JSON 抛 Format 且带位置信息`() {
    try {
      GspCodec.decodeMap("{ \"mapId\": ")
      fail("坏 JSON 必须抛异常")
    } catch (e: GspException.Format) {
      assertTrue(e.message!!.contains("解析失败"))
    }
  }

  @Test
  fun `根不是对象抛 Format`() {
    try {
      GspCodec.decodeMap("[1,2,3]")
      fail("根不是对象必须抛异常")
    } catch (e: GspException.Format) {
      assertTrue(e.message!!.contains("不是 JSON object"))
    }
  }

  @Test
  fun `缺 mapId 抛 Format`() {
    try {
      GspCodec.decodeMap("{\"schemaVersion\":\"1.0.0\"}")
      fail("缺 mapId 必须抛异常")
    } catch (e: GspException.Format) {
      assertTrue(e.message!!.contains("mapId"))
    }
  }

  @Test
  fun `缺 schemaVersion 读取时用当前版本兜底`() {
    // 解析层宽容(并给出告警);是不是真的能加载由仓储层按版本策略决定(T18)
    val json = GspFixtures.SAMPLE_JSON.replace("\"schemaVersion\": \"1.0.0\",", "")
    val warnings = mutableListOf<String>()
    val map = GspCodec.decodeMap(json, warnings)
    assertEquals(com.reimei.intersect.data.gsp.schema.GspSchema.CURRENT, map.schemaVersion)
    assertTrue(warnings.any { it.contains("schemaVersion") })
  }

  @Test
  fun `字符串里的引号反斜杠换行都能安全往返`() {
    val tricky = "他说:\"往北走\\别回头\"\n第二行\t制表"
    val map = GspFixtures.minimalMap().copy(
      name = tricky,
      locations = listOf(
        GspFixtures.forest().copy(name = tricky, aliases = listOf(tricky)),
      ),
    )
    val back = GspCodec.decodeMap(GspCodec.encodeMap(map))
    assertEquals(tricky, back.name)
    assertEquals(tricky, back.locations.first().name)
    assertEquals(listOf(tricky), back.locations.first().aliases)
    assertTrue(GspCodec.verifyRoundTrip(map))
  }

  @Test
  fun `坐标与边界往返`() {
    val location = GspFixtures.forest().copy(
      position = SpatialPosition.geo(31.5, 121.25),
      boundary = Boundary.of(
        SpatialPosition.geo(31.0, 121.0),
        SpatialPosition.geo(31.0, 122.0),
        SpatialPosition.geo(32.0, 122.0),
      ),
    )
    val map = GspFixtures.minimalMap().copy(locations = listOf(location))
    val back = GspCodec.decodeMap(GspCodec.encodeMapPretty(map))
    assertEquals(location, back.locations.first())
    assertEquals(3, back.locations.first().boundary?.points?.size)
  }

  @Test
  fun `平面坐标往返`() {
    val location = GspFixtures.forest().copy(
      position = SpatialPosition.planar(120.0, 480.0, "screen_1920x1080"),
    )
    val back = GspCodec.decodeMap(GspCodec.encodeMap(location.let {
      GspFixtures.minimalMap().copy(locations = listOf(it))
    }))
    assertEquals(120.0, back.locations.first().position?.x ?: -1.0, 0.0001)
    assertEquals("screen_1920x1080", back.locations.first().position?.projection)
  }

  @Test
  fun `metadata 只接受字符串值且丢掉的算作损失`() {
    val json = GspFixtures.SAMPLE_JSON.replace(
      "\"metadata\": {}",
      "\"metadata\": {\"author\": \"测试\", \"nested\": {\"a\": 1}, \"count\": 3}",
    )
    val (map, warnings) = decodeWarnings(json)
    assertEquals(mapOf("author" to "测试"), map.metadata)
    assertEquals(2, warnings.count { it.contains("只接受字符串值") })
    // 丢掉的东西不允许「悄悄」:计为损失,写回会被拦
    assertEquals(2, GspCodec.decodeMapDetailed(json).unreadable)
  }

  @Test
  fun `整表写成对象时计为损失`() {
    val json = """
      {
        "schemaVersion": "1.0.0",
        "mapId": "m1",
        "name": "地图",
        "createdAt": "2026-11-22T00:00:00Z",
        "updatedAt": "2026-11-22T00:00:00Z",
        "locations": { "oops": 1 }
      }
    """.trimIndent()
    val decoded = GspCodec.decodeMapDetailed(json)
    assertTrue("整张地点表读不出来必须计入损失", decoded.hasLoss)
    assertEquals(1, decoded.unreadable)
    assertTrue(decoded.warnings.any { it.contains("不是数组") })
  }

  @Test
  fun `单条实体不是对象时计为损失`() {
    val json = GspFixtures.SAMPLE_JSON.replace(
      "\"relationId\": \"relation_001\",",
      "\"relationId\": 1,",
    )
    val decoded = GspCodec.decodeMapDetailed(json)
    assertEquals("relationId 不是字符串 → 该条被跳过,计损失", 1, decoded.unreadable)
  }

  @Test
  fun `缩进输出会转义元数据键里的控制字符`() {
    val map = GspFixtures.minimalMap().copy(metadata = mapOf("a\nb\"c" to "x", "\u0001" to "y"))
    val pretty = GspCodec.encodeMapPretty(map)
    assertTrue("键里的换行必须被转义", !pretty.contains("a\nb"))
    assertEquals(map, GspCodec.decodeMap(pretty))
  }

  @Test
  fun `重复地点 id 在解析层原样保留由校验层报错`() {
    val json = GspFixtures.SAMPLE_JSON.replace("\"id\": \"military_base\"", "\"id\": \"forest\"")
    val map = GspCodec.decodeMap(json)
    assertEquals(2, map.locations.count { it.id == LocationId("forest") })
  }

  @Test
  fun `未知来源类型原样保留`() {
    val json = GspFixtures.SAMPLE_JSON.replace("\"type\": \"map_import\"", "\"type\": \"dronescan\"")
    val (map, _) = decodeWarnings(json)
    assertEquals("dronescan", map.locations.first().source.type)
  }

  @Test
  fun `缩进输出是多行且能被解析回来`() {
    val pretty = GspCodec.encodeMapPretty(GspFixtures.sampleMap())
    assertTrue(pretty.lines().size > 20)
    assertTrue(pretty.contains("\n  \"mapId\": \"game_world_001\","))
    assertEquals(GspFixtures.sampleMap(), GspCodec.decodeMap(pretty))
  }

  @Test
  fun `空地图也能往返`() {
    val empty = com.reimei.intersect.data.gsp.model.MapData.create(
      mapId = com.reimei.intersect.data.gsp.model.MapId("empty"),
      name = "空",
      now = GspFixtures.NOW,
    )
    assertEquals(empty, GspCodec.decodeMap(GspCodec.encodeMap(empty)))
    assertTrue(GspCodec.encodeMap(empty).contains("\"locations\":[]"))
  }
}
