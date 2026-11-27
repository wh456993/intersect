package com.reimei.intersect.data.world

import com.reimei.intersect.data.Item
import com.reimei.intersect.data.clock.TimeFormatter

/**
 * 模块 2.3 —— 上下文注入器:把 [WorldState] 拼成一段**绝对不含阿拉伯数字**的文本。
 *
 * 拼装顺序固定(地点 → 身体 → 状态 → 天气 → 时间 → 随身物品 → 空间),
 * 标题与时间子系统那套 `[时间规则] / [导演时间事件]` 同一个写法:方括号里是状态标记,不是台词。
 *
 * 两道保险:
 * 1. [sanitize] 先把所有阿拉伯数字(半角与全角)换成中文数字 —— 用户填的地点是「第三医院 3 楼」,
 *    注入里会变成「第三医院 三 楼」,不会被模型当成数值念出来;
 * 2. 拼完之后用 [TimeFormatter.hasArabicDigit] 自检,残留就抛 [IllegalStateException]
 *    (属于本类的 bug,不该静默放过)。
 */
object ContextInjector {

  /** 注入块标题。 */
  const val HEADER = "[世界状态]"

  /** 物品小节的标题。 */
  const val ITEM_SECTION = "随身物品"

  /** 空间小节的标题。 */
  const val SPACE_SECTION = "附近空间"

  /**
   * 拼装注入文本。
   *
   * @param state 世界状态
   * @param items 当前会话名下的物品(来自 [ItemManager])
   * @param spaces 空间拓扑(来自 [SpaceManager]);空列表时整节省略
   */
  fun inject(
    state: WorldState,
    items: List<Item> = emptyList(),
    spaces: List<Space> = emptyList(),
  ): String {
    val body = buildString {
      append(HEADER)
      append('\n').append("地点:").append(SemanticMapper.locationWord(state.location))
      append('\n').append("身体:").append(SemanticMapper.hpWord(state.hp))
      append('\n').append("腹中:").append(SemanticMapper.hungerWord(state.hunger))
      if (state.statusTags.isNotEmpty()) {
        append('\n').append("状态:").append(state.statusTags.joinToString("、"))
      }
      append('\n').append("天气:").append(SemanticMapper.weatherWord(state.timeState.weather))
      append('\n').append("时间:").append(TimeFormatter.formatForModel(state.timeState))
      val itemLine = itemLine(items)
      if (itemLine.isNotEmpty()) append('\n').append(itemLine)
      val spaceLine = spaceLine(spaces)
      if (spaceLine.isNotEmpty()) append('\n').append(spaceLine)
    }
    val sanitized = sanitize(body)
    check(!TimeFormatter.hasArabicDigit(sanitized)) { "世界状态注入里不允许出现阿拉伯数字:$sanitized" }
    return sanitized
  }

  /** 物品小节(名称 + 状态,状态为空时只写名称)。没有物品时返回空串。 */
  fun itemLine(items: List<Item>): String {
    val usable = items.filter { it.name.isNotBlank() }
    if (usable.isEmpty()) return ""
    return ITEM_SECTION + ":" + usable.joinToString("、") { item ->
      val status = item.status.trim()
      if (status.isEmpty()) item.name else "${item.name}($status)"
    }
  }

  /** 空间小节(`名字 · 随行 N 人` 里的数字会被 [sanitize] 换成中文)。 */
  fun spaceLine(spaces: List<Space>): String {
    val usable = spaces.filter { it.name.isNotBlank() }
    if (usable.isEmpty()) return ""
    return SPACE_SECTION + ":" + usable.joinToString("、") { it.label() }
  }

  /**
   * 阿拉伯数字 → 中文数字(逐位,涵盖 Unicode 全部十进制数字:半角 `0-9`、全角 `0-9`、
   * 阿拉伯-印度数字 `١٢٣` 都会变成中文)。
   *
   * 「3 楼」变成「三 楼」、「2026」变成「二零二六」:读起来仍通顺,但不再是一个可被引用的数值。
   */
  fun sanitize(text: String): String {
    if (!text.any { isArabic(it) }) return text
    val out = StringBuilder(text.length)
    text.forEach { c -> if (isArabic(c)) out.append(chineseDigitOf(c)) else out.append(c) }
    return out.toString()
  }

  /** 这个字符是十进制数字吗(用 [Char.isDigit],涵盖 Unicode Nd 类:半角 / 全角 / 其它文字的数字)。 */
  fun isArabic(c: Char): Boolean = c.isDigit()

  private val CHINESE_DIGITS = charArrayOf('零', '一', '二', '三', '四', '五', '六', '七', '八', '九')

  private fun chineseDigitOf(c: Char): Char {
    val value = Character.getNumericValue(c)
    return if (value in 0..9) CHINESE_DIGITS[value] else c
  }
}
