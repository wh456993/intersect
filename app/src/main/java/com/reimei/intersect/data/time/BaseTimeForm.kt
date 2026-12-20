package com.reimei.intersect.data.time

/**
 * 时间管理器的模式(附录 A):现实 = 公元纪年,架空 = 自带纪年名。
 *
 * 打开时间管理器先选模式,两种模式下都按「年 / 月 / 日 / 时 / 分」分字段填,
 * 区别只在架空模式多一个纪年名。
 */
enum class BaseTimeMode(val label: String) {
  /** 现实:公元纪年,没有纪年名。 */
  REAL("现实"),

  /** 架空:纪年名 + 年 / 月 / 日 / 时 / 分。 */
  FICTION("架空"),
}

/**
 * 时间管理器(基准时间页)的**分字段输入**(界面状态,不落盘)。
 *
 * 为什么单独一层:界面上的 5 个(架空是 6 个)输入框各自是字符串,校验与拼回
 * [BaseTime] 的文本格式这一套逻辑不该写在 Compose 里 —— 放这里纯 Kotlin,单测能直接盯住:
 * 年份的正负号、纪年名规则(≤10 字 / 不含数字 / 不含「公元前」「公元后」)、日期是否真存在。
 *
 * 保存仍交回**文本**([toText],与 [SceneCalendar.label] 同源),下游的
 * [BaseTime.parseOrEmpty] / [BaseTime.mergeInto] 一行没改。
 *
 * 年份写法(附录 A):`-200` = 该纪年之前的年份(公元纪年时就是公元前 200 年),
 * `+500` 与 `500` 都表示公元 / 该纪年之后的第 500 年 —— 两种写法都认,也都能原样展示。
 */
data class BaseTimeForm(
  val mode: BaseTimeMode = BaseTimeMode.REAL,
  val eraName: String = "",
  val year: String = "",
  val month: String = "",
  val day: String = "",
  val hour: String = "",
  val minute: String = "",
) {
  /** 纪年名只在架空模式生效:现实模式是公元纪年,没有纪年名。 */
  fun effectiveEraName(): String = if (mode == BaseTimeMode.FICTION) eraName.trim() else ""

  /**
   * 校验:通过返回 null,不通过返回一句原因(文案见 [Companion] 里的常量)。
   *
   * [preserveEraName] 是**旧角色原有**的纪年名(祖父条款):这份名字原样没改时不再按
   * 新规则(≤10 字 / 禁前后关系词)拦下 —— 旧数据可能真有 11~12 个字或带「公元前」的名字,
   * 不能因为改了规则就把人家的时间锁死改不动。换成另一种名字就还是要守新规则。
   */
  fun validate(preserveEraName: String = ""): String? {
    val era = effectiveEraName()
    if (mode == BaseTimeMode.FICTION) {
      if (era.isEmpty()) return ERR_ERA_EMPTY
      if (era != preserveEraName.trim()) {
        if (era.length > SceneConfig.ERA_NAME_MAX_CHARS) return ERR_ERA_LONG
        if (era.any { it.isDigit() }) return ERR_ERA_DIGIT
        if (SceneConfig.ERA_FORBIDDEN_WORDS.any { era.contains(it) }) return ERR_ERA_ORDER
      }
    }
    val parsedYear = parseYear(year) ?: return ERR_YEAR
    val mo = month.trim().toIntOrNull() ?: return ERR_MONTH
    if (mo !in 1..12) return ERR_MONTH
    val d = day.trim().toIntOrNull() ?: return ERR_DAY
    if (d !in 1..SceneCalendar.daysInMonth(parsedYear.value, mo)) return ERR_DAY
    val h = hour.trim().toIntOrNull() ?: return ERR_HOUR
    val mi = minute.trim().toIntOrNull() ?: return ERR_MINUTE
    if (mi !in 0..59) return ERR_MINUTE
    // 24:00 归一到次日 00:00(与 SceneCalendar.parse 同一口径)
    if (h !in 0..23 && !(h == 24 && mi == 0)) return ERR_HOUR
    return null
  }

  /** 拼成与 [SceneCalendar.label] 同源的保存文本;校验不过返回 null。 */
  fun toText(preserveEraName: String = ""): String? {
    if (validate(preserveEraName) != null) return null
    val parsedYear = parseYear(year) ?: return null
    val mo = month.trim().toIntOrNull() ?: return null
    val d = day.trim().toIntOrNull() ?: return null
    val h = hour.trim().toIntOrNull() ?: return null
    val mi = minute.trim().toIntOrNull() ?: return null
    var days = SceneCalendar.anchorOf(parsedYear.value, mo, d)
    var minuteOfDay = h * 60 + mi
    if (minuteOfDay >= 24 * 60) {
      days += 1
      minuteOfDay -= 24 * 60
    }
    return SceneCalendar.label(days, minuteOfDay, effectiveEraName(), parsedYear.plus)
  }

  companion object {
    const val ERR_ERA_EMPTY = "纪年名必须填"
    const val ERR_ERA_LONG = "纪年名最多 10 个字"
    const val ERR_ERA_DIGIT = "纪年名不能含数字"
    const val ERR_ERA_ORDER = "纪年名不能含「公元前」或「公元后」"
    const val ERR_YEAR = "年份要填 -9999 到 9999 的整数,可带正负号"
    const val ERR_MONTH = "月份要填 1 到 12 的整数"
    const val ERR_DAY = "这一天在这个月里不存在"
    const val ERR_HOUR = "小时要填 0 到 23 的整数"
    const val ERR_MINUTE = "分钟要填 0 到 59 的整数"

    /** 当前状态 → 表单(纪年名为空 = 现实模式;年份按存储的正负号与 `+` 还原)。 */
    fun of(state: ClockState): BaseTimeForm {
      val (y, mo, d) = SceneCalendar.civilOfAnchor(state.dateAnchor)
      val minute = Period.normalize(state.exactTime)
      val era = state.eraName.trim()
      val yearText = if (y < 0) y.toString() else if (state.eraPlusSign) "+$y" else y.toString()
      return BaseTimeForm(
        mode = if (era.isEmpty()) BaseTimeMode.REAL else BaseTimeMode.FICTION,
        eraName = era,
        year = yearText,
        month = mo.toString(),
        day = d.toString(),
        hour = (minute / 60).toString(),
        minute = (minute % 60).toString(),
      )
    }

    /**
     * 已有的文本(空白 = 出厂基准)→ 表单。
     *
     * 看不懂的旧文本按出厂基准展开(分字段的界面没有地方展示一段读不懂的原文),
     * 此时「完成」会把它写成出厂基准 —— 与原先「清空 = 回到出厂基准」同一个结果。
     */
    fun ofText(text: String?): BaseTimeForm = of(BaseTime.parseOrEmpty(text) ?: BaseTime.DEFAULT)

    /**
     * 年份字段 → 数值与「是否显式带 `+`」。
     *
     * 认 `+500` / `500` / `-200`,也认全角正负号;其它一律 null(调用方据此拒绝,不猜)。
     * 数值范围 [SceneConfig.MIN_YEAR]..[SceneConfig.MAX_YEAR];负数是**该纪年之前**的年份。
     */
    fun parseYear(raw: String): ParsedYear? {
      val text = raw.trim().replace('\uFF0B', '+').replace('\uFF0D', '-')
      if (text.isEmpty()) return null
      var plus = false
      var negative = false
      var rest = text
      if (rest.startsWith("+")) {
        plus = true
        rest = rest.substring(1)
      } else if (rest.startsWith("-")) {
        negative = true
        rest = rest.substring(1)
      }
      if (rest.isEmpty() || rest.length > 4 || rest.any { !it.isDigit() }) return null
      val digits = rest.toIntOrNull() ?: return null
      val value = if (negative) -digits else digits
      if (value < SceneConfig.MIN_YEAR || value > SceneConfig.MAX_YEAR) return null
      return ParsedYear(value, plus)
    }
  }
}

/** [BaseTimeForm.parseYear] 的结果:年份数值(负数 = 该纪年之前)与是否显式写了 `+`。 */
data class ParsedYear(val value: Int, val plus: Boolean)
