package com.reimei.intersect.ui.usage

import com.reimei.intersect.data.UsageSlice
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageCharacterRankingTest {
  private fun slice(key: String, vararg amounts: Pair<String, String>) = UsageSlice(
    key = key, requests = 1, promptTokens = 100, cachedTokens = 0, completionTokens = 0,
    estimatedByCurrency = amounts.associate { it.first to BigDecimal(it.second) },
    unestimatedRequests = 0, unknownPricingRequests = 0,
  )

  @Test fun `cost ranking uses one currency exact values and unknown last in both directions`() {
    val rows = listOf(slice("unknown", "USD" to "999999"), slice("small", "CNY" to "0.001"),
      slice("large", "CNY" to "0.002", "USD" to "999999999999999999999"), slice("zero", "CNY" to "0"))
    assertEquals(listOf("large", "small", "zero", "unknown"), sortSlices(rows, UsageRankMode.Cost, UsageValueSort.Desc, "CNY").map { it.key })
    assertEquals(listOf("zero", "small", "large", "unknown"), sortSlices(rows, UsageRankMode.Cost, UsageValueSort.Asc, "CNY").map { it.key })
    assertEquals(0.5f, costBarFraction(BigDecimal("0.001"), BigDecimal("0.002")), 0.0001f)
    assertEquals(0f, costBarFraction(null, BigDecimal.ONE), 0f)
  }
}
