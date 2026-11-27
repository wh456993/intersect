package com.reimei.intersect.data.clock

/**
 * 模块 1.3 —— 时间回退事件。
 *
 * 只在「当前时刻比最后一条消息的时刻晚了至少 [thresholdMillis]」时产生:
 * 玩家离开一小时再回来,剧情时钟已经走远了,这时把时间拨回「刚说完那句话」的时刻,
 * 比让角色凭空度过一小时更自然。
 */
data class TimeRollbackEvent(
  /** 回退前的当前时刻(毫秒)。 */
  val currentTime: Long,
  /** 最后一条消息的时刻(毫秒),也是回退的目标。 */
  val lastMessageTime: Long,
  /** 本次判定用的阈值(毫秒)。 */
  val thresholdMillis: Long = RollbackEvaluator.MIN_ROLLBACK_THRESHOLD_MILLIS,
) {
  /** 时间差(毫秒),恒 >= 阈值(否则不会产生事件)。 */
  val diffMillis: Long get() = currentTime - lastMessageTime

  /** 时间差(分钟,向下取整),给提示文案用。 */
  val diffMinutes: Long get() = diffMillis / TimeMath.MILLIS_PER_MINUTE

  /** 回退的目标时刻。 */
  val targetTime: Long get() = lastMessageTime
}

/**
 * 模块 1.3 —— 回退判定**纯函数**(不碰时钟、不碰 UI、可单测)。
 *
 * 判定只有一条:`diff = currentTime - lastMessageTime`,`diff >= threshold` 才算触发。
 * 阈值给默认 [MIN_ROLLBACK_THRESHOLD_MILLIS](5 分钟),调用方可以传更长的值。
 *
 * 几种边界(都有单测):
 * - `lastMessageTime` 为 0 或负数(新会话还没有消息)⇒ 不触发;
 * - `currentTime < lastMessageTime`(时钟被导演拨到过去)⇒ 不触发(回退没有意义);
 * - 差值是负的 ⇒ 同上,统一由 [evaluate] 返回 null。
 */
object RollbackEvaluator {

  /** 默认触发阈值:5 分钟。 */
  const val MIN_ROLLBACK_THRESHOLD_MILLIS: Long = 5 * TimeMath.MILLIS_PER_MINUTE

  /**
   * 算一次回退事件。
   *
   * @return 需要回退时返回事件,否则 null(调用方据此不打扰用户)。
   */
  fun evaluate(
    currentTime: Long,
    lastMessageTime: Long,
    thresholdMillis: Long = MIN_ROLLBACK_THRESHOLD_MILLIS,
  ): TimeRollbackEvent? {
    if (lastMessageTime <= 0L) return null
    val diff = currentTime - lastMessageTime
    if (diff < thresholdMillis) return null
    return TimeRollbackEvent(
      currentTime = currentTime,
      lastMessageTime = lastMessageTime,
      thresholdMillis = thresholdMillis,
    )
  }

  /** 用户确认后要写进时钟的值:就是最后一条消息的时刻(单独抽出来,便于断言)。 */
  fun rollbackTarget(event: TimeRollbackEvent): Long = event.lastMessageTime
}
