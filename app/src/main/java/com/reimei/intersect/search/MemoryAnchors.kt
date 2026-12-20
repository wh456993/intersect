package com.reimei.intersect.search

/**
 * 记忆「锚点」的规范化与切词(P2)—— 纯函数,不碰数据库、不碰 Android API。
 *
 * 本轮口径(已拍板):**锚点同一语义 = 文本规范化后一致** —— 去空白、去标点、全半角统一、
 * 大小写统一、数字与日期写法归一。真正的语义归并(同义改写、指代)以后再做,这里不做。
 *
 * 归一之后切成「锚点集合」:ASCII 字母数字串 + 汉字二元组 + 单个汉字。
 * 一条记忆与一个问题共享的锚点数 ≥ 2(见 [MemoryRanking.PROMOTE_ANCHOR_HITS])时,
 * 这条记忆才算「锚定命中」—— 只共享一个常见词(「明天」「用户」)不算。
 */
object MemoryAnchors {

  /** 日期写法的归一:2006年12月18日 / 2006-12-18 / 2006/12/18 → 20061218。 */
  private val DATE = Regex("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?")

  /**
   * 规范化(给「比较两段文本是不是同一串」用):全角→半角、转小写、日期归一,
   * 再**去掉全部空白与标点**,只留下字母、数字与汉字。
   *
   * 数字不单独归一(不剥前导零):「05 号」与「5 号」是否同义不属于本轮口径,做了反而会把
   * 号码类的内容混在一起。
   */
  fun normalize(text: String): String {
    val prepared = prepare(text)
    if (prepared.isEmpty()) return ""
    val out = StringBuilder(prepared.length)
    for (ch in prepared) if (ch.isLetterOrDigit()) out.append(ch)
    return out.toString()
  }

  /** 规范化前两步(全角→半角、转小写、日期归一),**保留标点与空白** —— 切词要靠它们断句。 */
  private fun prepare(text: String): String {
    if (text.isEmpty()) return ""
    val half = buildString(text.length) {
      for (ch in text) {
        append(
          when {
            ch.code == 0x3000 -> ' '
            ch.code in 0xFF01..0xFF5E -> (ch.code - 0xFEE0).toChar()
            else -> ch
          }
        )
      }
    }.lowercase()
    return DATE.replace(half) { m ->
      val (y, mo, d) = m.destructured
      val month = mo.trimStart('0').ifEmpty { "0" }
      val day = d.trimStart('0').ifEmpty { "0" }
      "$y$month$day"
    }
  }

  /**
   * 锚点集合:规范化后切出的「可对齐片段」。
   *
   * - ASCII 字母数字串:整串当一个锚点(长度 ≥ 2;空白与标点会把它们断成各自的词);
   * - 连续汉字:长度 1 时是整个字,长度 ≥ 2 时取**二元组**(相邻两字一锚点)。
   *
   * 二元组而不是整句:一句十几字的总结与一句提问不可能整句相等,而共享两个二元组
   * 已经足以说明它们在说同一件事。
   */
  fun tokens(text: String): Set<String> {
    val prepared = prepare(text)
    if (prepared.isEmpty()) return emptySet()
    val out = LinkedHashSet<String>()
    val run = StringBuilder()
    var runAscii = false

    fun flush() {
      if (run.isEmpty()) return
      val s = run.toString()
      run.setLength(0)
      if (runAscii) {
        if (s.length >= 2) out.add(s)
      } else if (s.length == 1) {
        out.add(s)
      } else {
        for (i in 0 until s.length - 1) out.add(s.substring(i, i + 2))
      }
    }

    for (ch in prepared) {
      if (!ch.isLetterOrDigit()) {
        flush()
        continue
      }
      val ascii = ch.code < 0x80
      if (run.isNotEmpty() && ascii != runAscii) flush()
      runAscii = ascii
      run.append(ch)
    }
    flush()
    return out
  }

  /** 一条文本与给定的查询锚点集合,共享了多少个**不同**锚点。 */
  fun hits(text: String, queryTokens: Set<String>): Int {
    if (queryTokens.isEmpty()) return 0
    var count = 0
    for (token in tokens(text)) if (token in queryTokens) count++
    return count
  }
}
