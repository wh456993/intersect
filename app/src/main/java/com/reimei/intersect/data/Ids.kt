package com.reimei.intersect.data

import java.util.concurrent.atomic.AtomicLong

/**
 * 运行时 id 的唯一生成处。
 *
 * 这些 id 会随备份一起搬走、也会被列表与检索当成主键,所以**格式是对外契约**:
 * 前缀、分隔符、随机段的有无都不能改。这里只把「怎么拼」收成一处,
 * 各调用方仍然传自己的前缀。
 */
internal object Ids {
  private val seq = AtomicLong(0)

  /**
   * `前缀_毫秒`(需要时再加一段 4 位随机数)。
   *
   * 同一毫秒内连续生成两个 id 时,不带随机段的那种会撞车 —— 所以即时记忆这条必须带,
   * 其余几处历史上就不带,保持原样(改了会让旧 id 和新 id 看起来像两套)。
   */
  fun unique(prefix: String, random: Boolean = false): String {
    val millis = System.currentTimeMillis()
    return if (random) "${prefix}_${millis}_${(1000..9999).random()}" else "${prefix}_$millis"
  }

  /** `前缀_给定毫秒_自增序号`:需要在一批记录里稳定可读时用。 */
  fun sequenced(prefix: String, nowMillis: Long): String = "${prefix}_${nowMillis}_${seq.incrementAndGet()}"
}
