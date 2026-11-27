package com.reimei.intersect.data.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherRotationTest {
  private val config = WeatherRotationConfig(60, listOf(WeatherOption("sun", 1), WeatherOption("rain", 3)))
  private val anchor = WeatherAnchor(100, 12345)

  @Test fun boundariesAndMultipleCycles() {
    val first = WeatherRotation.at(config, anchor, 100)
    assertEquals(0L, first.cycle)
    assertEquals(first, WeatherRotation.at(config, anchor, 159))
    assertEquals(1L, WeatherRotation.at(config, anchor, 160).cycle)
    val later = WeatherRotation.at(config, anchor, 100 + 60 * 1000 + 17)
    assertEquals(1000L, later.cycle)
    assertEquals(60100L, later.cycleStartMinute)
    // Direct jumps and repeated calls give the same result; no hidden RNG state.
    assertEquals(later, WeatherRotation.at(config, WeatherAnchor(100, 12345), 60117))
  }

  @Test fun weightsAffectLongRunAndSingleOptionAlwaysWins() {
    var rain = 0
    for (cycle in 0L until 10000L) {
      if (WeatherRotation.at(config, anchor, 100 + cycle * 60).weather == "rain") rain++
    }
    assertTrue("weighted sampling: $rain", rain in 7100..7900)
    val only = WeatherRotationConfig(1, listOf(WeatherOption("fog", 100)))
    assertEquals("fog", WeatherRotation.at(only, anchor, 999999).weather)
  }

  @Test fun invalidConfigurationAndTimeAreRejected() {
    fun rejects(block: () -> Unit) {
      try { block(); throw AssertionError("expected IllegalArgumentException") }
      catch (_: IllegalArgumentException) { }
    }
    rejects { WeatherRotationConfig(0, listOf(WeatherOption("sun", 1))) }
    rejects { WeatherRotationConfig(1, emptyList()) }
    rejects { WeatherRotationConfig(1, listOf(WeatherOption(" ", 1))) }
    rejects { WeatherRotationConfig(1, listOf(WeatherOption("sun", 0))) }
    rejects { WeatherRotationConfig(1, listOf(WeatherOption("sun", 1), WeatherOption("sun", 2))) }
    rejects { WeatherRotation.at(config, anchor, 99) }
    rejects { WeatherRotation.at(config, WeatherAnchor(Long.MIN_VALUE, 0), Long.MAX_VALUE) }
  }

  @Test fun negativeWorldMinutesAndMutableConfigValidation() {
    val options = mutableListOf(WeatherOption("snow", 1))
    val cfg = WeatherRotationConfig(10, options)
    assertEquals(-10L, WeatherRotation.at(cfg, WeatherAnchor(-20, 0), -1).cycleStartMinute)
    options.clear()
    try {
      WeatherRotation.at(cfg, WeatherAnchor(-20, 0), -1)
      throw AssertionError("mutated configuration must be rejected")
    } catch (_: IllegalArgumentException) { }
  }
}
