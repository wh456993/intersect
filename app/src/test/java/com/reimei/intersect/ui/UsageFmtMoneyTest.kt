package com.reimei.intersect.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

/**
 * 阶段 4 的金额格式([UsageFmt] 的多币种重载)。
 *
 * 这些断言背后是产品口径,不是排版偏好:
 * - 不同币种各显示各的,不折算、不加总;
 * - 未估算**不许**显示成 `0.00`;
 * - 极小的真实金额不许塌成 0(一次请求常常只有几厘)。
 */
class UsageFmtMoneyTest {

  @Test
  fun `token axis preserves odd midpoint`() {
    assertEquals(listOf("3", "1.5", "0"), UsageFmt.axis(3L))
    assertEquals("1.0005K", UsageFmt.axis(2001L)[1])
    assertEquals(listOf("0", "0", "0"), UsageFmt.axis(0L))
  }

  @Test
  fun `composition clamps invalid cached values to input`() {
    assertEquals(listOf(5L, 5L, 2L), UsageFmt.tokenComposition(10, 5, 2))
    assertEquals(listOf(10L, 0L, 2L), UsageFmt.tokenComposition(10, 20, 2))
    assertEquals(listOf(0L, 10L, 2L), UsageFmt.tokenComposition(10, -1, 2))
    assertEquals(listOf(0L, 0L, 0L), UsageFmt.tokenComposition(0, 0, 0))
  }

  @Test
  fun `人民币 - 两位小数带符号`() {
    assertEquals("¥12.80", UsageFmt.money(BigDecimal("12.8"), "CNY"))
    assertEquals("¥0.00", UsageFmt.money(BigDecimal.ZERO, "CNY"))
    assertEquals("¥1234.00", UsageFmt.money(BigDecimal("1234"), "CNY"))
  }

  @Test
  fun `美元 - 与人民币分开显示,不换算`() {
    assertEquals("$1.90", UsageFmt.money(BigDecimal("1.9"), "USD"))
    // 同一份数据里两种币各自一行,永远不会出现「¥ + $ 相加」的单一数字
    assertEquals("¥12.80", UsageFmt.money(BigDecimal("12.8"), "CNY"))
  }

  @Test
  fun `极小金额 - 不许塌成 0`() {
    assertEquals("¥<0.01", UsageFmt.money(BigDecimal("0.0004"), "CNY"))
    assertEquals("$<0.01", UsageFmt.money(BigDecimal("0.009"), "USD"))
    // 正好 0.01 就不该再说「小于」
    assertEquals("¥0.01", UsageFmt.money(BigDecimal("0.01"), "CNY"))
  }

  @Test
  fun `未知币种 - 标记为未知,不冒充人民币`() {
    assertEquals("未知 1.50", UsageFmt.money(BigDecimal("1.5"), ""))
    assertEquals("未知 1.50", UsageFmt.money(BigDecimal("1.5"), "unknown"))
    assertEquals("未知", UsageFmt.currencyLabel(""))
    assertEquals("未知", UsageFmt.currencyLabel("JPY"))
    assertEquals("CNY", UsageFmt.currencyLabel("cny"))
    assertEquals("USD", UsageFmt.currencyLabel("usd"))
  }

  @Test
  fun `轴标签 - 长金额缩写且带符号`() {
    assertEquals("¥0", UsageFmt.moneyAxis(BigDecimal.ZERO, "CNY"))
    assertEquals("$1.2k", UsageFmt.moneyAxis(BigDecimal("1234"), "USD"))
    assertEquals("¥3.0M", UsageFmt.moneyAxis(BigDecimal("3000000"), "CNY"))
    assertEquals("¥<0.01", UsageFmt.moneyAxis(BigDecimal("0.001"), "CNY"))
  }

  @Test
  fun `未估算与未计量 - 各自说话,条数为 0 时不出现`() {
    assertEquals("", UsageFmt.unestimated(0))
    assertEquals("未估算 3 条", UsageFmt.unestimated(3))
    assertEquals("", UsageFmt.unmetered(0))
    assertEquals("未计量 2 条", UsageFmt.unmetered(2))
  }
}
