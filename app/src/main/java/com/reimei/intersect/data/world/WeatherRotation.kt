package com.reimei.intersect.data.world

/** One program-configured weather and its strictly positive relative weight. */
data class WeatherOption(val weather: String, val weight: Int)

/**
 * Fixed-length rotation in world minutes. Option order is significant: persist the same
 * configuration along with the anchor; changing it intentionally starts a different schedule.
 */
data class WeatherRotationConfig(val intervalMinutes: Long, val options: List<WeatherOption>) {
  init {
    require(intervalMinutes > 0) { "intervalMinutes must be positive" }
    require(options.isNotEmpty()) { "at least one weather is required" }
    require(options.all { it.weather.isNotBlank() && it.weight > 0 }) { "weather and weight must be valid" }
    require(options.map { it.weather }.distinct().size == options.size) { "duplicate weather" }
  }
}

/** Persist both fields unchanged to reproduce the schedule across process restarts. */
data class WeatherAnchor(val startMinute: Long, val seed: Long)

data class WeatherAtTime(val weather: String, val cycle: Long, val cycleStartMinute: Long)

/**
 * Stateless weather schedule, independent of model output, user messages and system time.
 * The caller supplies a program-generated seed and a monotonically advancing world minute.
 * For ClockState, a world minute is dateAnchor.toLong() * 1440 + exactTime.
 * A cycle samples independently, so adjacent cycles may have the same weather.
 * This is deterministic pseudo-randomness, not a security boundary: integration must keep
 * seed/configuration and this API out of model/user write paths.
 */
object WeatherRotation {
  /** Before the anchor, or if the elapsed minute difference overflows Long, reject the input. */
  fun at(config: WeatherRotationConfig, anchor: WeatherAnchor, worldMinute: Long): WeatherAtTime {
    require(worldMinute >= anchor.startMinute) { "worldMinute precedes anchor" }
    val elapsed = worldMinute - anchor.startMinute
    require(elapsed >= 0) { "elapsed minutes overflow" }
    // Revalidate because a caller may have passed a mutable List to the config.
    require(config.intervalMinutes > 0 && config.options.isNotEmpty())
    require(config.options.all { it.weather.isNotBlank() && it.weight > 0 })
    require(config.options.map { it.weather }.distinct().size == config.options.size)
    val cycle = elapsed / config.intervalMinutes
    val start = worldMinute - (elapsed % config.intervalMinutes)
    val total = config.options.sumOf { it.weight.toLong() }
    // SplitMix64 finalizer: stable on all JVMs, with wrapping Long arithmetic.
    var x = anchor.seed + cycle * -7046029254386353131L
    x = (x xor (x ushr 30)) * -4658895280553007687L
    x = (x xor (x ushr 27)) * -7723592293110705685L
    x = x xor (x ushr 31)
    var ticket = (x ushr 1) % total
    for (option in config.options) {
      if (ticket < option.weight.toLong()) return WeatherAtTime(option.weather, cycle, start)
      ticket -= option.weight.toLong()
    }
    error("unreachable")
  }
}
