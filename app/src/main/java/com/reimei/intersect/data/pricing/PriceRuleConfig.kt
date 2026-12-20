package com.reimei.intersect.data.pricing

import java.math.BigDecimal

/**
 * 本地价格配置:用户手上那一份(规则清单 + 汇率 + 自定义服务商 / 模型 + 预设采用记录)。
 *
 * 所有方法都是**纯函数**(返回新实例),不碰 SharedPreferences —— 读写由 [PriceRuleStore] 负责,
 * 这样「应用预设时到底改了什么」可以直接单测。
 *
 * 历史流水不读这份配置:每笔请求在结算时已经把用到的单价 / 规则 id / 币种写进了快照。
 * 改这里、删这里,只是影响**以后**的请求。这是阶段 3 最重要的一条不变式。
 */
data class PriceRuleConfig(
  val rules: List<PriceRule> = emptyList(),
  /** 「源币种 → 目标币种」的汇率,只放用户 / 应用明确给过的值。 */
  val fxRates: Map<String, BigDecimal> = emptyMap(),
  val targetCurrency: String = "CNY",
  /** 最近一次读到的官方预设包版本(仅用于「有新预设」提示)。 */
  val presetBundleVersion: Int = 0,
  /** presetId → 已应用的预设版本。 */
  val adoptedPresets: Map<String, Int> = emptyMap(),
  /** 自定义服务商:id → 显示名。 */
  val providers: Map<String, String> = emptyMap(),
  /** 自定义模型:模型 id → 显示名。 */
  val models: Map<String, String> = emptyMap(),
) {
  val hasRules: Boolean get() = rules.isNotEmpty()

  fun ruleOf(id: String): PriceRule? = rules.firstOrNull { it.id == id }

  fun rulesOfPreset(presetId: String): PriceRule? = rules.firstOrNull { it.presetId == presetId }

  /** 主模型 / 记忆 / 修复 / 诊断各会走一次匹配,这里只做一层薄封装。 */
  fun match(query: PriceQuery): PriceMatch = PriceRuleMatcher.match(query, rules)

  /** 新增或替换一条规则;**编辑已应用的官方规则会自动打上「用户改过」标记**。 */
  fun upsert(rule: PriceRule, now: Long = System.currentTimeMillis()): PriceRuleConfig {
    val existing = ruleOf(rule.id)
    val merged = rule.copy(
      version = (existing?.version ?: 0) + 1,
      updatedAt = now,
      userModified = rule.userModified ||
        (existing != null && existing.source == PriceRuleSource.OFFICIAL_ADOPTED && !sameContent(existing, rule)),
    )
    val next = rules.toMutableList()
    val index = next.indexOfFirst { it.id == rule.id }
    if (index >= 0) next[index] = merged else next.add(merged)
    return copy(rules = next)
  }

  /** 删除一条规则。历史流水不受影响 —— 快照里已经有它当时用的单价了。 */
  fun remove(id: String): PriceRuleConfig =
    copy(
      rules = rules.filterNot { it.id == id },
      adoptedPresets = adoptedPresets - (ruleOf(id)?.presetId ?: ""),
    )

  fun addProvider(id: String, name: String): PriceRuleConfig {
    val key = id.trim()
    if (key.isEmpty()) return this
    return copy(providers = providers + (key to name.trim().ifEmpty { key }))
  }

  fun addModel(id: String, name: String): PriceRuleConfig {
    val key = id.trim()
    if (key.isEmpty()) return this
    return copy(models = models + (key to name.trim().ifEmpty { key }))
  }

  fun setFxRate(currency: String, rate: BigDecimal): PriceRuleConfig {
    val key = currency.trim().uppercase()
    if (key.isEmpty() || Decimal.isNegative(rate) || rate.signum() == 0) return this
    return copy(fxRates = fxRates + (key to rate))
  }

  fun fxPolicy(): FxPolicy = FxPolicy(targetCurrency = targetCurrency, rates = fxRates)

  /**
   * 内容是否一致(用户改没改过)。
   *
   * [PriceRule.enabled] 也算内容:把一条官方规则停用,是明确的用户意图,
   * 不能让下一次「应用官方预设」把它悄悄打开 —— 官方更新遇到停用过的规则同样保留用户配置。
   *
   * 生效期 / 类型 / 备注同样算内容:只把失效日期提前一天也是用户明确改过,
   * 漏比其中任何一项,官方升版都会把用户的改动悄悄还原。
   */
  private fun sameContent(a: PriceRule, b: PriceRule): Boolean =
    a.enabled == b.enabled &&
      a.type == b.type &&
      a.baseRate.sameAs(b.baseRate) &&
      a.periods.map { it.id to it.startMinute to it.endMinute to it.days to it.rate.text() } ==
      b.periods.map { it.id to it.startMinute to it.endMinute to it.days to it.rate.text() } &&
      sameHolidays(a.holidays, b.holidays) &&
      a.model == b.model &&
      a.modelRole == b.modelRole &&
      a.apiConfigId == b.apiConfigId &&
      a.providerId == b.providerId &&
      a.timeZoneId == b.timeZoneId &&
      a.effectiveFrom == b.effectiveFrom &&
      a.effectiveTo == b.effectiveTo &&
      a.note == b.note

  /** 节假日逐字段比较:`PriceRate` 里是 [BigDecimal],`==` 对 `0.10` / `0.1` 会判不等。 */
  private fun sameHolidays(a: List<PriceHoliday>, b: List<PriceHoliday>): Boolean =
    a.size == b.size && a.indices.all { index ->
      val left = a[index]
      val right = b[index]
      left.fromDate == right.fromDate &&
        left.toDate == right.toDate &&
        left.label == right.label &&
        left.rate.sameAs(right.rate)
    }
}
