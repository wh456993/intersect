package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * `PriceRule.enabled`(阶段 4-B 的规则启停)的三条硬要求:
 *
 * 1. **默认 true**:阶段 3 的旧 JSON 没有这个字段,读进来必须是启用状态,行为不能变;
 * 2. **停用即不匹配**:匹配阶段直接跳过,结果是「没规则」→ 未估算,而不是按 0 元记账;
 * 3. **停用算用户修改**:否则用户停用一条官方规则后,下一次官方更新会把它悄悄打开。
 */
class PriceRuleEnabledTest {

  private val rate = PriceRate(
    input = BigDecimal("2"),
    cacheHit = BigDecimal("0.2"),
    cacheMiss = BigDecimal("2"),
    output = BigDecimal("8"),
    currency = "CNY",
  )

  private fun rule(
    id: String = "r1",
    enabled: Boolean = true,
    model: String = "deepseek-chat",
    source: PriceRuleSource = PriceRuleSource.USER,
    userModified: Boolean = false,
    presetId: String = "",
    adoptedPresetVersion: Int = 0,
  ) = PriceRule(
    id = id,
    providerId = "api.deepseek.com",
    model = model,
    type = PriceRuleType.FLAT,
    baseRate = rate,
    timeZoneId = "Asia/Shanghai",
    source = source,
    userModified = userModified,
    presetId = presetId,
    adoptedPresetVersion = adoptedPresetVersion,
    enabled = enabled,
  )

  private fun query(model: String = "deepseek-chat") = PriceQuery(
    timestamp = 1_800_000_000_000L,
    providerId = "api.deepseek.com",
    apiConfigId = "cfg-1",
    model = model,
    modelRole = "chat",
  )

  @Test
  fun `新规则的 enabled 默认为 true`() {
    assertTrue(PriceRule(id = "x", baseRate = rate).enabled)
    // 草稿层也要带上默认值,否则编辑器打开老规则会把它变成停用
    assertTrue(RuleDraft.of(rule()).enabled)
  }

  @Test
  fun `停用的规则不参与匹配`() {
    val enabled = rule(enabled = true)
    val disabled = rule(enabled = false)
    assertTrue(PriceRuleMatcher.applies(enabled, query()))
    assertFalse(PriceRuleMatcher.applies(disabled, query()))

    // 只有一条停用规则 = 这次请求没有价格(未估算),不是 0 元
    assertEquals(PriceMatch.None, PriceRuleMatcher.match(query(), listOf(disabled)))
    val hit = PriceRuleMatcher.match(query(), listOf(disabled, enabled))
    assertTrue(hit is PriceMatch.Hit)
    assertEquals(enabled, (hit as PriceMatch.Hit).rule)
  }

  @Test
  fun `停用的规则不会占优先级`() {
    // 精确匹配的规则停用后,通配规则应当正常接住这次请求
    val exact = rule(id = "exact", enabled = false, model = "deepseek-chat")
    val wildcard = rule(id = "wild", enabled = true, model = "deepseek-*")
    val match = PriceRuleMatcher.match(query(), listOf(exact, wildcard))
    assertTrue(match is PriceMatch.Hit)
    assertEquals("wild", (match as PriceMatch.Hit).rule.id)
  }

  @Test
  fun `enabled 进 JSON 并能原样读回`() {
    val config = PriceRuleConfig(rules = listOf(rule(id = "on", enabled = true), rule("off", enabled = false)))
    val text = PriceRuleJson.encode(config)
    assertTrue(text.contains("\"enabled\""))
    val back = PriceRuleJson.decode(text)
    assertTrue(back.ruleOf("on")!!.enabled)
    assertFalse(back.ruleOf("off")!!.enabled)
  }

  @Test
  fun `旧 JSON 缺 enabled 字段时按启用处理`() {
    // 阶段 3 写出来的规则长这样:没有 enabled 这个键
    val legacy = """
      {
        "rules": [
          {
            "id": "old",
            "providerId": "api.deepseek.com",
            "model": "deepseek-chat",
            "type": "flat",
            "timezone": "Asia/Shanghai",
            "base_rate": {"input": "2", "cache_hit": "0.2", "cache_miss": "2", "output": "8", "currency": "CNY", "unit_tokens": 1000000},
            "periods": [],
            "holidays": []
          }
        ]
      }
    """.trimIndent()
    val config = PriceRuleJson.decode(legacy)
    val decoded = config.ruleOf("old")
    assertNotNull(decoded)
    assertTrue("旧配置必须默认启用", decoded!!.enabled)
  }

  @Test
  fun `停用官方规则会被记为用户修改 官方更新不会把它打开`() {
    val preset = PricePreset(
      id = "deepseek-chat",
      providerId = "api.deepseek.com",
      providerName = "DeepSeek",
      model = "deepseek-chat",
      displayName = "DeepSeek Chat",
      currency = "CNY",
      unitTokens = DEFAULT_UNIT_TOKENS,
      type = PriceRuleType.FLAT,
      timeZoneId = "Asia/Shanghai",
      baseRate = rate,
      verifiedOn = "2026-11-29",
      effectiveFromDate = "2026-12-01",
      version = 2,
    )
    val adopted = OfficialPresets.apply(PriceRuleConfig(), preset)
    val applied = adopted.config.rules.first()
    assertTrue(applied.enabled)
    assertFalse("刚应用的官方规则不算用户修改", applied.userModified)

    // 用户只是把它停用,单价一个字都没改
    val disabled = applied.copy(enabled = false)
    val afterToggle = adopted.config.upsert(disabled)
    val stored = afterToggle.rules.first()
    assertFalse(stored.enabled)
    assertTrue("停用也算用户修改,否则官方更新会悄悄打开", stored.userModified)

    // 官方再发一版:必须原样保留(仍然是停用)
    val application = OfficialPresets.apply(afterToggle, preset.copy(version = 3))
    assertEquals(PresetApplyResult.SKIPPED_USER_MODIFIED, application.result)
    assertFalse(application.config.rules.first().enabled)
  }

  @Test
  fun `只是改回启用 不会把用户修改标记误清掉`() {
    val adopted = PriceRule(
      id = "preset:deepseek-chat",
      providerId = "api.deepseek.com",
      model = "deepseek-chat",
      baseRate = rate,
      timeZoneId = "Asia/Shanghai",
      source = PriceRuleSource.OFFICIAL_ADOPTED,
      userModified = true,
      enabled = true,
    )
    val config = PriceRuleConfig(rules = listOf(adopted))
    // 内容相同(仍启用)⇒ 不算新的修改,标记保持
    val same = config.upsert(adopted)
    assertTrue(same.rules.first().userModified)
  }
}
