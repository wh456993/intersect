package com.reimei.intersect.data

/**
 * 总览页尾部那三张弱化卡片的数据(阶段 4)。
 *
 * 为什么单独一个入口,而不是复用 [UsageQueries.load]:
 * 那份快照会一次跑六条聚合(按密钥组 / 模型 / 窗口 / 每日趋势 / 配置详情 / 合计金额),
 * 而这三张卡只要「连续天数 / 前台采样数 / 活跃过哪几天」。统计页新版其余数字全部来自
 * [UsageAnalytics],不需要那份快照里的任何金额 —— 顺带也就不必让页面碰 `cost: Double`。
 *
 * [UsageQueries.load] 本身一个字都没改:导出功能仍然用它。
 */
data class UsageActivity(
  /** 区间内有前台采样的天序号(升序,用来画活跃记录曲线)。 */
  val activeDayIndexes: List<Long> = emptyList(),
  /** 区间内的前台心跳采样数。 */
  val foregroundSamples: Long = 0L,
  /** 连续天数(看全部历史,不受区间筛选影响,与旧页面一致)。 */
  val streak: UsageStreak = UsageStreak(0, 0),
) {
  val activeDays: Int get() = activeDayIndexes.size

  /** 采样数 × 采样间隔 = 估算的前台使用时长。 */
  val foregroundDurationMs: Long get() = UsageQueries.foregroundDurationMs(foregroundSamples)

  val isEmpty: Boolean get() = activeDayIndexes.isEmpty() && foregroundSamples == 0L && streak.longest == 0

  companion object {
    /** 只读;任何异常都退回空值(统计是旁路,不该让页面崩掉)。 */
    fun load(
      context: android.content.Context,
      range: UsageRange = UsageRange.All,
      now: Long = System.currentTimeMillis(),
    ): UsageActivity = runCatching {
      val active = UsageQueries.activeDayIndexes(context, range)
      val allDays = if (range.active) UsageQueries.activeDayIndexes(context, UsageRange.All) else active
      UsageActivity(
        activeDayIndexes = active,
        foregroundSamples = foregroundSamples(context, range),
        streak = UsageDays.streakOf(allDays.sortedDescending(), UsageDays.today(now)),
      )
    }.getOrDefault(UsageActivity())

    private fun foregroundSamples(context: android.content.Context, range: UsageRange): Long = runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        // 心跳表没有维度列,只能用区间 + app_state
        "SELECT COUNT(*) FROM ${UsageSchema.TABLE_HEARTBEATS}" +
          UsageFilter(range = range).rangeWhere(listOf("app_state = 'foreground'")),
        emptyArray()
      ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
    }.getOrDefault(0L)
  }
}

/** 活跃记录曲线:每个桶「到这天为止累计活跃天数」(只升不降)。 */
object UsageActivitySeries {
  fun of(buckets: List<UsageTrendBucket>, activeDays: Collection<Long>): List<Int> {
    if (buckets.isEmpty()) return emptyList()
    val sorted = activeDays.toSortedSet().toList()
    return buckets.map { bucket -> sorted.count { it <= bucket.endDay } }
  }
}
