package com.reimei.intersect.i18n

import com.reimei.intersect.data.LangSetting

/**
 * 取一段界面文案:中文原文就是 key,英文查 [EnStrings] 里的对照表。
 *
 * 用「中文原文当 key」是故意的:调用点的写法与原来完全一样(t("设置")),
 * 对照表里查不到时原样返回中文,所以漏翻一处只会显示中文,不会露出占位符。
 *
 * 函数内部读了 [LangSetting.english] 这个 Compose 状态,在组合里调用即登记依赖,
 * 切换语言时读过文案的组合会自动重组,不需要重建 Activity。
 */
fun t(zh: String): String {
  // 先读状态再判断:英文关着的时候也要登记依赖,否则切到英文不会重组
  if (!LangSetting.english) return zh
  return translate(zh)
}

/**
 * 不读语言开关的翻译(整句表 → 规则表 → 分段):[t] 与单测共用同一份逻辑。
 *
 * 单测直接调这里的意义:规则表的顺序(谁在前面)与分段兜底都是行为的一部分,
 * 测试里另抄一份的话,抄错了测试照样绿,界面照样漏翻。
 */
internal fun translate(zh: String): String {
  if (zh.isEmpty()) return zh
  EnStrings.exact[zh]?.let { return it }
  return matchPattern(zh)
}

/**
 * 带变量的文案:模板里用 {0} / {1} 占位,中文与英文共用一套占位符。
 *
 * 源码里写 `t("已选中 {0} 条", n)`,对照表里的英文模板也写 `{0}`,
 * 这样英文语序与中文不同也能对得上。
 */
fun t(zh: String, vararg args: Any?): String {
  val pattern = if (LangSetting.english) EnStrings.exact[zh] ?: zh else zh
  if (args.isEmpty()) return pattern
  val sb = StringBuilder(pattern.length + 16)
  var i = 0
  while (i < pattern.length) {
    val c = pattern[i]
    if (c == '{') {
      val end = pattern.indexOf('}', i + 1)
      val index = if (end > i + 1) pattern.substring(i + 1, end).toIntOrNull() else null
      if (index != null && index in args.indices) {
        sb.append(args[index]?.toString() ?: "")
        i = end + 1
        continue
      }
    }
    sb.append(c)
    i++
  }
  return sb.toString()
}

/** 句子里的名字、数字拼出来的字符串(如「找到 3 条记录」)按规则表反查。 */
private fun matchPattern(zh: String): String {
  if (!HAS_CJK.containsMatchIn(zh)) return zh
  val segments = if (zh.contains(SEGMENT_SEP)) zh.split(SEGMENT_SEP) else null
  // 结算行、规则行这类「A · B · C」是几个独立字段拼出来的:先按分段各翻各的。
  // 必须排在规则表之前 —— 贪婪的单变量规则(如「输入 (.+)」)会把整行当成一个变量吞掉,
  // 结果只有第一段被翻,后面几段原样留在中文里。
  if (segments != null) {
    val joined = segments.joinToString(SEGMENT_SEP) { translate(it) }
    // 只有整行都不再有中文残留时才采用分段结果:还留着中文的多半是用户数据(纪年名之类),
    // 交给规则表处理更合适(那边有「只翻前缀」这类专门规则)。
    if (joined != zh && !HAS_CJK.containsMatchIn(joined)) return joined
  }
  val rules = EnStrings.patterns
  for (index in rules.indices) {
    val rule = rules[index]
    val match = rule.first.matchEntire(zh) ?: continue
    return rule.second(match)
  }
  // 规则表也没命中:退回分段的部分翻译,至少把认得出来的那几段翻掉
  if (segments != null) {
    val parts = segments.map { part -> EnStrings.exact[part] ?: matchPattern(part) }
    if (parts != segments) return parts.joinToString(SEGMENT_SEP)
  }
  return zh
}

/** 多段文案的分隔符(规模概览、状态条用它把几个独立片段拼成一行)。 */
private const val SEGMENT_SEP = " · "

private val HAS_CJK = Regex("[\\u4e00-\\u9fff]")

/** 规则表里取第 n 个捕获组。 */
internal fun MatchResult.g(n: Int): String = groupValues[n]

/** 规则表里对捕获到的中文再查一次对照表(处理「全部 + 维度名」这类拼接)。 */
internal fun inner(zh: String): String = EnStrings.exact[zh] ?: zh

/**
 * 拼接行里的子片段:先查整句表,查不到再走一遍规则表。
 *
 * 用于「默认档 + 一档价」「时段 + 窗口 + 单价」这种由两三段拼出来的行 —— 只查整句表的话
 * 子片段(本身是规则拼出来的)永远翻不出英文。只递归一层,不做无限下钻。
 */
internal fun deep(zh: String): String = EnStrings.exact[zh] ?: matchPattern(zh)
