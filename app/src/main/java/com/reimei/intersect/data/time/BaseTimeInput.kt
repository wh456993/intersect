package com.reimei.intersect.data.time

import kotlin.math.absoluteValue

/**
 * 时间管理器(基准时间页)的**单行掩码输入**(U2):一整格输入,边打数字边补分隔符。
 *
 * 显示形态固定为 `XXXX/XX/XX/XX:XX/`(年 4 位 / 月 / 日 / 时:分 / 末尾斜杠后缀),
 * 用户只敲数字(年份可带前导 `+` / `-`),输入 `200612181919` 就长成 `2006/12/18/19:19/`。
 * 未填的位置仍是占位 `X`(界面按浅灰画),已填的数字按正文色画。
 *
 * 为什么单拎一层纯 Kotlin:偏移映射(原串 ↔ 掩码串的游标位置)最容易算错,而 Compose 里
 * 出错的症状只是「光标跳一下」,很难在真机上倒查。这里全部是纯函数,JVM 单测直接钉住;
 * 页面只把它接到 `VisualTransformation` 与 `BaseTimeForm` 上。
 *
 * **不改解析规则**:掩码拆出来的年 / 月 / 日 / 时 / 分原样塞回 [BaseTimeForm],
 * 校验与拼文本仍由 [BaseTimeForm.validate] / [BaseTimeForm.toText] 负责。
 * 唯一的约定是年份固定占 4 格:年份 302 在掩码里写成 `0302`(`BaseTimeForm.parseYear` 认前导零)。
 */
object BaseTimeInput {

  /** 空值占位文本。 */
  const val PLACEHOLDER = "XXXX/XX/XX/XX:XX/"

  /** 年 / 月 / 日 / 时 / 分各占几位数字。 */
  const val YEAR_DIGITS = 4
  const val MONTH_DIGITS = 2
  const val DAY_DIGITS = 2
  const val HOUR_DIGITS = 2
  const val MINUTE_DIGITS = 2

  /** 最多 12 位数字。 */
  const val MAX_DIGITS = YEAR_DIGITS + MONTH_DIGITS + DAY_DIGITS + HOUR_DIGITS + MINUTE_DIGITS

  /** 掩码串的总长度(不含前导正负号)。 */
  const val DISPLAY_LENGTH = MAX_DIGITS + 5 // / / / : /

  /** 掩码拆出来的五个字段(未填的位置是空串)。 */
  data class Fields(
    val year: String = "",
    val month: String = "",
    val day: String = "",
    val hour: String = "",
    val minute: String = "",
  )

  /**
   * 渲染结果:[text] 是掩码串,[rawOffsets] 是原串每个字符在掩码串里的下标。
   *
   * 有了 [rawOffsets] 就能算出双向的游标偏移(见 [rawToDisplay] / [displayToRaw])。
   */
  data class Rendered(val text: String, val rawOffsets: IntArray)

  /** 输入过滤:只留数字与**首位**正负号,数字最多 [MAX_DIGITS] 位。 */
  fun sanitize(input: String): String {
    if (input.isEmpty()) return ""
    var rest = input
    var sign = ""
    val first = rest[0]
    if (first == '-' || first == '\uFF0D') {
      sign = "-"
      rest = rest.substring(1)
    } else if (first == '+' || first == '\uFF0B') {
      sign = "+"
      rest = rest.substring(1)
    }
    val digits = buildString {
      for (c in rest) {
        if (c in '0'..'9') {
          append(c)
          if (length >= MAX_DIGITS) break
        }
      }
    }
    return sign + digits
  }

  /** 掩码串:未填位填 `X`,分隔符与原样一致(含末尾斜杠)。 */
  fun render(raw: String): Rendered {
    val signLen = signLength(raw)
    val digits = raw.substring(signLen)
    val out = StringBuilder(DISPLAY_LENGTH + signLen)
    val offsets = IntArray(raw.length)
    val sign = if (signLen == 1) raw[0] else ' '
    var d = 0
    fun flushGroup(size: Int, separator: Char?) {
      repeat(size) {
        if (d < digits.length) {
          val c = digits[d]
          val pos = out.length
          out.append(c)
          offsets[signLen + d] = pos
          d++
        } else {
          out.append('X')
        }
      }
      if (separator != null) out.append(separator)
    }
    if (signLen == 1) {
      offsets[0] = 0
      out.append(sign)
    }
    flushGroup(YEAR_DIGITS, '/')
    flushGroup(MONTH_DIGITS, '/')
    flushGroup(DAY_DIGITS, '/')
    flushGroup(HOUR_DIGITS, ':')
    flushGroup(MINUTE_DIGITS, '/')
    return Rendered(out.toString(), offsets)
  }

  /** 掩码串的展示文本(与 [render] 同源,不带颜色信息)。 */
  fun display(raw: String): String = render(raw).text

  /**
   * 原串 → 五个字段。
   *
   * 年份带上前导正负号(保留 [BaseTimeForm.parseYear] 的写法);不足位的位置是空串,
   * 让 [BaseTimeForm.validate] 给出原本那句错误提示,不另造一套话术。
   */
  fun fields(raw: String): Fields {
    val signLen = signLength(raw)
    val digits = raw.substring(signLen)
    val sign = if (signLen == 1) raw.substring(0, 1) else ""
    fun take(start: Int, len: Int): String =
      if (digits.length <= start) "" else digits.substring(start, minOf(digits.length, start + len))
    return Fields(
      year = sign + take(0, YEAR_DIGITS),
      month = take(YEAR_DIGITS, MONTH_DIGITS),
      day = take(YEAR_DIGITS + MONTH_DIGITS, DAY_DIGITS),
      hour = take(YEAR_DIGITS + MONTH_DIGITS + DAY_DIGITS, HOUR_DIGITS),
      minute = take(MAX_DIGITS - MINUTE_DIGITS, MINUTE_DIGITS),
    )
  }

  /** 把原串代进表单:模式与纪年名不动,只换时间五项。 */
  fun applyTo(form: BaseTimeForm, raw: String): BaseTimeForm {
    val f = fields(raw)
    return form.copy(
      year = f.year,
      month = f.month,
      day = f.day,
      hour = f.hour,
      minute = f.minute,
    )
  }

  /**
   * 表单 → 原串(进来的初值还原成掩码输入)。
   *
   * 年按 4 位左补零(302 → `0302`)、其余各按 2 位左补零;哪一项读不成数字就在那里停下 ——
   * 残缺的原串照样能展示,只是校验会拦住「完成」。
   */
  fun rawOf(form: BaseTimeForm): String {
    val parsed = BaseTimeForm.parseYear(form.year) ?: return ""
    val sign = when {
      parsed.value < 0 -> "-"
      parsed.plus -> "+"
      else -> ""
    }
    val out = StringBuilder(sign)
    out.append(parsed.value.absoluteValue.toString().padStart(YEAR_DIGITS, '0'))
    val rest = listOf(form.month, form.day, form.hour, form.minute)
    for (item in rest) {
      val value = item.trim().toIntOrNull() ?: break
      val text = value.toString()
      if (text.length > 2) break
      out.append(text.padStart(2, '0'))
    }
    return out.toString()
  }

  /** 原串游标位置 → 掩码串游标位置(落在分隔符之后时继续往前顶到下一个数字位)。 */
  fun rawToDisplay(raw: String, offset: Int): Int {
    if (raw.isEmpty()) return 0
    val rendered = render(raw)
    val clamped = offset.coerceIn(0, raw.length)
    if (clamped == 0) return 0
    return rendered.rawOffsets[clamped - 1] + 1
  }

  /** 掩码串游标位置 → 原串游标位置(分隔符上的游标归到它前面那个数字之后)。 */
  fun displayToRaw(raw: String, offset: Int): Int {
    if (raw.isEmpty()) return 0
    val rendered = render(raw)
    var result = 0
    for (i in rendered.rawOffsets.indices) {
      if (rendered.rawOffsets[i] < offset) result = i + 1 else break
    }
    return result.coerceIn(0, raw.length)
  }

  private fun signLength(raw: String): Int =
    if (raw.isNotEmpty() && (raw[0] == '-' || raw[0] == '+')) 1 else 0
}
