package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.PricingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 阶段 4 新增的两件东西的兼容性测试:
 * - [UsageSliceFilter]:默认全空 ⇒ 不加任何条件(旧查询一字不差);
 * - [UsageAggregator] 遇到历史脏行(空币种 / `unknown` 状态)时的既有口径没变。
 *
 * 这一组是交付里说的「数据层兼容性测试」的 JVM 部分。真机 DB(Migration / Compat)用例
 * 需要装 APK 才能跑,本轮按验收限制不执行。
 */
class UsageSliceFilterCompatTest {

  @Test
  fun `默认过滤器 - 不加条件也不带参数`() {
    val filter = UsageSliceFilter()
    assertTrue(filter.isEmpty())
    assertTrue(filter.conditions().isEmpty())
    assertEquals(0, filter.args().size)
  }

  @Test
  fun `单维过滤 - 列名与占位符一一对应`() {
    val filter = UsageSliceFilter(characterId = "u2")
    assertEquals(listOf("character_id = ?"), filter.conditions())
    assertEquals(listOf("u2"), filter.args().toList())
  }

  @Test
  fun `多维过滤 - 顺序固定,参数顺序与占位符一致`() {
    val filter = UsageSliceFilter(
      characterId = "u2",
      providerId = "api.deepseek.com",
      apiConfigId = "key-1",
      model = "deepseek-chat",
      modelRole = "main",
    )
    assertEquals(
      listOf(
        "character_id = ?",
        "provider_id = ?",
        "key_group_id = ?",
        "model_name = ?",
        "model_role = ?",
      ),
      filter.conditions()
    )
    assertEquals(
      listOf("u2", "api.deepseek.com", "key-1", "deepseek-chat", "main"),
      filter.args().toList()
    )
  }

  @Test
  fun `空串与 null 的区别 - 空串是一个真实的过滤值`() {
    // character_id = '' 在历史数据里是「不知道属于谁」,按空串筛选是有意义的查询
    val filter = UsageSliceFilter(characterId = "")
    assertFalse(filter.isEmpty())
    assertEquals(listOf("character_id = ?"), filter.conditions())
    assertEquals(listOf(""), filter.args().toList())
  }

  @Test
  fun `聚合口径未变 - 空币种与 unknown 状态不产生金额`() {
    val rows = listOf(
      UsageAggregateRow("k", "", PricingStatus.ESTIMATED, 2, 100, 0, 50, BigDecimal("0.5")),
      UsageAggregateRow("k", "unknown", PricingStatus.UNKNOWN, 3, 300, 0, 150, BigDecimal("0")),
      UsageAggregateRow("k", "CNY", PricingStatus.UNESTIMATED_NO_RULE, 4, 400, 0, 200, BigDecimal("0")),
      UsageAggregateRow("k", "CNY", PricingStatus.ESTIMATED, 1, 10, 0, 5, BigDecimal("0.25")),
    )
    val slice = UsageAggregator.slices(rows).single()
    // 空币种的已估算行归到 UNKNOWN 桶(界面上显示「未知」),绝不悄悄并进 CNY
    assertEquals(2, slice.estimatedByCurrency.size)
    assertEquals("0.5", com.reimei.intersect.data.pricing.Decimal.plain(slice.amountOf("UNKNOWN")))
    assertEquals("0.25", com.reimei.intersect.data.pricing.Decimal.plain(slice.amountOf("CNY")))
    // 未估算与 unknown 都不产生金额
    assertEquals(4, slice.unestimatedRequests)
    assertEquals(3, slice.unknownPricingRequests)
    assertEquals(10, slice.requests)
  }

  @Test
  fun `明细排序 - 排序表达式只作用于流水表且带稳定次序`() {
    assertEquals("timestamp DESC, id DESC", UsageRecordSort.Time.orderBy)
    assertEquals("total_tokens DESC, id DESC", UsageRecordSort.Tokens.orderBy)
    assertEquals("estimated_amount DESC, id DESC", UsageRecordSort.Cost.orderBy)
    assertEquals(3, UsageRecordSort.entries.size)
  }
}
