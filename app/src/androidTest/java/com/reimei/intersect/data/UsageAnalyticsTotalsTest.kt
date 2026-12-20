package com.reimei.intersect.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal

/** 使用独立数据库替换查询入口的单例;不打开或清空用户的 usage.db。 */
@RunWith(AndroidJUnit4::class)
class UsageAnalyticsTotalsTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val dbName = "usage-analytics-totals-test.db"
  private val instanceField = UsageDb::class.java.getDeclaredField("instance").apply { isAccessible = true }
  private var previous: Any? = null
  private var helper: UsageDb? = null

  @Before
  fun setUp() {
    context.deleteDatabase(dbName)
    previous = instanceField.get(null)
    helper = UsageDb(context, dbName)
    instanceField.set(null, helper)
  }

  @After
  fun tearDown() {
    instanceField.set(null, previous)
    helper?.close()
    context.deleteDatabase(dbName)
  }

  private fun insert(currency: String, status: String, prompt: Int, cached: Int, completion: Int, amount: Double) {
    helper!!.writableDatabase.execSQL(
      "INSERT INTO api_call_logs (timestamp, estimated_currency, pricing_status, " +
        "prompt_tokens, cached_tokens, completion_tokens, total_tokens, estimated_amount) " +
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
      arrayOf<Any>(1_704_164_645_000L, currency, status, prompt, cached, completion, prompt + completion, amount)
    )
  }

  @Test
  fun 合计保留合并后的空键并按币种与状态统计() {
    insert("CNY", PricingStatus.ESTIMATED, 100, 20, 30, 1.25)
    insert("USD", PricingStatus.ESTIMATED, 200, 40, 50, 2.5)
    insert("", PricingStatus.UNESTIMATED_NO_RULE, 300, 60, 70, 99.0)

    val totals = UsageAnalytics.totals(context)
    assertEquals(3L, totals.requests)
    assertEquals(2L, totals.estimatedRequests)
    assertEquals(1L, totals.unestimatedRequests)
    assertEquals(600L, totals.promptTokens)
    assertEquals(120L, totals.cachedTokens)
    assertEquals(150L, totals.completionTokens)
    assertEquals(setOf("CNY", "USD"), totals.byCurrency.keys)
    assertEquals(0, BigDecimal("1.25").compareTo(totals.byCurrency.getValue("CNY")))
    assertEquals(0, BigDecimal("2.5").compareTo(totals.byCurrency.getValue("USD")))
  }

  @Test
  fun 普通币种切片仍跳过空键() {
    insert("", PricingStatus.UNESTIMATED_NO_RULE, 300, 60, 70, 0.0)
    insert("CNY", PricingStatus.ESTIMATED, 100, 20, 30, 1.25)

    val slices = UsageAnalytics.slices(context, UsageDimensionV3.Currency)
    assertEquals(1, slices.size)
    assertEquals("CNY", slices.single().key)
    assertEquals(1L, slices.single().requests)
    assertEquals(130L, slices.single().totalTokens)
    assertTrue(slices.none { it.key.isEmpty() })
  }
}
