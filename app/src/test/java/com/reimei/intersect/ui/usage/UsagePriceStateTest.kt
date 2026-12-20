package com.reimei.intersect.ui.usage

import com.reimei.intersect.data.SettlementRow
import com.reimei.intersect.data.pricing.DEFAULT_UNIT_TOKENS
import com.reimei.intersect.data.pricing.PricePreset
import com.reimei.intersect.data.pricing.PriceRate
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleSource
import com.reimei.intersect.data.pricing.PriceRuleType
import com.reimei.intersect.data.pricing.PricingStatus
import com.reimei.intersect.data.pricing.OfficialPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 价格配置页的纯逻辑([UsagePriceLogic] / [UsagePresetItem] / [UsageRuleItem])。
 *
 * 界面本身没法在 JVM 单测里点,所以「什么算已应用」「什么时候显示未估算而不是 0.00」
 * 「跨币种差额怎么说」这些判断必须先落在可测函数里,否则只能靠肉眼在真机上看。
 */
class UsagePriceStateTest {

  private val rate = PriceRate(
    input = BigDecimal("2"),
    cacheHit = BigDecimal("0.2"),
    cacheMiss = BigDecimal("2"),
    output = BigDecimal("8"),
    currency = "CNY",
  )

  private val preset = PricePreset(
    id = "deepseek-chat",
    providerId = "api.deepseek.com",
    providerName = "DeepSeek",
    model = "deepseek-chat",
    displayName = "DeepSeek Chat",
    currency = "CNY",
    unitTokens = DEFAULT_UNIT_TOKENS,
    type = PriceRuleType.TIME_OF_DAY,
    timeZoneId = "Asia/Shanghai",
    baseRate = rate,
    sourceUrl = "https://api-docs.deepseek.com/zh-cn/quick_start/pricing",
    verifiedOn = "2026-11-29",
    effectiveFromDate = "2026-12-01",
    version = 2,
  )

  private fun rule(
    id: String = "r1",
    model: String = "deepseek-chat",
    source: PriceRuleSource = PriceRuleSource.USER,
    userModified: Boolean = false,
    enabled: Boolean = true,
    adoptedPresetVersion: Int = 0,
    presetId: String = "",
  ) = PriceRule(
    id = id,
    providerId = "api.deepseek.com",
    model = model,
    type = PriceRuleType.FLAT,
    baseRate = rate,
    timeZoneId = "Asia/Shanghai",
    source = source,
    userModified = userModified,
    enabled = enabled,
    adoptedPresetVersion = adoptedPresetVersion,
    presetId = presetId,
  )

  private fun row(
    amountText: String = "1.20",
    currency: String = "CNY",
    recomputedText: String = "",
    recomputedCurrency: String = "",
    recomputedAt: Long = 0L,
  ) = SettlementRow(
    id = 1L,
    timestamp = 1_800_000_000_000L,
    providerId = "api.deepseek.com",
    apiConfigId = "cfg-1",
    model = "deepseek-chat",
    modelRole = "chat",
    promptTokens = 1000,
    cachedTokens = 0,
    completionTokens = 500,
    amountText = amountText,
    currency = currency,
    pricingStatus = PricingStatus.ESTIMATED,
    meteringStatus = "metered",
    ruleId = "preset:deepseek-chat",
    ruleVersion = 1,
    ruleType = "time",
    ruleSource = "official_adopted",
    periodLabel = "高峰",
    unitTokens = 1_000_000L,
    unitCurrency = "CNY",
    unitInput = "2",
    unitCacheHit = "0.2",
    unitCacheMiss = "2",
    unitOutput = "8",
    timeZoneId = "Asia/Shanghai",
    localTime = "2026-12-01 10:30",
    presetId = "deepseek-chat",
    presetVersion = 2,
    recomputedAmountText = recomputedText,
    recomputedCurrency = recomputedCurrency,
    recomputedAt = recomputedAt,
    recomputedRuleId = if (recomputedAt > 0) "preset:deepseek-chat" else "",
  )

  /* -------------------- 官方预设的处境 -------------------- */

  @Test
  fun `没应用过的预设是未应用`() {
    val items = UsagePriceLogic.presets(listOf(preset), PriceRuleConfig())
    assertEquals(1, items.size)
    assertEquals(UsagePresetStatus.NotApplied, items[0].status)
    assertNull(items[0].appliedRule)
    assertTrue(items[0].diff.changes.any { it.contains("尚未应用") })
  }

  @Test
  fun `应用后是已应用 有新版本时提示更新`() {
    val applied = OfficialPresets.apply(PriceRuleConfig(), preset)
    val item = UsagePriceLogic.presets(listOf(preset), applied.config).first()
    assertEquals(UsagePresetStatus.Applied, item.status)
    assertNotNull(item.appliedRule)

    // 官方发了 v3:同一份本地配置就变成「有新版本」
    val newer = UsagePriceLogic.presets(listOf(preset.copy(version = 3)), applied.config).first()
    assertEquals(UsagePresetStatus.UpdateAvailable, newer.status)
  }

  @Test
  fun `用户改过的预设优先报已被修改 而不是有新版本`() {
    val applied = OfficialPresets.apply(PriceRuleConfig(), preset)
    val edited = applied.config.upsert(
      applied.config.rules.first().copy(baseRate = rate.copy(output = BigDecimal("9")))
    )
    val item = UsagePriceLogic.presets(listOf(preset.copy(version = 3)), edited).first()
    assertEquals(UsagePresetStatus.UserModified, item.status)
    assertEquals(2, item.appliedVersion)
  }

  @Test
  fun `预设的来源与核实日期会显示出来`() {
    val item = UsagePriceLogic.presets(listOf(preset), PriceRuleConfig()).first()
    assertTrue(item.sourceText.contains("2026-11-29"))
    assertTrue(item.sourceText.contains("2026-12-01"))
    assertTrue(item.sourceText.contains("v2"))
    // 没有峰谷时段时明说「全天同一档」,而不是留空
    assertEquals("固定价格 · 全天同一档", item.windowText)
  }

  /* -------------------- 规则列表 -------------------- */

  @Test
  fun `官方规则排在用户规则前面 顺序稳定`() {
    val config = PriceRuleConfig(
      rules = listOf(
        rule(id = "user-b", model = "b-model"),
        rule(id = "official", model = "z-model", source = PriceRuleSource.OFFICIAL_ADOPTED),
        rule(id = "user-a", model = "a-model"),
      )
    )
    val items = UsagePriceLogic.rules(config)
    assertEquals(listOf("official", "user-a", "user-b"), items.map { it.rule.id })
  }

  @Test
  fun `启停状态直接反映在行上`() {
    val items = UsagePriceLogic.rules(PriceRuleConfig(rules = listOf(rule(enabled = false))))
    assertEquals("已停用", items[0].statusText)
    assertEquals("启用", UsagePriceLogic.rules(PriceRuleConfig(rules = listOf(rule())))[0].statusText)
  }

  @Test
  fun `单条规则的校验问题跟到行上`() {
    val bad = rule(id = "bad").copy(baseRate = rate.copy(input = BigDecimal("-1")))
    val items = UsagePriceLogic.rules(PriceRuleConfig(rules = listOf(bad)))
    assertTrue("负价要报出来:${items[0].issues}", items[0].issues.isNotEmpty())
  }

  @Test
  fun `冲突只在启用的规则之间算`() {
    val a = rule(id = "a")
    val b = rule(id = "b")
    assertTrue(UsagePriceLogic.conflicts(PriceRuleConfig(rules = listOf(a, b))).isNotEmpty())
    // 停掉一条就不冲突了
    assertTrue(
      UsagePriceLogic.conflicts(PriceRuleConfig(rules = listOf(a, b.copy(enabled = false)))).isEmpty()
    )
  }

  /* -------------------- 金额文案 -------------------- */

  @Test
  fun `没有金额就是未估算 不显示 0_00`() {
    assertEquals("未估算", UsagePriceLogic.amount("", "CNY"))
    assertEquals("未估算", UsagePriceLogic.amount("   ", "CNY"))
    assertEquals("未估算", UsagePriceLogic.amount("abc", "CNY"))
  }

  @Test
  fun `有金额时按原币种显示 极小金额不塌成 0`() {
    assertEquals("¥1.20", com.reimei.intersect.ui.UsageFmt.money(BigDecimal("1.2"), "CNY"))
    assertEquals("未估算", UsagePriceLogic.amount("", "USD"))
    val tiny = UsagePriceLogic.amount("0.0004", "CNY")
    assertTrue("极小金额不许显示成 0.00:$tiny", tiny.contains("<0.01"))
  }

  @Test
  fun `差额文案区分未重算 算不出来 跨币种`() {
    assertEquals("未重算", UsagePriceLogic.deltaText(row()))
    assertEquals(
      "重算也算不出来",
      UsagePriceLogic.deltaText(row(recomputedAt = 1_900_000_000_000L))
    )
    assertEquals(
      "币种不同,不比较",
      UsagePriceLogic.deltaText(
        row(recomputedText = "0.20", recomputedCurrency = "USD", recomputedAt = 1_900_000_000_000L)
      )
    )
    val positive = UsagePriceLogic.deltaText(
      row(recomputedText = "1.50", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    )
    assertTrue("正差额要带 + 号:$positive", positive.startsWith("+"))
    val negative = UsagePriceLogic.deltaText(
      row(recomputedText = "1.00", recomputedCurrency = "CNY", recomputedAt = 1_900_000_000_000L)
    )
    assertTrue("负差额要带 - 号:$negative", negative.startsWith("-"))
  }

  @Test
  fun `价格快照摘要说清当时用了哪条规则哪一档`() {
    val lines = UsagePriceLogic.snapshotText(row()).joinToString(" | ")
    assertTrue(lines, lines.contains("preset:deepseek-chat"))
    assertTrue(lines, lines.contains("高峰"))
    assertTrue(lines, lines.contains("Asia/Shanghai"))
    assertTrue(lines, lines.contains("1000000"))
  }

  @Test
  fun `没有快照的历史行不编造单价`() {
    val legacy = row().copy(ruleId = "", unitCurrency = "", periodLabel = "", unitInput = "", unitOutput = "")
    val lines = UsagePriceLogic.snapshotText(legacy)
    assertEquals(1, lines.size)
    assertTrue(lines[0].contains("没有价格快照"))
  }

  /* -------------------- 差异 -------------------- */

  @Test
  fun `差异清单能说清改了哪个字段`() {
    val old = rule()
    val new = old.copy(baseRate = old.baseRate.copy(output = old.baseRate.output.add(java.math.BigDecimal("1"))))
    val changes = UsagePriceLogic.diff(old, new)
    assertTrue(changes.joinToString(" | "), changes.any { it.contains("输出") })
  }

  @Test
  fun `保存前的差异清单能把改动说清`() {
    val before = rule(id = "r1")
    val after = before.copy(baseRate = rate.copy(output = BigDecimal("9")))
    val changes = UsagePriceLogic.diff(before, after)
    assertTrue(changes.toString(), changes.any { it.contains("输出") })
    assertTrue(UsagePriceLogic.diff(before, before).isEmpty())
  }

  @Test
  fun `整页数据一次给全预设 规则 冲突`() {
    val config = PriceRuleConfig(rules = listOf(rule(id = "a"), rule(id = "b")))
    val data = UsagePriceLogic.data(listOf(preset), bundleVersion = 7, bundleUpdatedAt = "2026-12-01", config = config)
    assertEquals(1, data.presets.size)
    assertEquals(2, data.rules.size)
    assertEquals(7, data.bundleVersion)
    assertEquals("2026-12-01", data.bundleUpdatedAt)
    assertTrue(data.conflicts.isNotEmpty())
    assertFalse(data.presets.first().status == UsagePresetStatus.Applied)
  }
}
