package com.reimei.intersect.data.pricing

import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.longField
import com.reimei.intersect.data.time.objField
import com.reimei.intersect.data.time.strField

/**
 * 一份官方价格预设(来自本地资源文件 `assets/price_presets.json`)。
 *
 * 刻意与 [PriceRule] 分开:预设是**只读的参考资料**,规则是用户配置。两者之间靠
 * 「应用 / 复制 / 恢复默认」三种动作转换,预设永远不会在用户不知情时直接参与计价。
 *
 * 每条预设必须带 [sourceUrl] 与 [verifiedOn]:价格是别人定的,没有出处与核实日期的价格
 * 一律不该出现在这个文件里 —— 编一个价,历史账就是假的。
 */
data class PricePreset(
  val id: String,
  val providerId: String,
  val providerName: String,
  val model: String,
  val displayName: String,
  val currency: String,
  val unitTokens: Long,
  val type: PriceRuleType,
  val timeZoneId: String,
  val baseRate: PriceRate,
  val periods: List<PricePeriod> = emptyList(),
  val holidays: List<PriceHoliday> = emptyList(),
  val sourceUrl: String = "",
  /** 价格核实日期 `yyyy-MM-dd`。 */
  val verifiedOn: String = "",
  /** 官方公布的价格生效日期 `yyyy-MM-dd`(可为空 = 未公布)。 */
  val effectiveFromDate: String = "",
  val version: Int = 1,
  val note: String = "",
)

/** 预设包(整个资源文件)。 */
data class PricePresetBundle(
  val schema: String = "",
  val version: Int = 0,
  val updatedAt: String = "",
  val presets: List<PricePreset> = emptyList(),
) {
  fun presetOf(id: String): PricePreset? = presets.firstOrNull { it.id == id }

  fun presetsOf(providerId: String): List<PricePreset> = presets.filter { it.providerId == providerId }
}

/** 应用预设的结果。**官方更新遇到用户改过的配置只会返回 [SKIPPED_USER_MODIFIED]**。 */
enum class PresetApplyResult {
  /** 第一次应用(之前没有对应规则)。 */
  APPLIED,

  /** 之前应用过、且用户没改过 → 更新到新版本。 */
  UPDATED,

  /** 用户改过这条规则 → 保留用户配置,不覆盖。 */
  SKIPPED_USER_MODIFIED,

  /** 已经是最新版本,什么都没变。 */
  UNCHANGED,
}

/** 一次「应用预设」动作的完整结果(界面可以直接拿 [message] 显示)。 */
data class PresetApplication(
  val config: PriceRuleConfig,
  val result: PresetApplyResult,
  val ruleId: String,
  val message: String = "",
)

/**
 * 官方预设的解析、对比与三种应用动作(纯函数)。
 *
 * 三条规矩,对应任务书的「预设更新机制」:
 * 1. 官方更新**不覆盖**用户改过的规则([PresetApplyResult.SKIPPED_USER_MODIFIED]);
 * 2. 官方更新**不动历史流水**(流水里存的是快照,这里根本不碰库);
 * 3. 保留预设版本与核实日期([PriceRule.adoptedPresetVersion] / [PriceRule.verifiedOn])。
 */
object OfficialPresets {
  const val SCHEMA = "intersect.price.presets"
  const val ASSET_NAME = "price_presets.json"

  /** 解析资源文件。坏条目跳过,坏文件返回空包(不抛)。 */
  fun parse(text: String?): PricePresetBundle {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return PricePresetBundle()
    val root = runCatching { Json.parse(raw) }.getOrNull() ?: return PricePresetBundle()
    val presets = root.objField("presets").arrItems().mapNotNull { decodePreset(it) }
    return PricePresetBundle(
      schema = root.strField("schema").orEmpty(),
      version = root.intField("version") ?: 0,
      updatedAt = root.strField("updated_at").orEmpty(),
      presets = presets,
    )
  }

  fun decodePreset(value: JsonValue): PricePreset? {
    val id = value.strField("id")?.trim().orEmpty().ifEmpty { return null }
    val model = value.strField("model")?.trim().orEmpty().ifEmpty { return null }
    val baseRate = value.objField("base_rate")?.let { PriceRuleJson.decodeRate(it) } ?: return null
    return PricePreset(
      id = id,
      providerId = value.strField("provider_id").orEmpty(),
      providerName = value.strField("provider_name").orEmpty(),
      model = model,
      displayName = value.strField("display_name").orEmpty(),
      currency = value.strField("currency")?.takeIf { it.isNotBlank() } ?: baseRate.currency,
      unitTokens = value.longField("unit_tokens") ?: baseRate.unitTokens,
      type = PriceRuleType.ofId(value.strField("type")) ?: PriceRuleType.FLAT,
      timeZoneId = value.strField("timezone")?.takeIf { it.isNotBlank() } ?: DEFAULT_ZONE_ID,
      baseRate = baseRate,
      periods = value.objField("periods").arrItems().mapNotNull { PriceRuleJson.decodePeriod(it) },
      holidays = value.objField("holidays").arrItems().mapNotNull { PriceRuleJson.decodeHoliday(it) },
      sourceUrl = value.strField("source_url").orEmpty(),
      verifiedOn = value.strField("verified_on").orEmpty(),
      effectiveFromDate = value.strField("effective_from").orEmpty(),
      version = value.intField("version") ?: 1,
      note = value.strField("note").orEmpty(),
    )
  }

  /** 预设 → 规则。规则 id 固定为 `preset:<presetId>`,所以同一份预设不会攒出多份规则。 */
  fun toRule(preset: PricePreset): PriceRule = PriceRule(
    id = ruleIdOf(preset),
    version = preset.version,
    providerId = preset.providerId,
    providerName = preset.providerName,
    model = preset.model,
    type = preset.type,
    baseRate = preset.baseRate,
    periods = preset.periods,
    holidays = preset.holidays,
    timeZoneId = preset.timeZoneId,
    effectiveFrom = preset.effectiveFromDate.takeIf { it.isNotBlank() }
      ?.let { PricingClockAt.startOfDay(it, preset.timeZoneId) },
    source = PriceRuleSource.OFFICIAL_ADOPTED,
    updatedAt = 0L,
    sourceUrl = preset.sourceUrl,
    verifiedOn = preset.verifiedOn,
    presetId = preset.id,
    adoptedPresetVersion = preset.version,
    userModified = false,
    note = preset.note,
  )

  fun ruleIdOf(preset: PricePreset): String = "preset:${preset.id}"

  /**
   * 应用官方预设。
   *
   * - 没有对应规则 → 新建([PresetApplyResult.APPLIED]);
   * - 有、用户没改过、版本更低 → 更新([PresetApplyResult.UPDATED]);
   * - 有、用户改过 → **原样保留**([PresetApplyResult.SKIPPED_USER_MODIFIED]);
   * - 有、版本已经一样 → 什么都不做([PresetApplyResult.UNCHANGED])。
   */
  fun apply(config: PriceRuleConfig, preset: PricePreset, now: Long = System.currentTimeMillis()): PresetApplication {
    val ruleId = ruleIdOf(preset)
    val existing = config.ruleOf(ruleId)
    if (existing == null) {
      val fresh = toRule(preset).copy(updatedAt = now)
      return PresetApplication(
        config = config.copy(
          rules = config.rules + fresh,
          adoptedPresets = config.adoptedPresets + (preset.id to preset.version),
        ),
        result = PresetApplyResult.APPLIED,
        ruleId = ruleId,
        message = "已应用官方预设:${preset.providerName} ${preset.model} v${preset.version}",
      )
    }
    if (existing.userModified) {
      return PresetApplication(
        config = config,
        result = PresetApplyResult.SKIPPED_USER_MODIFIED,
        ruleId = ruleId,
        message = "这条规则已被你修改过,保留你的配置(未应用官方 v${preset.version})",
      )
    }
    if (existing.adoptedPresetVersion >= preset.version && diff(existing, preset).changes.isEmpty()) {
      return PresetApplication(
        config = config.copy(adoptedPresets = config.adoptedPresets + (preset.id to existing.adoptedPresetVersion)),
        result = PresetApplyResult.UNCHANGED,
        ruleId = ruleId,
        message = "已经是最新版本(v${existing.adoptedPresetVersion})",
      )
    }
    val refreshed = toRule(preset).copy(updatedAt = now)
    return PresetApplication(
      config = config.copy(
        rules = config.rules.map { if (it.id == ruleId) refreshed else it },
        adoptedPresets = config.adoptedPresets + (preset.id to preset.version),
      ),
      result = PresetApplyResult.UPDATED,
      ruleId = ruleId,
      message = "已更新到官方 v${preset.version}",
    )
  }

  /**
   * 复制官方预设成**用户自己的规则**(之后官方怎么更新都不会碰它)。
   *
   * 默认规则 id 用 `user:<presetId>`,冲突时追加数字后缀,与预设规则并存 —— 用户可以先复制一份慢慢改,
   * 原预设规则留着随时可以对回官方价。
   */
  fun copyToUser(
    config: PriceRuleConfig,
    preset: PricePreset,
    now: Long = System.currentTimeMillis(),
    ruleId: String = "user:${preset.id}",
  ): PriceRuleConfig {
    var uniqueId = ruleId
    var suffix = 2
    while (config.ruleOf(uniqueId) != null) uniqueId = "$ruleId-${suffix++}"
    val copy = toRule(preset).copy(
      id = uniqueId,
      enabled = false,
      source = PriceRuleSource.USER,
      adoptedPresetVersion = preset.version,
      presetId = "",
      userModified = true,
      updatedAt = now,
      note = preset.note,
    )
    return config.upsert(copy, now)
  }

  /** 恢复官方预设默认值:丢掉用户改动,重新按预设生成(规则 id 不变)。 */
  fun resetToOfficial(
    config: PriceRuleConfig,
    preset: PricePreset,
    now: Long = System.currentTimeMillis(),
  ): PriceRuleConfig {
    val ruleId = ruleIdOf(preset)
    val fresh = toRule(preset).copy(updatedAt = now, userModified = false)
    val next = config.rules.toMutableList()
    val index = next.indexOfFirst { it.id == ruleId }
    if (index >= 0) next[index] = fresh else next.add(fresh)
    return config.copy(
      rules = next,
      adoptedPresets = config.adoptedPresets + (preset.id to preset.version),
    )
  }

  /** 新旧价格差异(界面展示用)。空 [PresetDiff.changes] 表示「和已应用的版本一模一样」。 */
  fun diff(rule: PriceRule?, preset: PricePreset): PresetDiff {
    if (rule == null) {
      return PresetDiff(preset.id, appliedVersion = 0, presetVersion = preset.version, changes = listOf("尚未应用这份预设"))
    }
    val changes = mutableListOf<String>()
    val target = toRule(preset)
    if (rule.providerId != target.providerId) changes.add("服务商范围变化")
    if (rule.apiConfigId != target.apiConfigId) changes.add("API 配置范围变化")
    if (rule.modelRole != target.modelRole) changes.add("模型角色范围变化")
    if (rule.type != target.type) changes.add("计价类型变化")
    if (rule.effectiveFrom != target.effectiveFrom || rule.effectiveTo != target.effectiveTo) changes.add("生效窗口变化")
    if (rule.holidays != target.holidays) changes.add("节假日价格窗口变化")
    if (rule.model != preset.model) changes.add("模型 ${rule.model} → ${preset.model}")
    if (rule.timeZoneId != preset.timeZoneId) changes.add("时区 ${rule.timeZoneId} → ${preset.timeZoneId}")
    changes.addAll(rateDiff("默认档", rule.baseRate, preset.baseRate))
    if (rule.periods.map { it.id } != preset.periods.map { it.id }) changes.add("时段顺序或集合变化")
    val rulePeriods = rule.periods.associateBy { it.id }
    preset.periods.forEach { period ->
      val old = rulePeriods[period.id]
      if (old == null) {
        changes.add("新增时段 ${period.label.ifBlank { period.id }}(${period.startText}-${period.endText})")
      } else {
        changes.addAll(rateDiff(period.label.ifBlank { period.id }, old.rate, period.rate))
        if (old.startMinute != period.startMinute || old.endMinute != period.endMinute) {
          changes.add(
            "${period.label.ifBlank { period.id }} 时段 ${old.startText}-${old.endText} → ${period.startText}-${period.endText}"
          )
        }
        if (old.days != period.days) {
          changes.add("${period.label.ifBlank { period.id }} 适用星期 ${daysText(old.days)} → ${daysText(period.days)}")
        }
      }
    }
    rule.periods.filter { period -> preset.periods.none { it.id == period.id } }
      .forEach { changes.add("移除时段 ${it.label.ifBlank { it.id }}") }
    return PresetDiff(
      presetId = preset.id,
      appliedVersion = rule.adoptedPresetVersion,
      presetVersion = preset.version,
      changes = changes,
    )
  }

  private fun rateDiff(label: String, old: PriceRate, new: PriceRate): List<String> {
    val changes = mutableListOf<String>()
    fun line(name: String, a: java.math.BigDecimal, b: java.math.BigDecimal) {
      if (a.compareTo(b) != 0) {
        changes.add("$label $name ${old.currency} ${Decimal.plain(a)} → ${new.currency} ${Decimal.plain(b)}")
      }
    }
    line("输入", old.input, new.input)
    line("缓存命中", old.cacheHit, new.cacheHit)
    line("缓存未命中", old.cacheMiss, new.cacheMiss)
    line("输出", old.output, new.output)
    if (old.unitTokens != new.unitTokens) changes.add("$label 计价单位 每 ${old.unitTokens} → 每 ${new.unitTokens} token")
    if (old.currency != new.currency) changes.add("$label 币种 ${old.currency} → ${new.currency}")
    return changes
  }

  private fun daysText(days: Set<Int>): String {
    if (days.isEmpty()) return "每天"
    val names = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    return days.sorted().joinToString(",") { names.getOrElse(it - 1) { "$it" } }
  }
}

/** 一份预设相对已应用版本的差异。 */
data class PresetDiff(
  val presetId: String,
  val appliedVersion: Int,
  val presetVersion: Int,
  val changes: List<String>,
) {
  val hasChanges: Boolean get() = changes.isNotEmpty()

  val isNewer: Boolean get() = presetVersion > appliedVersion
}
