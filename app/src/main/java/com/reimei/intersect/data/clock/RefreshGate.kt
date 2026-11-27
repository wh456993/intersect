package com.reimei.intersect.data.clock

/**
 * 模块 1.4 —— 状态刷新的节流门控。
 *
 * 时间驱动的状态(饥饿 / 生命 / 状态标签)不是每帧都算:每过一个 **[REFRESH_INTERVAL_MILLIS]**
 * (0.1 小时 = 6 分钟)才允许重算一次,不足就保持原状态不动。
 *
 * 为什么是 6 分钟:一轮对话通常几分钟结束,6 分钟的粒度既能保证「聊着聊着会饿」,
 * 又不会每发一条消息就把数值抖一遍。
 */
object RefreshGate {

  /** 刷新间隔:0.1 小时 = 6 分钟。 */
  const val REFRESH_INTERVAL_MILLIS: Long = 6 * TimeMath.MILLIS_PER_MINUTE

  /**
   * 放行吗。
   *
   * @param currentTime 当前时刻(毫秒)
   * @param lastRefreshTime 上次刷新时刻(毫秒)。**0 表示从未刷新过** —— 这种情况直接放行,
   *   否则新会话要等 6 分钟才第一次显示状态。
   */
  fun canRefresh(
    currentTime: Long,
    lastRefreshTime: Long,
    intervalMillis: Long = REFRESH_INTERVAL_MILLIS,
  ): Boolean {
    if (lastRefreshTime <= 0L) return true
    return currentTime - lastRefreshTime >= intervalMillis
  }

  /** 这次放行之后下一个刷新点(给调度与文案用)。 */
  fun nextRefreshAt(lastRefreshTime: Long, intervalMillis: Long = REFRESH_INTERVAL_MILLIS): Long =
    lastRefreshTime + intervalMillis

  /** 从 [lastRefreshTime] 到 [currentTime] 之间跨过了几个间隔(0 表示没跨过)。 */
  fun elapsedIntervals(
    currentTime: Long,
    lastRefreshTime: Long,
    intervalMillis: Long = REFRESH_INTERVAL_MILLIS,
  ): Long {
    if (lastRefreshTime <= 0L) return 0
    val diff = currentTime - lastRefreshTime
    return if (diff < intervalMillis) 0 else diff / intervalMillis
  }
}
