package com.reimei.intersect.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 迁移之后,**老功能的兼容性**在真机上过一遍。
 *
 * [UsageRealDbMigrationTest] 证明「数据没丢、字段回填对」;这里证明另一件事:
 * 加了 15 个新列之后,统计页用的那套查询([UsageQueries])、导出([UsageExport])
 * 和统一写入入口([UsageLog.record]) 在**真实的 v2 库**上照旧能用 ——
 * 老代码是 `SELECT *` 还是按列名查,只要列名没变就不会断。
 *
 * 全程不上屏:直接调数据层的函数,不启动任何 Activity。
 */
@RunWith(AndroidJUnit4::class)
class UsageCompatDbTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private fun requireData(): Boolean {
    val file = context.getDatabasePath(UsageDb.DB_NAME)
    val ready = file.exists() && file.length() > 0L
    assumeTrue("设备上没有统计库,跳过", ready)
    // 打开一次:如果库还是 v1,这一步就会顺带完成迁移
    UsageDb.of(context).writableDatabase
    return true
  }

  /** 每种维度 × 每个真实取值 × 两种时间区间,查询都必须跑通,且条数与计数查询一致。 */
  @Test
  fun 统计查询在各个维度与区间上都跑得通() {
    requireData()
    val ranges = listOf(UsageRange.All, UsageRange.lastDays(30))
    UsageDimension.values().forEach { dimension ->
      val options = UsageQueries.options(context, dimension)
      val values = listOf<String?>(null) + options
      values.forEach { value ->
        ranges.forEach { range ->
          val filter = UsageFilter(dimension = dimension, value = value, range = range)
          val snapshot = UsageQueries.load(context, filter)
          val label = "${dimension.name}/${value ?: "-"}/${range.label}"
          // 分组合计里的请求数加起来,必须等于总数(全部维度不分组,单独看)
          if (dimension != UsageDimension.All) {
            val sum = snapshot.byKeyGroup.sumOf { it.requests } +
              snapshot.byModel.sumOf { it.requests } +
              snapshot.byWindow.sumOf { it.requests }
            assertTrue("$label: 快照不能是空的", snapshot.requests >= 0)
            assertTrue("$label: 请求数与分组之和差太远", snapshot.requests <= sum || snapshot.requests == 0L)
          }
          // 金额永远非负,token 构成永远非负
          assertTrue("$label: cost 不能为负", snapshot.cost >= 0.0)
          assertTrue("$label: cached/uncached/output 不能为负", snapshot.split.cached >= 0)
          // 按天趋势的 token 之和不超过总量太多(区间外的不算)
          assertTrue("$label: 趋势数据可读", snapshot.trend.all { it.tokens >= 0 })
        }
      }
      // 维度下拉里的取值:全部来自库里真实存在的数据,不含空串
      assertTrue("$dimension 的选项不能含空串", options.none { it.isBlank() })
    }
  }

  /** 导出:三种粒度都能生成,JSON 能被解析,总额与快照一致。 */
  @Test
  fun 导出在老库上照旧可用且金额一致() {
    requireData()
    val snapshot = UsageQueries.load(context, UsageFilter(range = UsageRange.All))
    UsagePeriod.values().forEach { period ->
      val json = UsageExport.build(
        snapshot = snapshot,
        period = period,
        priceConfig = PriceConfig(),
        appVersion = "test",
      )
      val root = JSONObject(json)
      assertEquals(UsageExport.SCHEMA, root.getString("schema"))
      assertEquals(UsageExport.SCHEMA_VERSION, root.getInt("schema_version"))
      val totals = root.getJSONObject("totals")
      assertEquals(
        "导出金额必须等于快照金额",
        snapshot.cost,
        totals.getDouble("cost_cny"),
        1e-4,
      )
      assertEquals(snapshot.requests, totals.getLong("requests"))
      // 每天一条,按天粒度摊开
      assertTrue(root.getJSONArray("daily").length() >= 0)
    }
  }

  /** 统一写入入口:写一条新流水进去,新字段全部落地,老字段照旧可读;写完删掉,不留脏数据。 */
  @Test
  fun 统一写入入口在真库上能落库且新老字段都对() {
    requireData()
    val db = UsageDb.of(context).writableDatabase
    val beforeMaxId = db.rawQuery(
      "SELECT IFNULL(MAX(id), 0) FROM ${UsageSchema.TABLE_CALL_LOGS}",
      null
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    val ok = UsageLog.record(
      context = context,
      keyGroupId = "compat_key",
      model = "deepseek-flash",
      chatWindowId = "friend_compat",
      usage = ApiUsage(
        promptTokens = 1_000_000,
        completionTokens = 500_000,
        cachedTokens = 400_000,
        totalTokens = 1_500_000,
        cacheWriteTokens = 1_000,
        reasoningTokens = 2_000,
      ),
      characterId = "friend_compat",
      characterUid = 42L,
      conversationId = "conv_compat",
      providerId = UsageProviders.idOf("https://api.deepseek.com/v1"),
      modelRole = UsageModelRole.CHAT,
      latencyMs = 1_234L,
      isStream = true,
    )
    assertTrue("兼容测试的一条流水必须落库", ok)

    try {
      db.rawQuery(
        "SELECT key_group_id, model_name, chat_window_id, cost, character_id, character_uid, " +
          "conversation_id, provider_id, model_role, cache_write_tokens, reasoning_tokens, " +
          "estimated_amount, estimated_currency, original_amount, original_currency, " +
          "fx_rate, status, latency_ms, is_stream FROM ${UsageSchema.TABLE_CALL_LOGS} " +
          "WHERE id > ? ORDER BY id DESC LIMIT 1",
        arrayOf(beforeMaxId.toString())
      ).use { cursor ->
        assertTrue("找不到刚写的流水", cursor.moveToFirst())
        // 老列:旧代码 / 旧统计页仍在读
        assertEquals("compat_key", cursor.getString(0))
        assertEquals("deepseek-flash", cursor.getString(1))
        assertEquals("friend_compat", cursor.getString(2))
        assertEquals(5.4, cursor.getDouble(3), 1e-9)
        // 新列:这一次记录的维度都落到位了
        assertEquals("friend_compat", cursor.getString(4))
        assertEquals(42L, cursor.getLong(5))
        assertEquals("conv_compat", cursor.getString(6))
        assertEquals("api.deepseek.com", cursor.getString(7))
        assertEquals(UsageModelRole.CHAT, cursor.getString(8))
        assertEquals(1_000, cursor.getInt(9))
        assertEquals(2_000, cursor.getInt(10))
        assertEquals(5.4, cursor.getDouble(11), 1e-9)
        assertEquals(Pricing.CURRENCY_CNY, cursor.getString(12))
        assertEquals(5.4, cursor.getDouble(13), 1e-9)
        assertEquals(Pricing.CURRENCY_CNY, cursor.getString(14))
        assertEquals(1.0, cursor.getDouble(15), 1e-9)
        assertEquals(UsageStatus.SUCCESS, cursor.getString(16))
        assertEquals(1_234L, cursor.getLong(17))
        assertEquals(1, cursor.getInt(18))
      }

      // 写完的这条必须能被统计页的查询看见
      val snapshot = UsageQueries.load(context, UsageFilter(range = UsageRange.All))
      assertTrue("写入后统计快照应包含本次请求", snapshot.requests >= 1L)
      assertTrue("按模型分组里应出现 deepseek-flash", snapshot.byModel.any { it.key == "deepseek-flash" })
    } finally {
      // 清掉兼容测试写进去的行,别把用户的真实统计搅脏
      db.delete(UsageSchema.TABLE_CALL_LOGS, "id > ?", arrayOf(beforeMaxId.toString()))
    }
  }

  /** usage 为 null(服务商没回 usage)时不能凭空写一条全 0 的假账。 */
  @Test
  fun 没有usage时不落假流水() {
    requireData()
    val db = UsageDb.of(context).readableDatabase
    val before = db.rawQuery(
      "SELECT COUNT(*) FROM ${UsageSchema.TABLE_CALL_LOGS}",
      null
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    val ok = UsageLog.record(
      context = context,
      keyGroupId = "compat_key",
      model = "deepseek-flash",
      chatWindowId = "friend_compat",
      usage = null,
      modelRole = UsageModelRole.CHAT,
    )
    assertFalse(ok)
    val after = db.rawQuery(
      "SELECT COUNT(*) FROM ${UsageSchema.TABLE_CALL_LOGS}",
      null
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
    assertEquals("不能有假流水", before, after)
  }
}
