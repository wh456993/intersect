package com.reimei.intersect.data.pricing

import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.boolField
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.jarr
import com.reimei.intersect.data.time.jarrOf
import com.reimei.intersect.data.time.jbool
import com.reimei.intersect.data.time.jnum
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.longField
import com.reimei.intersect.data.time.objField
import com.reimei.intersect.data.time.strField
import java.math.BigDecimal

/**
 * 价格配置的序列化(纯函数)。
 *
 * 为什么不用 `org.json`:JVM 单测里 `android.jar` 的 `org.json` 是空实现(方法体只有
 * `throw new RuntimeException("Stub!")`),用它写的往返逻辑一行都测不到 —— 而「配置读错了」
 * 正是会让历史费用算错的那类 bug。所以复用时间子系统那套纯 Kotlin 的 [Json]。
 *
 * 数字一律写成**定点十进制文本**(`"0.003"`),不经 Double:走 Double 会把 0.003 变成
 * 0.003000000000000000104...,再乘一百万 token 就回不去了。
 *
 * 读宽容 / 写严格:未知字段忽略,写坏的条目整条跳过(留下其余部分),绝不让一条坏规则
 * 把整份配置变成默认值 —— 那等于悄悄清空用户的价格表。
 */
object PriceRuleJson {
  const val SCHEMA = "intersect.price.rules"
  const val SCHEMA_VERSION = 1

  fun encode(config: PriceRuleConfig): String {
    val root = jobj(
      "schema" to jstr(SCHEMA),
      "version" to jnum(SCHEMA_VERSION),
      "target_currency" to jstr(config.targetCurrency),
      "fx_rates" to encodeBigDecimals(config.fxRates),
      "preset_bundle_version" to jnum(config.presetBundleVersion),
      "adopted_presets" to jobj(*config.adoptedPresets.toSortedMap().map { (k, v) -> k to jnum(v) as JsonValue? }.toTypedArray()),
      "providers" to encodeTexts(config.providers),
      "models" to encodeTexts(config.models),
      "rules" to jarr(config.rules.map { encodeRule(it) }),
    )
    return root.encode()
  }

  /** 解析失败一律回到默认配置(**空**),绝不抛:统计链路不能因为一份坏配置崩掉。 */
  fun decode(text: String?): PriceRuleConfig {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return PriceRuleConfig()
    val parsed = runCatching { Json.parse(raw) }.getOrNull() ?: return PriceRuleConfig()
    return decode(parsed)
  }

  fun decode(root: JsonValue): PriceRuleConfig {
    val rules = root.objField("rules").arrItems().mapNotNull { decodeRule(it) }
    return PriceRuleConfig(
      rules = rules,
      fxRates = decodeBigDecimals(root.objField("fx_rates")),
      targetCurrency = root.strField("target_currency")?.takeIf { it.isNotBlank() } ?: "CNY",
      presetBundleVersion = root.intField("preset_bundle_version") ?: 0,
      adoptedPresets = root.objField("adopted_presets")?.asTextMap()?.mapValues { it.value.toIntOrNull() ?: 0 } ?: emptyMap(),
      providers = root.objField("providers")?.asTextMap() ?: emptyMap(),
      models = root.objField("models")?.asTextMap() ?: emptyMap(),
    )
  }

  fun encodeRule(rule: PriceRule): JsonValue = jobj(
    "id" to jstr(rule.id),
    "version" to jnum(rule.version),
    "provider_id" to jstr(rule.providerId),
    "provider_name" to jstr(rule.providerName),
    "api_config_id" to jstr(rule.apiConfigId),
    "model" to jstr(rule.model),
    "model_role" to jstr(rule.modelRole),
    "type" to jstr(rule.type.id),
    "timezone" to jstr(rule.timeZoneId),
    "effective_from" to rule.effectiveFrom?.let { jnum(it) },
    "effective_to" to rule.effectiveTo?.let { jnum(it) },
    "source" to jstr(rule.source.id),
    "updated_at" to jnum(rule.updatedAt),
    "source_url" to jstr(rule.sourceUrl),
    "verified_on" to jstr(rule.verifiedOn),
    "preset_id" to jstr(rule.presetId),
    "adopted_preset_version" to jnum(rule.adoptedPresetVersion),
    "user_modified" to jbool(rule.userModified),
    "enabled" to jbool(rule.enabled),
    "note" to jstr(rule.note),
    "base_rate" to encodeRate(rule.baseRate),
    "periods" to jarr(rule.periods.map { encodePeriod(it) }),
    "holidays" to jarr(rule.holidays.map { encodeHoliday(it) }),
  )

  fun decodeRule(value: JsonValue): PriceRule? {
    val id = value.strField("id")?.trim().orEmpty()
    if (id.isEmpty()) return null
    val baseRate = value.objField("base_rate")?.let { decodeRate(it) } ?: return null
    return PriceRule(
      id = id,
      version = value.intField("version") ?: 1,
      providerId = value.strField("provider_id").orEmpty(),
      providerName = value.strField("provider_name").orEmpty(),
      apiConfigId = value.strField("api_config_id").orEmpty(),
      model = value.strField("model")?.takeIf { it.isNotBlank() } ?: "*",
      modelRole = value.strField("model_role").orEmpty(),
      type = PriceRuleType.ofId(value.strField("type")) ?: PriceRuleType.FLAT,
      baseRate = baseRate,
      periods = value.objField("periods").arrItems().mapNotNull { decodePeriod(it) },
      holidays = value.objField("holidays").arrItems().mapNotNull { decodeHoliday(it) },
      timeZoneId = value.strField("timezone")?.takeIf { it.isNotBlank() } ?: DEFAULT_ZONE_ID,
      effectiveFrom = value.longField("effective_from"),
      effectiveTo = value.longField("effective_to"),
      source = PriceRuleSource.ofId(value.strField("source")),
      updatedAt = value.longField("updated_at") ?: 0L,
      sourceUrl = value.strField("source_url").orEmpty(),
      verifiedOn = value.strField("verified_on").orEmpty(),
      presetId = value.strField("preset_id").orEmpty(),
      adoptedPresetVersion = value.intField("adopted_preset_version") ?: 0,
      userModified = value.boolField("user_modified") ?: false,
      note = value.strField("note").orEmpty(),
      // 阶段 3 写下的配置里没有这个键:缺省即启用,老配置行为不变
      enabled = value.boolField("enabled") ?: true,
    )
  }

  fun encodeRate(rate: PriceRate): JsonValue = jobj(
    "input" to big(rate.input),
    "cache_hit" to big(rate.cacheHit),
    "cache_miss" to big(rate.cacheMiss),
    "output" to big(rate.output),
    "currency" to jstr(rate.currency),
    "unit_tokens" to jnum(rate.unitTokens),
  )

  fun decodeRate(value: JsonValue): PriceRate? {
    val input = Decimal.parse(value.strField("input") ?: (value.objField("input") as? JsonValue.Num)?.raw)
    val output = Decimal.parse(value.strField("output") ?: (value.objField("output") as? JsonValue.Num)?.raw)
    if (input == null || output == null) return null
    val hit = Decimal.parse(value.strField("cache_hit") ?: (value.objField("cache_hit") as? JsonValue.Num)?.raw) ?: input
    val miss = Decimal.parse(value.strField("cache_miss") ?: (value.objField("cache_miss") as? JsonValue.Num)?.raw) ?: input
    return PriceRate(
      input = input,
      cacheHit = hit,
      cacheMiss = miss,
      output = output,
      currency = value.strField("currency")?.takeIf { it.isNotBlank() } ?: "CNY",
      unitTokens = value.longField("unit_tokens") ?: DEFAULT_UNIT_TOKENS,
    )
  }

  fun encodePeriod(period: PricePeriod): JsonValue = jobj(
    "id" to jstr(period.id),
    "label" to jstr(period.label),
    "days" to jarr(period.days.sorted().map { jnum(it) }),
    "start" to jstr(period.startText),
    "end" to jstr(period.endText),
    "rate" to encodeRate(period.rate),
  )

  fun decodePeriod(value: JsonValue): PricePeriod? {
    val start = PricePeriod.parseMinute(value.strField("start"), allowEndOfDay = false) ?: return null
    val end = PricePeriod.parseMinute(value.strField("end"), allowEndOfDay = true) ?: return null
    val rate = value.objField("rate")?.let { decodeRate(it) } ?: return null
    val id = value.strField("id")?.trim().orEmpty().ifEmpty { "p-$start-$end" }
    val days = value.objField("days").arrItems().mapNotNull { (it as? JsonValue.Num)?.asInt() }
      .filter { it in 1..7 }.toSet()
    return PricePeriod(
      id = id,
      label = value.strField("label").orEmpty(),
      days = days,
      startMinute = start,
      endMinute = end,
      rate = rate,
    )
  }

  fun encodeHoliday(holiday: PriceHoliday): JsonValue = jobj(
    "from" to jstr(holiday.fromDate),
    "to" to jstr(holiday.toDate),
    "label" to jstr(holiday.label),
    "rate" to encodeRate(holiday.rate),
  )

  fun decodeHoliday(value: JsonValue): PriceHoliday? {
    val from = value.strField("from")?.trim().orEmpty()
    val to = value.strField("to")?.trim().orEmpty()
    if (from.isEmpty() || to.isEmpty()) return null
    val rate = value.objField("rate")?.let { decodeRate(it) } ?: return null
    return PriceHoliday(fromDate = from, toDate = to, rate = rate, label = value.strField("label").orEmpty())
  }

  private fun big(value: BigDecimal): JsonValue = JsonValue.Num(Decimal.plain(value))

  private fun encodeBigDecimals(values: Map<String, BigDecimal>): JsonValue =
    jobj(*values.toSortedMap().map { (key, value) -> key to big(value) as JsonValue? }.toTypedArray())

  private fun decodeBigDecimals(value: JsonValue?): Map<String, BigDecimal> =
    value?.asTextMap()?.mapNotNull { (key, text) -> Decimal.parse(text)?.let { key to it } }?.toMap() ?: emptyMap()

  private fun encodeTexts(values: Map<String, String>): JsonValue =
    jobj(*values.toSortedMap().map { (key, value) -> key to jstr(value) as JsonValue? }.toTypedArray())

  /** 对象的所有字段都按「原始文本」读出来(数字字段也能当文本用)。 */
  private fun JsonValue.asTextMap(): Map<String, String> {
    val obj = this as? JsonValue.Obj ?: return emptyMap()
    val result = LinkedHashMap<String, String>()
    obj.fields.forEach { (key, value) ->
      result[key] = when (value) {
        is JsonValue.Str -> value.value
        is JsonValue.Num -> value.raw
        is JsonValue.Bool -> value.value.toString()
        else -> ""
      }
    }
    return result
  }
}
