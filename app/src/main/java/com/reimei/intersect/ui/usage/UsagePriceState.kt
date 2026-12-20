package com.reimei.intersect.ui.usage

import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.SettlementRow
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.PricePreset
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleDiff
import com.reimei.intersect.data.pricing.PriceRuleSource
import com.reimei.intersect.data.pricing.PriceRuleValidator
import com.reimei.intersect.data.pricing.PriceText
import com.reimei.intersect.data.pricing.PresetDiff
import com.reimei.intersect.data.pricing.OfficialPresets
import java.math.BigDecimal
import java.util.Locale

/** 价格配置页的三个分段(任务书的「官方预设 / 我的规则 / 历史结算」)。 */
internal enum class UsagePriceSection(val label: String) {
  Presets("官方预设"),
  Rules("我的规则"),
  Settlements("历史结算"),
}

/** 一份官方预设在这个本地配置里的处境。 */
internal enum class UsagePresetStatus(val label: String) {
  /** 本地还没有对应规则。 */
  NotApplied("未应用"),

  /** 已应用,且和本地一致。 */
  Applied("已应用"),

  /** 已应用,但官方包里有更新版本。 */
  UpdateAvailable("有新版本"),

  /** 已应用过,但用户改过 → 官方更新**不会**覆盖。 */
  UserModified("已被你修改"),
}

/**
 * 一行官方预设的视图数据。
 *
 * 三种状态互斥,而且「用户改过」优先于「有新版本」:后者会让用户以为点一下就变回官方价,
 * 实际上按设计是不会覆盖的,先讲清楚比先给个按钮重要。
 */
internal data class UsagePresetItem(
  val preset: PricePreset,
  val appliedRule: PriceRule?,
  val diff: PresetDiff,
) {
  val status: UsagePresetStatus
    get() = when {
      appliedRule == null -> UsagePresetStatus.NotApplied
      appliedRule.userModified -> UsagePresetStatus.UserModified
      diff.isNewer || diff.hasChanges -> UsagePresetStatus.UpdateAvailable
      else -> UsagePresetStatus.Applied
    }

  val appliedVersion: Int get() = appliedRule?.adoptedPresetVersion ?: 0

  /** 预设的峰谷说明:有峰谷时段时列出各档时间窗,固定价格时只有一行。 */
  val windowText: String
    get() = if (preset.periods.isEmpty()) {
      "固定价格 · 全天同一档"
    } else {
      // 用「 · 」分隔:文案翻译时整串查不到会按这个分隔符拆开逐段翻(见 matchPattern)
      preset.periods.joinToString(" · ") {
        "${it.label.ifBlank { it.id }} ${PriceText.window(it)}"
      }
    }

  /** 来源与日期:价格是别人定的,出处必须跟着显示。 */
  val sourceText: String
    get() = listOf(
      "核实 ${preset.verifiedOn.ifBlank { "未标注" }}",
      "生效 ${preset.effectiveFromDate.ifBlank { "未公布" }}",
      "v${preset.version}",
    ).joinToString(" · ")
}

/** 一行「我的规则」的视图数据。 */
internal data class UsageRuleItem(
  val rule: PriceRule,
  /** 单条规则自身的结构问题(负价 / 时段重叠 / 时区非法......),直接显示在行上。 */
  val issues: List<String>,
) {
  val statusText: String get() = if (rule.enabled) "启用" else "已停用"

  val sourceText: String
    get() = when (rule.source) {
      PriceRuleSource.OFFICIAL_ADOPTED ->
        "官方预设" + (rule.verifiedOn.takeIf { it.isNotBlank() }?.let { " · 核实 $it" } ?: "")

      else -> PriceRuleSource.USER.label
    }

  /** 一句话说清这条规则什么时候用哪一档价。 */
  val rateText: String
    get() = buildString {
      append(PriceText.rate(rule.baseRate))
      if (rule.periods.isNotEmpty()) append(" · ${rule.periods.size} 个时段")
      if (rule.holidays.isNotEmpty()) append(" · ${rule.holidays.size} 个节假日窗口")
    }

  val effectiveText: String get() = PriceText.effective(rule.effectiveFrom, rule.effectiveTo, rule.timeZoneId)
}

/** 页面要展示的全部只读数据。 */
internal data class UsagePriceData(
  val presets: List<UsagePresetItem> = emptyList(),
  val rules: List<UsageRuleItem> = emptyList(),
  val bundleVersion: Int = 0,
  val bundleUpdatedAt: String = "",
  /** 跨规则的冲突(同一优先级下两条规则抢同一次请求)。 */
  val conflicts: List<String> = emptyList(),
)

/**
 * 价格配置页的**纯逻辑**(不碰 Compose、不查库,可 JVM 单测)。
 *
 * 界面只负责把这里算好的结构画出来:预设处境的判定、规则的校验结果、结算差额的比较
 * 都在这里,因为它们每一条都对应一条业务规矩,值得被测试钉住。
 */
internal object UsagePriceLogic {

  fun presets(bundle: List<PricePreset>, config: PriceRuleConfig): List<UsagePresetItem> =
    bundle.map { preset ->
      val rule = config.ruleOf(OfficialPresets.ruleIdOf(preset)) ?: config.rulesOfPreset(preset.id)
      UsagePresetItem(
        preset = preset,
        appliedRule = rule,
        // 差异相对「已应用的规则」;没应用过时 diff 会写成「尚未应用这份预设」
        diff = OfficialPresets.diff(rule, preset),
      )
    }

  fun rules(config: PriceRuleConfig): List<UsageRuleItem> {
    val issuesByRule = PriceRuleValidator.issues(config.rules).groupBy({ it.ruleId }, { it.message })
    return config.rules
      // 官方预设规则排前面,其次是用户规则;同组内按模型名,保证顺序稳定
      .sortedWith(
        compareBy(
          { if (it.source == PriceRuleSource.OFFICIAL_ADOPTED) 0 else 1 },
          { it.model.lowercase(Locale.US) },
          { it.id },
        )
      )
      .map { rule -> UsageRuleItem(rule = rule, issues = issuesByRule[rule.id].orEmpty()) }
  }

  fun conflicts(config: PriceRuleConfig): List<String> =
    PriceRuleValidator.conflicts(config.rules.filter { it.enabled })
      .map { "${it.ruleIds.joinToString(" / ")}:${it.reason}" }

  fun data(bundle: List<PricePreset>, bundleVersion: Int, bundleUpdatedAt: String, config: PriceRuleConfig): UsagePriceData =
    UsagePriceData(
      presets = presets(bundle, config),
      rules = rules(config),
      bundleVersion = bundleVersion,
      bundleUpdatedAt = bundleUpdatedAt,
      conflicts = conflicts(config),
    )

  /* -------------------- 金额与文案 -------------------- */

  /**
   * 金额文本:**没有金额就是「未估算」**,不是 `0.00`。
   *
   * 这条规则在这里集中一次,免得每个界面各写一遍再各自写错。
   */
  fun amount(amountText: String, currency: String): String {
    val text = amountText.trim()
    if (text.isEmpty()) return "未估算"
    val value = Decimal.parse(text) ?: return "未估算"
    return com.reimei.intersect.ui.UsageFmt.money(value, currency)
  }

  /** 结算行的差额文案;跨币种 / 缺金额时明确说「不比较」而不是给个数。 */
  fun deltaText(row: SettlementRow): String {
    if (!row.hasRecompute) return "未重算"
    if (row.recomputeUnknown) return "重算也算不出来"
    val delta: BigDecimal = row.delta() ?: return "币种不同,不比较"
    val sign = if (delta.signum() >= 0) "+" else "-"
    return sign + com.reimei.intersect.ui.UsageFmt.money(delta.abs(), row.recomputedCurrency)
  }

  /** 价格快照的一句话摘要(结算行展开时用)。 */
  fun snapshotText(row: SettlementRow): List<String> {
    if (!row.hasSnapshot) return listOf("这笔没有价格快照(历史数据)")
    val lines = mutableListOf<String>()
    lines.add("规则 ${row.ruleId.ifBlank { "未知" }}${if (row.ruleVersion > 0) " v${row.ruleVersion}" else ""}")
    if (row.ruleSource.isNotBlank()) lines.add("来源 ${row.ruleSource}")
    if (row.periodLabel.isNotBlank()) lines.add("档位 ${row.periodLabel}")
    if (row.localTime.isNotBlank()) {
      lines.add("本地时间 ${row.localTime}${if (row.timeZoneId.isNotBlank()) " (${row.timeZoneId})" else ""}")
    }
    val unit = if (row.unitTokens > 0L) row.unitTokens else 1_000_000L
    val currency = row.unitCurrency.ifBlank { row.currency }
    if (row.unitInput.isNotBlank() || row.unitOutput.isNotBlank()) {
      val mark = "?"
      lines.add(
        "单价 输入 ${row.unitInput.ifBlank { mark }} / 命中 ${row.unitCacheHit.ifBlank { mark }} / " +
          "未命中 ${row.unitCacheMiss.ifBlank { mark }} / 输出 ${row.unitOutput.ifBlank { mark }} " +
          "${currency.ifBlank { "未知" }} 每 $unit token"
      )
    }
    if (row.presetId.isNotBlank()) lines.add("官方预设 ${row.presetId} v${row.presetVersion}")
    return lines
  }

  /** 待确认的价格变更清单(编辑规则 → 用户确认 → 才落库)。 */
  fun diff(old: PriceRule?, new: PriceRule): List<String> = PriceRuleDiff.describe(old, new)
}
