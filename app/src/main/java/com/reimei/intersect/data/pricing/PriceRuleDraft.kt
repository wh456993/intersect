package com.reimei.intersect.data.pricing

import java.math.BigDecimal
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/**
 * 价格规则的**编辑草稿**(阶段 4-B)。
 *
 * 为什么要有这一层:界面上的输入框永远是文本,而且用户中途会打出 `2.` / `09:` 这种半成品。
 * 所以「文本 → [PriceRule]」的转换必须是一个**可单测的纯函数**,不能塞在 composable 里 ——
 * 否则「负价能不能存进去」「22:00-06:00 到底算不算跨午夜」这类问题只能靠肉眼点界面验证。
 *
 * 三条规矩:
 * 1. 金额一律 [BigDecimal](经 [Decimal.parse]),不经过 Double;
 * 2. 解析不出来就**报错让人改**,不静默当 0(静默归零会让历史账变成假的);
 * 3. 结构校验复用 [PriceRuleValidator] 与 [PricePeriod.covers],不另写一套判断。
 */
data class RateDraft(
  val input: String = "",
  val cacheHit: String = "",
  val cacheMiss: String = "",
  val output: String = "",
  val currency: String = "CNY",
  val unitTokens: String = DEFAULT_UNIT_TOKENS.toString(),
) {
  companion object {
    fun of(rate: PriceRate): RateDraft = RateDraft(
      input = Decimal.plain(rate.input),
      cacheHit = Decimal.plain(rate.cacheHit),
      cacheMiss = Decimal.plain(rate.cacheMiss),
      output = Decimal.plain(rate.output),
      currency = rate.currency,
      unitTokens = rate.unitTokens.toString(),
    )
  }
}

/** 一档价的解析结果。 */
sealed interface RateParse {
  data class Ok(val rate: PriceRate) : RateParse
  data class Invalid(val why: List<String>) : RateParse

  val rateOrNull: PriceRate? get() = (this as? Ok)?.rate
  val problems: List<String> get() = (this as? Invalid)?.why.orEmpty()
}

/** 一个时段的草稿。 */
data class PeriodDraft(
  val id: String = "",
  val label: String = "",
  /** 适用星期(ISO:周一=1);**空集 = 每天**,与 [PricePeriod.days] 的约定一致。 */
  val days: Set<Int> = emptySet(),
  val start: String = "09:00",
  val end: String = "18:00",
  val rate: RateDraft = RateDraft(),
) {
  companion object {
    fun of(period: PricePeriod): PeriodDraft = PeriodDraft(
      id = period.id,
      label = period.label,
      days = period.days,
      start = period.startText,
      end = period.endText,
      rate = RateDraft.of(period.rate),
    )
  }
}

/** 节假日窗口的草稿(日期都是 `yyyy-MM-dd`,闭区间)。 */
data class HolidayDraft(
  val from: String = "",
  val to: String = "",
  val label: String = "",
  val rate: RateDraft = RateDraft(),
) {
  companion object {
    fun of(holiday: PriceHoliday): HolidayDraft = HolidayDraft(
      from = holiday.fromDate,
      to = holiday.toDate,
      label = holiday.label,
      rate = RateDraft.of(holiday.rate),
    )
  }
}

/** 一条规则的完整草稿。来源字段原样带着,保证「改官方预设规则」不丢出处。 */
data class RuleDraft(
  val id: String,
  val providerId: String = "",
  val providerName: String = "",
  val apiConfigId: String = "",
  val model: String = "*",
  val modelRole: String = "",
  val type: PriceRuleType = PriceRuleType.FLAT,
  val timeZoneId: String = DEFAULT_ZONE_ID,
  val baseRate: RateDraft = RateDraft(),
  val periods: List<PeriodDraft> = emptyList(),
  val holidays: List<HolidayDraft> = emptyList(),
  /** 生效日期 `yyyy-MM-dd`(含当天);空 = 从有史以来。 */
  val effectiveFrom: String = "",
  /** 失效日期 `yyyy-MM-dd`(含当天);空 = 一直有效。 */
  val effectiveTo: String = "",
  val enabled: Boolean = true,
  val note: String = "",
  val source: PriceRuleSource = PriceRuleSource.USER,
  val userModified: Boolean = false,
  val presetId: String = "",
  val adoptedPresetVersion: Int = 0,
  val sourceUrl: String = "",
  val verifiedOn: String = "",
  val version: Int = 0,
) {
  companion object {
    fun of(rule: PriceRule): RuleDraft = RuleDraft(
      id = rule.id,
      providerId = rule.providerId,
      providerName = rule.providerName,
      apiConfigId = rule.apiConfigId,
      model = rule.model,
      modelRole = rule.modelRole,
      type = rule.type,
      timeZoneId = rule.timeZoneId,
      baseRate = RateDraft.of(rule.baseRate),
      periods = rule.periods.map { PeriodDraft.of(it) },
      holidays = rule.holidays.map { HolidayDraft.of(it) },
      effectiveFrom = rule.effectiveFrom?.let { PriceDates.dateOf(it, rule.timeZoneId) }.orEmpty(),
      // 库里 `effectiveTo` 是**右开**边界(次日零点),界面写的是「含当天」:
      // 这里必须减一刻再取日期,否则每保存一次就往后推一天(of → build 必须真往返)
      effectiveTo = rule.effectiveTo?.let { PriceDates.dateOf(it - 1, rule.timeZoneId) }.orEmpty(),
      enabled = rule.enabled,
      note = rule.note,
      source = rule.source,
      userModified = rule.userModified,
      presetId = rule.presetId,
      adoptedPresetVersion = rule.adoptedPresetVersion,
      sourceUrl = rule.sourceUrl,
      verifiedOn = rule.verifiedOn,
      version = rule.version,
    )

    /** 新建一条用户规则的空白草稿。 */
    fun blank(id: String, timeZoneId: String = DEFAULT_ZONE_ID, currency: String = "CNY"): RuleDraft = RuleDraft(
      id = id,
      timeZoneId = timeZoneId,
      baseRate = RateDraft(currency = currency),
      effectiveFrom = "",
      effectiveTo = "",
    )
  }
}

/** 草稿 → 规则 的结果。 */
sealed interface RuleBuild {
  data class Ok(val rule: PriceRule) : RuleBuild
  data class Invalid(val why: List<String>) : RuleBuild

  val ruleOrNull: PriceRule? get() = (this as? Ok)?.rule
  val problems: List<String> get() = (this as? Invalid)?.why.orEmpty()
}

/** 日期文本工具(`yyyy-MM-dd`)。**不做时区推演**,只做「这是不是一个真实存在的日期」。 */
object PriceDates {
  /** 严格校验:形状对、月 1..12、日真实存在(2026-02-30 不算)。 */
  fun isRealDate(text: String): Boolean {
    val raw = text.trim()
    if (raw.length != 10 || raw[4] != '-' || raw[7] != '-') return false
    val year = raw.substring(0, 4).toIntOrNull() ?: return false
    val month = raw.substring(5, 7).toIntOrNull() ?: return false
    val day = raw.substring(8, 10).toIntOrNull() ?: return false
    if (year < 1970 || year > 2999) return false
    if (month !in 1..12 || day !in 1..31) return false
    val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US).apply {
      isLenient = false
      clear()
      set(year, month - 1, day)
    }
    return runCatching { calendar.timeInMillis }.isSuccess
  }

  /** epoch ms → 该规则时区下的本地日期;时区非法时返回 null(不退回 GMT 编一个日期)。 */
  fun dateOf(epochMs: Long, zoneId: String): String? = PricingClockAt.of(epochMs, zoneId)?.date

  /** `date` 的次日(闭区间转成右开区间用)。 */
  fun dayAfter(date: String): String? {
    if (!isRealDate(date)) return null
    val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US).apply {
      clear()
      set(date.substring(0, 4).toInt(), date.substring(5, 7).toInt() - 1, date.substring(8, 10).toInt())
      add(Calendar.DAY_OF_MONTH, 1)
    }
    return String.format(
      Locale.US,
      "%04d-%02d-%02d",
      calendar.get(Calendar.YEAR),
      calendar.get(Calendar.MONTH) + 1,
      calendar.get(Calendar.DAY_OF_MONTH),
    )
  }
}

/** 展示文案的唯一来源(规则 id / 时段窗口 / 星期 / 生效期),界面与差异清单共用。 */
object PriceText {
  private val DAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

  /** `09:00-12:00`;跨午夜写 `22:00-次日 06:00` —— 「次日」必须显式写出来。 */
  fun window(period: PricePeriod): String =
    if (period.wrapsMidnight) "${period.startText}-次日 ${period.endText}" else "${period.startText}-${period.endText}"

  fun window(startMinute: Int, endMinute: Int): String =
    if (endMinute <= startMinute) {
      "${PricePeriod.minuteText(startMinute)}-次日 ${PricePeriod.minuteText(endMinute)}"
    } else {
      "${PricePeriod.minuteText(startMinute)}-${PricePeriod.minuteText(endMinute)}"
    }

  /** 适用星期;空集 = 每天。 */
  fun days(days: Set<Int>): String =
    if (days.isEmpty()) "每天" else days.sorted().joinToString(",") { DAY_NAMES.getOrElse(it - 1) { "$it" } }

  /** 一档价的紧凑文本(每 N token 计)。 */
  fun rate(rate: PriceRate): String =
    "输入 ${Decimal.plain(rate.input)} / 缓存命中 ${Decimal.plain(rate.cacheHit)} / " +
      "缓存未命中 ${Decimal.plain(rate.cacheMiss)} / 输出 ${Decimal.plain(rate.output)} ${rate.currency} 每 ${rate.unitTokens} token"

  /** 生效期。两侧都空 = 「从有史以来一直有效」。 */
  fun effective(fromMs: Long?, toMs: Long?, zoneId: String): String {
    val from = fromMs?.let { dateOf(it, zoneId) } ?: "最早"
    // 模型里 `effectiveTo` 是**右开**边界(次日零点),展示要写「含当天」的日期 —— 减一刻再取日期,
    // 与 [RuleDraft.of] 的转换保持一致,否则界面显示的失效日期会比用户输入晚一天。
    val to = toMs?.let { dateOf(it - 1, zoneId) } ?: "长期"
    return if (fromMs == null && toMs == null) "一直有效" else "$from 起,至 $to"
  }

  fun source(source: PriceRuleSource): String = source.label

  fun type(type: PriceRuleType): String = type.label

  private fun dateOf(epochMs: Long, zoneId: String): String = PriceDates.dateOf(epochMs, zoneId) ?: "时区非法"
}

/** 文本 → 规则的转换与校验(纯函数)。 */
object RuleDraftCodec {

  /** 一档价:四个字段都必须是合法非负十进制;缓存命中/未命中留空时沿用输入价。 */
  fun parseRate(draft: RateDraft): RateParse {
    val problems = mutableListOf<String>()
    fun amount(label: String, text: String): BigDecimal? {
      val raw = text.trim()
      if (raw.isEmpty()) return null
      val value = Decimal.parse(raw)
      if (value == null) {
        problems.add("「$label」不是合法数字:$raw")
        return null
      }
      if (Decimal.isNegative(value)) problems.add("「$label」不能是负数")
      return value
    }

    val input = amount("输入价", draft.input)
    val cacheHit = amount("缓存命中价", draft.cacheHit) ?: input
    val cacheMiss = amount("缓存未命中价", draft.cacheMiss) ?: input
    val output = amount("输出价", draft.output)
    if (input == null) problems.add("「输入价」不能为空")
    if (output == null) problems.add("「输出价」不能为空")

    val currency = draft.currency.trim().uppercase(Locale.US)
    if (currency.isEmpty() || currency == "UNKNOWN") problems.add("计价币种不能为空")
    val unit = draft.unitTokens.trim().toLongOrNull()
    if (unit == null || unit <= 0L) problems.add("计价单位必须是大于 0 的整数")

    if (problems.isNotEmpty() || input == null || output == null || cacheHit == null ||
      cacheMiss == null || unit == null
    ) {
      return RateParse.Invalid(problems)
    }
    return RateParse.Ok(
      PriceRate(
        input = input,
        cacheHit = cacheHit,
        cacheMiss = cacheMiss,
        output = output,
        currency = currency,
        unitTokens = unit,
      )
    )
  }

  /** 一个时段:起止时间按分钟解析,`24:00` 只允许作为结束时刻。 */
  fun parsePeriod(draft: PeriodDraft, index: Int): Result<PricePeriod> {
    val problems = mutableListOf<String>()
    val name = draft.label.trim().ifEmpty { "第 ${index + 1} 档" }
    val start = PricePeriod.parseMinute(draft.start, allowEndOfDay = false)
    val end = PricePeriod.parseMinute(draft.end, allowEndOfDay = true)
    if (start == null) problems.add("时段「$name」开始时间必须是 HH:mm(00:00-23:59)")
    if (end == null) problems.add("时段「$name」结束时间必须是 HH:mm(24:00 表示到当天结束)")
    if (start != null && end != null && start == end) {
      problems.add("时段「$name」开始与结束相同,覆盖不到任何时刻(整天请写 00:00-24:00)")
    }
    if (draft.days.any { it !in 1..7 }) problems.add("时段「$name」适用星期必须在 1..7")
    val rate = parseRate(draft.rate)
    problems.addAll(rate.problems.map { "时段「$name」$it" })
    val parsedRate = rate.rateOrNull
    if (problems.isNotEmpty() || start == null || end == null || parsedRate == null) {
      return Result.failure(IllegalArgumentException(problems.joinToString(";")))
    }
    return Result.success(
      PricePeriod(
        // 自动 id 带上星期集合:两段「同样的起止时间但用在不同的星期」是合法的两条规则,
        // 只按 `p-start-end` 生成会撞 id,后一条在库里会顶掉前一条。
        id = draft.id.trim().ifEmpty { autoPeriodId(draft, start, end) },
        label = draft.label.trim(),
        days = draft.days,
        startMinute = start,
        endMinute = end,
        rate = parsedRate,
      )
    )
  }

  private fun autoPeriodId(draft: PeriodDraft, start: Int, end: Int): String {
    val days = if (draft.days.isEmpty()) "all" else draft.days.sorted().joinToString("")
    return "p-$start-$end-$days"
  }

  fun periodProblems(draft: PeriodDraft, index: Int): List<String> =
    parsePeriod(draft, index).exceptionOrNull()?.message?.split(';')?.filter { it.isNotBlank() }.orEmpty()

  /** 一个节假日窗口:日期必须是真实存在的 `yyyy-MM-dd`,闭区间且左不晚于右。 */
  fun parseHoliday(draft: HolidayDraft, index: Int): Result<PriceHoliday> {
    val problems = mutableListOf<String>()
    val name = draft.label.trim().ifEmpty { "第 ${index + 1} 段" }
    val from = draft.from.trim()
    val to = draft.to.trim()
    if (!PriceDates.isRealDate(from)) problems.add("节假日「$name」开始日期必须是 yyyy-MM-dd")
    if (!PriceDates.isRealDate(to)) problems.add("节假日「$name」结束日期必须是 yyyy-MM-dd")
    if (PriceDates.isRealDate(from) && PriceDates.isRealDate(to) && from > to) {
      problems.add("节假日「$name」开始日期晚于结束日期")
    }
    val rate = parseRate(draft.rate)
    problems.addAll(rate.problems.map { "节假日「$name」$it" })
    val parsedRate = rate.rateOrNull
    if (problems.isNotEmpty() || parsedRate == null) {
      return Result.failure(IllegalArgumentException(problems.joinToString(";")))
    }
    return Result.success(
      PriceHoliday(
        fromDate = from,
        toDate = to,
        rate = parsedRate,
        label = draft.label.trim(),
      )
    )
  }

  fun holidayProblems(draft: HolidayDraft, index: Int): List<String> =
    parseHoliday(draft, index).exceptionOrNull()?.message?.split(';')?.filter { it.isNotBlank() }.orEmpty()

  /** 草稿 → 规则。解析问题与结构问题(重叠时段、非法时区、生效期倒置)一起返回。 */
  fun build(draft: RuleDraft): RuleBuild {
    val problems = mutableListOf<String>()
    val id = draft.id.trim()
    if (id.isEmpty()) problems.add("规则 id 不能为空")
    if (!PricingClockAt.isValidZone(draft.timeZoneId)) problems.add("时区 '${draft.timeZoneId}' 不是合法的 IANA ID")

    val rate = parseRate(draft.baseRate)
    problems.addAll(rate.problems.map { "默认档$it" })

    val from = draft.effectiveFrom.trim()
    val to = draft.effectiveTo.trim()
    val zone = draft.timeZoneId.trim()
    var effectiveFrom: Long? = null
    var effectiveTo: Long? = null
    if (from.isNotEmpty()) {
      if (!PriceDates.isRealDate(from)) {
        problems.add("生效日期必须是 yyyy-MM-dd")
      } else {
        effectiveFrom = PricingClockAt.startOfDay(from, zone)
        if (effectiveFrom == null) problems.add("生效日期在时区 '$zone' 下落不到具体时刻")
      }
    }
    if (to.isNotEmpty()) {
      if (!PriceDates.isRealDate(to)) {
        problems.add("失效日期必须是 yyyy-MM-dd")
      } else {
        // 界面写「含当天」,模型是右开区间 ⇒ 取次日零点
        val next = PriceDates.dayAfter(to)
        effectiveTo = next?.let { PricingClockAt.startOfDay(it, zone) }
        if (effectiveTo == null) problems.add("失效日期在时区 '$zone' 下落不到具体时刻")
      }
    }
    if (effectiveFrom != null && effectiveTo != null && effectiveFrom >= effectiveTo) {
      problems.add("生效日期必须早于失效日期")
    }
    val periods = mutableListOf<PricePeriod>()
    draft.periods.forEachIndexed { index, periodDraft ->
      val parsed = parsePeriod(periodDraft, index)
      val value = parsed.getOrNull()
      if (value == null) {
        problems.addAll(periodProblems(periodDraft, index))
      } else {
        periods.add(value)
      }
    }
    val holidays = mutableListOf<PriceHoliday>()
    draft.holidays.forEachIndexed { index, holidayDraft ->
      val value = parseHoliday(holidayDraft, index).getOrNull()
      if (value == null) {
        problems.addAll(holidayProblems(holidayDraft, index))
      } else {
        holidays.add(value)
      }
    }
    // 时段 id 是快照里的稳定标识(历史流水按 id 对回档位),重复了必须拦住,
    // 否则库里会变成「后一条顶掉前一条」,而界面还显示两段。
    periods.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys.forEach { duplicate ->
      problems.add("时段 id 重复:$duplicate(同一档价请合并成一个时段,或改掉 id)")
    }

    val baseRate = rate.rateOrNull
    if (problems.isNotEmpty() || baseRate == null) return RuleBuild.Invalid(problems.distinct())

    val rule = PriceRule(
      id = id,
      version = draft.version,
      providerId = draft.providerId.trim(),
      providerName = draft.providerName.trim(),
      apiConfigId = draft.apiConfigId.trim(),
      model = draft.model.trim().ifEmpty { "*" },
      modelRole = draft.modelRole.trim(),
      type = draft.type,
      baseRate = baseRate,
      periods = periods,
      holidays = holidays,
      timeZoneId = zone,
      effectiveFrom = effectiveFrom,
      effectiveTo = effectiveTo,
      source = draft.source,
      updatedAt = 0L,
      sourceUrl = draft.sourceUrl,
      verifiedOn = draft.verifiedOn,
      presetId = draft.presetId,
      adoptedPresetVersion = draft.adoptedPresetVersion,
      userModified = draft.userModified,
      note = draft.note,
      enabled = draft.enabled,
    )
    // 结构问题交给阶段 3 的校验器(重叠时段、负价、生效期倒置......),不在这里重写一遍
    val structural = PriceRuleValidator.issues(listOf(rule)).map { it.message }
    if (structural.isNotEmpty()) return RuleBuild.Invalid(structural.distinct())
    return RuleBuild.Ok(rule)
  }
}

/**
 * 新旧价格差异(用户确认前先给他看清楚改了什么)。
 *
 * 与 [OfficialPresets.diff] 的区别:那个比的是「已应用的规则 vs 官方预设」;
 * 这里比的是「这条规则改之前 vs 改之后」,两者用途不同,但**文案风格保持一致**。
 */
object PriceRuleDiff {

  fun describe(old: PriceRule?, new: PriceRule): List<String> {
    if (old == null) {
      val lines = mutableListOf("新建规则:${new.scopeText}")
      if (!new.enabled) lines.add("规则为停用状态,不会参与计价")
      lines.add("默认档 ${PriceText.rate(new.baseRate)}")
      new.periods.forEach { lines.add("时段 ${it.label.ifBlank { it.id }} ${PriceText.window(it)} ${PriceText.rate(it.rate)}") }
      new.holidays.forEach {
        lines.add("节假日 ${it.fromDate}~${it.toDate} ${PriceText.rate(it.rate)}")
      }
      return lines
    }
    val changes = mutableListOf<String>()
    if (old.enabled != new.enabled) changes.add(if (new.enabled) "已启用" else "已停用")
    if (old.providerId != new.providerId || old.apiConfigId != new.apiConfigId ||
      old.model != new.model || old.modelRole != new.modelRole
    ) {
      changes.add("范围 ${old.scopeText} → ${new.scopeText}")
    }
    if (old.timeZoneId != new.timeZoneId) changes.add("时区 ${old.timeZoneId} → ${new.timeZoneId}")
    if (old.effectiveFrom != new.effectiveFrom || old.effectiveTo != new.effectiveTo) {
      changes.add(
        "生效期 ${PriceText.effective(old.effectiveFrom, old.effectiveTo, old.timeZoneId)} → " +
          PriceText.effective(new.effectiveFrom, new.effectiveTo, new.timeZoneId)
      )
    }
    changes.addAll(rateLines("默认档", old.baseRate, new.baseRate))

    val oldPeriods = old.periods.associateBy { it.id }
    new.periods.forEach { period ->
      val previous = oldPeriods[period.id]
      val name = period.label.ifBlank { period.id }
      if (previous == null) {
        changes.add("新增时段 $name ${PriceText.window(period)} ${PriceText.days(period.days)}")
      } else {
        changes.addAll(rateLines(name, previous.rate, period.rate))
        if (previous.startMinute != period.startMinute || previous.endMinute != period.endMinute) {
          changes.add("$name 时段 ${PriceText.window(previous)} → ${PriceText.window(period)}")
        }
        if (previous.days != period.days) {
          changes.add("$name 适用星期 ${PriceText.days(previous.days)} → ${PriceText.days(period.days)}")
        }
      }
    }
    old.periods.filter { period -> new.periods.none { it.id == period.id } }
      .forEach { changes.add("移除时段 ${it.label.ifBlank { it.id }}") }

    val oldHolidays = old.holidays.map { it.fromDate to it.toDate }.toSet()
    val newHolidays = new.holidays.map { it.fromDate to it.toDate }.toSet()
    newHolidays.filterNot { oldHolidays.contains(it) }.forEach { changes.add("新增节假日 ${it.first}~${it.second}") }
    oldHolidays.filterNot { newHolidays.contains(it) }.forEach { changes.add("移除节假日 ${it.first}~${it.second}") }
    new.holidays.forEach { holiday ->
      val previous = old.holidays.firstOrNull { it.fromDate == holiday.fromDate && it.toDate == holiday.toDate }
      if (previous != null) changes.addAll(rateLines("节假日 ${holiday.fromDate}~${holiday.toDate}", previous.rate, holiday.rate))
    }
    return changes
  }

  private fun rateLines(label: String, old: PriceRate, new: PriceRate): List<String> {
    val lines = mutableListOf<String>()
    fun line(name: String, a: BigDecimal, b: BigDecimal) {
      if (a.compareTo(b) != 0) {
        lines.add("$label $name ${old.currency} ${Decimal.plain(a)} → ${new.currency} ${Decimal.plain(b)}")
      }
    }
    line("输入", old.input, new.input)
    line("缓存命中", old.cacheHit, new.cacheHit)
    line("缓存未命中", old.cacheMiss, new.cacheMiss)
    line("输出", old.output, new.output)
    if (old.unitTokens != new.unitTokens) lines.add("$label 计价单位 每 ${old.unitTokens} → 每 ${new.unitTokens} token")
    if (old.currency != new.currency) lines.add("$label 币种 ${old.currency} → ${new.currency}")
    return lines
  }
}
