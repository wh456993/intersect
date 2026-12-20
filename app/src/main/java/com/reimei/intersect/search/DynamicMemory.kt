package com.reimei.intersect.search

import com.reimei.intersect.data.TokenEstimator

/**
 * 动态记忆的**取数与裁切**(P1)—— 纯函数,不碰数据库、不发请求、不碰 Android API。
 *
 * 三条写死的数字(任务书拍板):
 * - 最多 [MAX_ITEMS] 条;
 * - 每条最多 [MAX_CHARS] 字(超出截断);
 * - 注入总预算 [TOKEN_BUDGET] token(整块估算,超出按**最低分优先砍**)。
 *
 * 它只负责「拿到一堆已经排好序的候选之后怎么办」;检索、打分、权重都在别处
 * ([DynamicMemoryRecall] / [MemoryRanking])。
 */
object DynamicMemory {

  /** 动态记忆最多注入几条。 */
  const val MAX_ITEMS = 3

  /** 每条正文最多留多少个字。 */
  const val MAX_CHARS = 240

  /** 整块(标题 + 编号 + 正文)的 token 预算。 */
  const val TOKEN_BUDGET = 1024

  /** 注入块的标题(与状态快照里的【记忆库】区分开:那是固定快照,这是检索结果)。 */
  const val SECTION_TITLE = "【相关记忆】"

  /** 一条被选中的动态记忆。 */
  data class Pick(val uid: String, val text: String, val score: Double, val source: String)

  /**
   * 选出最终要注入的若干条。
   *
   * 顺序:去空 / 去重 / 剔除与固定快照重复的正文 → 按分数降序取前 [maxItems] 条 →
   * 每条截到 [maxChars] 字 → 整块估算超过 [budget] 时**从最低分那条开始整条砍掉**,
   * 直到装得下(不切半条:留半句记忆比不留更容易误导模型)。
   */
  fun select(
    input: List<Pick>,
    excludedTexts: Set<String> = emptySet(),
    maxItems: Int = MAX_ITEMS,
    maxChars: Int = MAX_CHARS,
    budget: Int = TOKEN_BUDGET,
  ): List<Pick> {
    if (maxItems <= 0) return emptyList()
    val excluded = excludedTexts.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val seen = HashSet<String>()
    val picked = input
      .asSequence()
      .filter { it.text.isNotBlank() }
      .sortedByDescending { it.score }
      .map { it.copy(text = clip(it.text.trim(), maxChars)) }
      .filter { it.text.isNotEmpty() }
      .filter { it.text !in excluded }
      .filter { seen.add(it.text) }
      .take(maxItems)
      .toMutableList()
    while (picked.isNotEmpty() && TokenEstimator.estimate(block(picked)) > budget) {
      // 已按分数降序:末尾就是最低分那条
      picked.removeAt(picked.lastIndex)
    }
    return picked
  }

  /** 拼成注入块的正文(纯文本,不含任何内部元信息:没有 uid、没有分数、没有轮次)。 */
  fun block(picks: List<Pick>): String = blockTexts(picks.map { it.text })

  /**
   * 同上,直接给正文列表。空列表返回空串(调用方据此整条省略)。
   *
   * 名字不叫 block:JVM 擦除之后 `List<Pick>` 与 `List<String>` 是同一个签名,会撞车。
   */
  fun blockTexts(texts: List<String>): String {
    val clean = texts.map { it.trim() }.filter { it.isNotEmpty() }
    if (clean.isEmpty()) return ""
    return SECTION_TITLE + "\n" +
      clean.mapIndexed { index, text -> "${index + 1}. $text" }.joinToString("\n")
  }

  /** 按字数截断(留一个省略号,让人知道被截过)。 */
  private fun clip(text: String, maxChars: Int): String {
    if (maxChars <= 0) return ""
    if (text.length <= maxChars) return text
    return text.substring(0, maxChars) + "..."
  }
}
