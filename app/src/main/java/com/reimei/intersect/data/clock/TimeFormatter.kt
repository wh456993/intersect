package com.reimei.intersect.data.clock

/**
 * 模块 1.1 —— 四个格式化**纯函数**,四种读者各要一种形态。
 *
 * | 函数 | 读者 | 形态 |
 * |---|---|---|
 * | [formatUiExplicit] | 界面显式展示 | `8时05分 (上午)` |
 * | [formatUiImplicit] | 界面隐式展示 | `8时05分` |
 * | [formatForModel] | 注入大模型 | `五月六日 星期三 [上午]` |
 * | [formatSystemRaw] | 系统底层/日志 | `第三纪 2026年,5月,6日,8时22分31秒` |
 *
 * 硬约束:**[formatForModel] 的输出里不许出现阿拉伯数字**。模型的报时违规大多来自
 * 「看到 `8:22` 就把它念出来」,所以注入文本一律用中文数字,并用 [hasArabicDigit] 自检
 * (注入层 [com.reimei.intersect.data.world.ContextInjector] 会再查一次)。
 */
object TimeFormatter {

  /** 界面显式:时刻 + 时段语义词。 */
  fun formatUiExplicit(state: TimeState): String {
    val civil = state.civil
    return "${civil.hour}时${pad2(civil.minute)}分 (${state.periodWord})"
  }

  /** 界面显式(只需一个毫秒时刻时用默认时段表)。 */
  fun formatUiExplicit(millis: Long): String = formatUiExplicit(TimeState.of(millis))

  /** 界面隐式:只有时刻。 */
  fun formatUiImplicit(state: TimeState): String {
    val civil = state.civil
    return "${civil.hour}时${pad2(civil.minute)}分"
  }

  fun formatUiImplicit(millis: Long): String = formatUiImplicit(TimeState.of(millis))

  /**
   * 注入模型:月日 + 星期 + 时段语义词,全程中文数字。
   *
   * 形态固定为 `<月>月<日>日 <星期> [<时段词>]`:方括号里是**状态标记**而不是台词,
   * 与 `TimeInject` 那套 `[时间规则] / [临时时间事实]` 的写法一致。
   */
  fun formatForModel(state: TimeState): String {
    val civil = state.civil
    return "${ChineseNumerals.number(civil.month)}月${ChineseNumerals.number(civil.day)}日 " +
      "${civil.weekdayName} [${state.periodWord}]"
  }

  fun formatForModel(millis: Long): String = formatForModel(TimeState.of(millis))

  /**
   * 系统底层:`<历法> 年,月,日,时,分,秒`。
   *
   * 这是**唯一允许带阿拉伯数字**的形态(它是给日志与调试看的,不进提示词),也是唯一
   * 按需求原文使用全角逗号分隔的格式串 —— 需求给的就是「XXXX年,XX月,XX日,XX时XX分XX秒」。
   * 历法名非空时拼在年份前面,与 `SceneCalendar.label` 的写法保持同一个顺序。
   */
  fun formatSystemRaw(state: TimeState): String {
    val civil = state.civil
    val era = state.eraName.trim()
    val head = if (era.isEmpty()) "${civil.year}年" else "$era ${civil.year}年"
    return "$head,${civil.month}月,${civil.day}日," +
      "${civil.hour}时${pad2(civil.minute)}分${pad2(civil.second)}秒"
  }

  fun formatSystemRaw(millis: Long, eraName: String = ""): String =
    formatSystemRaw(TimeState.of(millis, eraName))

  /** 文本里含有阿拉伯数字吗(注入前的硬校验用;涵盖 Unicode 全部十进制数字,不只是半角)。 */
  fun hasArabicDigit(text: String): Boolean = text.any { it.isDigit() }

  /** 补零。不用 `String.format`:它跟着默认 Locale 走,阿拉伯语环境会输出阿拉伯数字。 */
  private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()
}

/**
 * 中文数字(0..99 与逐位读法)。只服务 [TimeFormatter.formatForModel]。
 *
 * 刻意不做千位以上的读法:注入文本只用到月(1..12)与日(1..31)。
 */
internal object ChineseNumerals {
  private val DIGITS = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

  /** 1..99 → 中文数字。 */
  fun number(value: Int): String {
    if (value < 0) return "负" + number(-value)
    if (value < 10) return DIGITS[value]
    if (value < 20) return "十" + if (value % 10 == 0) "" else DIGITS[value % 10]
    val tens = DIGITS[value / 10] + "十"
    return if (value % 10 == 0) tens else tens + DIGITS[value % 10]
  }
}
