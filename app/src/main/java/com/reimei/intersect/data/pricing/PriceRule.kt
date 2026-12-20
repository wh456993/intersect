package com.reimei.intersect.data.pricing

import com.reimei.intersect.data.ModelNames
import java.math.BigDecimal
import java.util.Locale

/** 计价单位:单价是「[currency] / 每 [unitTokens] 个 token」。默认每百万,这是各家计费页的通用口径。 */
const val DEFAULT_UNIT_TOKENS: Long = 1_000_000L

/** IANA 时区缺失时的兜底口径。DeepSeek 官方按北京时间公布峰谷价,预设默认就用它。 */
const val DEFAULT_ZONE_ID: String = "Asia/Shanghai"

/** 规则类型。**只描述规则形状,不参与计算** —— 计算永远走同一套 [PriceCalculator]。 */
enum class PriceRuleType(val id: String, val label: String) {
  /** 固定价格:全天、每天同一份单价。 */
  FLAT("flat", "固定价格"),

  /** 时段价格:按星期 + 时间段切档。 */
  TIME_OF_DAY("time", "时段价格"),

  /** 多档价格:高峰 / 低峰 / 自定义档位,本质仍是时段,只是允许命名与任意多档。 */
  TIERED("tiered", "多档价格"),

  /** 缓存差异价格:命中与未命中分别计价(可与上面三者叠加,这里只作为独立形状保留)。 */
  CACHE_SPLIT("cache", "缓存差异价格");

  companion object {
    fun ofId(id: String?): PriceRuleType? = entries.firstOrNull { it.id == id?.trim()?.lowercase(Locale.US) }
  }
}

/** 规则来源。**官方预设更新不得覆盖 [USER] 与 [OFFICIAL_ADOPTED] 之后被改过的规则**。 */
enum class PriceRuleSource(val id: String, val label: String) {
  /** 本地资源文件里的官方预设(只读,不直接参与计价)。 */
  OFFICIAL("official", "官方预设"),

  /** 官方预设被用户应用到本地配置后形成的规则。 */
  OFFICIAL_ADOPTED("official_adopted", "官方预设(已应用)"),

  /** 用户自己建的 / 复制官方预设后改的。 */
  USER("user", "用户配置"),

  /** 阶段 1 / 2 的内置参考价([com.reimei.intersect.data.Pricing.DEFAULT_PRICES])接上来的虚拟规则。 */
  BUILTIN("builtin", "内置参考价"),

  UNKNOWN("unknown", "未知");

  companion object {
    fun ofId(id: String?): PriceRuleSource = entries.firstOrNull { it.id == id?.trim()?.lowercase(Locale.US) } ?: UNKNOWN
  }
}

/**
 * 一档单价。
 *
 * 三个输入侧字段各有明确含义,别再混:
 * - [input]:套餐 / 计费页上的「输入价格」基准值;
 * - [cacheHit]:缓存命中的输入 token 单价;
 * - [cacheMiss]:缓存未命中的输入 token 单价 —— **计价时未命中输入用的是它**,它默认等于 [input]。
 *
 * 这样「支持输入价」和「支持缓存差异价」是同一套模型:不区分缓存的服务商把三个值填一样即可。
 */
data class PriceRate(
  val input: BigDecimal,
  val cacheHit: BigDecimal,
  val cacheMiss: BigDecimal,
  val output: BigDecimal,
  val currency: String = "CNY",
  val unitTokens: Long = DEFAULT_UNIT_TOKENS,
) {
  /** 展示 / 导出用的定点文本,避免 Double 把 0.003 写成 0.0030000000000000001。 */
  fun text(): String = "input=${Decimal.plain(input)} cacheHit=${Decimal.plain(cacheHit)} " +
    "cacheMiss=${Decimal.plain(cacheMiss)} output=${Decimal.plain(output)} /$unitTokens $currency"

  /** 两档是否逐字段相同(预设对比、用户是否改过都靠它)。 */
  fun sameAs(other: PriceRate?): Boolean = other != null &&
    input.compareTo(other.input) == 0 &&
    cacheHit.compareTo(other.cacheHit) == 0 &&
    cacheMiss.compareTo(other.cacheMiss) == 0 &&
    output.compareTo(other.output) == 0 &&
    currency == other.currency &&
    unitTokens == other.unitTokens

  companion object {
    /** 不区分缓存的服务商:命中与未命中同价。 */
    fun flat(input: BigDecimal, output: BigDecimal, currency: String = "CNY", unitTokens: Long = DEFAULT_UNIT_TOKENS): PriceRate =
      PriceRate(input = input, cacheHit = input, cacheMiss = input, output = output, currency = currency, unitTokens = unitTokens)

    /** 接阶段 1/2 的 [com.reimei.intersect.data.ModelPrice](Double 只在这个边界上出现一次)。 */
    fun of(input: Double, cacheHit: Double, output: Double, currency: String, unitTokens: Long = DEFAULT_UNIT_TOKENS): PriceRate =
      PriceRate(
        input = Decimal.of(input),
        cacheHit = Decimal.of(cacheHit),
        cacheMiss = Decimal.of(input),
        output = Decimal.of(output),
        currency = currency,
        unitTokens = unitTokens,
      )
  }
}

/**
 * 一个计价时段(半开区间 `[startMinute, endMinute)`)。
 *
 * 跨午夜用「结束分钟 <= 开始分钟」表示,例如 22:00–06:00 是 `startMinute=1320, endMinute=360`,
 * 它覆盖**所列星期当天的 22:00–24:00** 与**次日 00:00–06:00** 两段。
 * 要表示整天就用 `0..1440`(1440 = 24:00),不要用 0..0。
 */
data class PricePeriod(
  val id: String,
  val label: String,
  val days: Set<Int>,
  val startMinute: Int,
  val endMinute: Int,
  val rate: PriceRate,
) {
  val wrapsMidnight: Boolean get() = endMinute <= startMinute

  /** 这条时段在 [day](ISO:周一=1)的 [minute] 是否覆盖;[previousDay] 用来判跨午夜的后半段。 */
  fun covers(day: Int, minute: Int, previousDay: Int): Boolean =
    if (wrapsMidnight) {
      (minute >= startMinute && dayMatches(day)) || (minute < endMinute && dayMatches(previousDay))
    } else {
      minute >= startMinute && minute < endMinute && dayMatches(day)
    }

  fun dayMatches(day: Int): Boolean = days.isEmpty() || days.contains(day)

  /** `HH:mm` 文本(展示 / 落库用)。 */
  val startText: String get() = minuteText(startMinute)

  val endText: String get() = minuteText(endMinute)

  companion object {
    /** `HH:mm` / `HH:mm:ss` → 分钟数;越界返回 null。24:00 记作 1440,只允许出现在结束时间。 */
    fun parseMinute(text: String?, allowEndOfDay: Boolean): Int? {
      val raw = text?.trim().orEmpty()
      val parts = raw.split(':')
      if (parts.size < 2 || parts.size > 3) return null
      val hour = parts[0].toIntOrNull() ?: return null
      val minute = parts[1].toIntOrNull() ?: return null
      if (minute !in 0..59) return null
      if (hour == 24 && minute == 0 && allowEndOfDay) return 1440
      if (hour !in 0..23) return null
      return hour * 60 + minute
    }

    fun minuteText(minute: Int): String {
      val clamped = minute.coerceIn(0, 1440)
      return String.format(Locale.US, "%02d:%02d", clamped / 60, clamped % 60)
    }
  }
}

/**
 * 节假日覆盖窗口(本地日期闭区间 `[fromDate, toDate]`,按规则自带的时区解释)。
 *
 * **不内置任何节假日日历**:没有权威数据就不猜 —— 官方价把「中国法定节假日」算作低峰,
 * 但哪天放假每年由国务院公告,软件自己推必然出错。用户愿意的话在这里手配。
 */
data class PriceHoliday(
  val fromDate: String,
  val toDate: String,
  val rate: PriceRate,
  val label: String = "",
)

/**
 * 一条价格规则。
 *
 * 匹配范围由三件事决定:[providerId](服务商域名 / 自定义标识)、[apiConfigId](API 配置 id,
 * 即流水的 `key_group_id`)、[model](模型名或通配表达式)。**留空表示不限定**;
 * 三者都留空 + 模型通配 `*` 就是「兜底规则」。
 *
 * [modelRole] 留空表示适用所有模型角色;填了就只作用于该角色(主模型 / 记忆 / 修复 / 诊断......)。
 */
data class PriceRule(
  val id: String,
  val version: Int = 1,
  val providerId: String = "",
  val providerName: String = "",
  val apiConfigId: String = "",
  val model: String = "*",
  val modelRole: String = "",
  val type: PriceRuleType = PriceRuleType.FLAT,
  /** 默认档:没有被任何时段 / 节假日命中时用它。固定价格规则就只有这一档。 */
  val baseRate: PriceRate,
  val periods: List<PricePeriod> = emptyList(),
  val holidays: List<PriceHoliday> = emptyList(),
  /** IANA 时区 ID(如 `Asia/Shanghai`)。非法 ID 一律 [PricingStatus.UNESTIMATED_INVALID_TIMEZONE],不退回 GMT。 */
  val timeZoneId: String = DEFAULT_ZONE_ID,
  /** 生效时间(epoch ms,含);null = 从有史以来。 */
  val effectiveFrom: Long? = null,
  /** 失效时间(epoch ms,不含);null = 一直有效。 */
  val effectiveTo: Long? = null,
  val source: PriceRuleSource = PriceRuleSource.USER,
  val updatedAt: Long = 0L,
  /** 官方预设的来源链接;非官方规则留空。 */
  val sourceUrl: String = "",
  /** 价格核实日期 `yyyy-MM-dd`;非官方规则留空。 */
  val verifiedOn: String = "",
  /** 官方预设 id(这条规则是从哪份预设来的)。 */
  val presetId: String = "",
  /** 应用这条规则时对应的预设版本。 */
  val adoptedPresetVersion: Int = 0,
  /** 用户改过预设带来的规则:此后**不允许**官方预设自动覆盖。 */
  val userModified: Boolean = false,
  val note: String = "",
  /**
   * 规则是否启用(阶段 4-B 的「启停」)。
   *
   * 停用 = 匹配阶段直接跳过这条规则(见 [PriceRuleMatcher.applies]),数据本身原样保留,
   * 随时可以再打开,不需要重录。默认 **true**:阶段 3 的旧配置读进来全部是启用状态,
   * 行为与加这个字段之前完全一致。停用一条官方规则也算「用户改过」,官方更新不会把它悄悄打开。
   */
  val enabled: Boolean = true,
) {
  val isTimeBased: Boolean get() = periods.isNotEmpty() || holidays.isNotEmpty()

  /** 生效窗口是否包含 [atMs]。 */
  fun isEffectiveAt(atMs: Long): Boolean =
    (effectiveFrom == null || atMs >= effectiveFrom) && (effectiveTo == null || atMs < effectiveTo)

  /** 展示名:优先自定义服务商名,其次域名,最后兜个「未限定服务商」。 */
  val scopeText: String
    get() = listOf(
      providerName.ifBlank { providerId }.ifBlank { "任意服务商" },
      apiConfigId.ifBlank { "任意配置" },
      model.ifBlank { "*" },
      modelRole.ifBlank { "任意角色" },
    ).joinToString(" / ")
}

/** 模型名匹配:精确名或通配表达式(`*` / `?`)。 */
object ModelPattern {
  fun isExact(pattern: String): Boolean = pattern.none { it == '*' || it == '?' }

  /**
   * [pattern] 是否匹配 [model]。
   *
   * 比较前两边都过一遍 [ModelNames.normalize] 并转小写:用户配的是 `deepseek-chat`(老名字),
   * 流水里记的是 `deepseek-flash`(现在的 ID),不归一化就永远匹配不上,费用会静默变成未估算。
   */
  fun matches(pattern: String, model: String): Boolean {
    val p = normalize(pattern)
    val m = normalize(model)
    if (p.isEmpty()) return false
    if (p == "*") return m.isNotEmpty()
    if (isExact(p)) return p == m
    return globMatch(p, m)
  }

  private fun normalize(text: String): String = ModelNames.normalize(text.trim()).lowercase(Locale.US)

  /** 逐字符回溯的 glob(`*` 任意长度、`?` 单字符),不引入正则,避免用户输入被当成模式语法。 */
  private fun globMatch(pattern: String, text: String): Boolean {
    var p = 0
    var t = 0
    var starP = -1
    var starT = -1
    while (t < text.length) {
      when {
        p < pattern.length && (pattern[p] == '?' || pattern[p] == text[t]) -> {
          p++
          t++
        }

        p < pattern.length && pattern[p] == '*' -> {
          starP = p++
          starT = t
        }

        starP >= 0 -> {
          p = starP + 1
          t = ++starT
        }

        else -> return false
      }
    }
    while (p < pattern.length && pattern[p] == '*') p++
    return p == pattern.length
  }
}
