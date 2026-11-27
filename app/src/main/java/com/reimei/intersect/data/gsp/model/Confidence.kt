package com.reimei.intersect.data.gsp.model

/**
 * 置信度。`score` 与 `reasoning` 都可空:一期的大部分数据来自导入,只有来源类型,
 * 没有打分也没有判断依据,强行补一个数就是编造数据。
 */
data class Confidence(
  val level: ConfidenceLevel = ConfidenceLevel.UNKNOWN,
  val score: Double? = null,
  val reasoning: String? = null,
) {
  companion object {
    val UNKNOWN = Confidence()

    fun high(reasoning: String? = null) = Confidence(ConfidenceLevel.HIGH, null, reasoning)

    fun medium(reasoning: String? = null) = Confidence(ConfidenceLevel.MEDIUM, null, reasoning)

    fun low(reasoning: String? = null) = Confidence(ConfidenceLevel.LOW, null, reasoning)
  }
}

enum class ConfidenceLevel(val wire: String) {
  HIGH("high"),
  MEDIUM("medium"),
  LOW("low"),
  UNKNOWN("unknown"),
  ;

  companion object {
    fun fromWire(raw: String?): ConfidenceLevel? =
      entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) }
  }
}
