package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * 用户价格配置([PriceRuleConfig])与官方预设动作的单元测试。
 *
 * 对应任务书「预设更新机制」的三条硬要求,一条一条钉住:
 * 1. 官方更新**不覆盖**用户改过的配置;
 * 2. 官方更新**不动**历史快照;
 * 3. 保留预设版本与核实日期,并给用户看新旧差异。
 */
class PriceRuleConfigTest {

  private val presetV1 = PricePreset(
    id = "deepseek-flash",
    providerId = "api.deepseek.com",
    providerName = "DeepSeek",
    model = "deepseek-flash",
    displayName = "DeepSeek V4.1 Flash",
    currency = "CNY",
    unitTokens = DEFAULT_UNIT_TOKENS,
    type = PriceRuleType.TIME_OF_DAY,
    timeZoneId = "Asia/Shanghai",
    baseRate = PriceRate(BigDecimal("1"), BigDecimal("0.02"), BigDecimal("1"), BigDecimal("4")),
    periods = listOf(
      PricePeriod(
        id = "peak-morning", label = "高峰时段(上午)", days = setOf(1, 2, 3, 4, 5),
        startMinute = 9 * 60, endMinute = 12 * 60,
        rate = PriceRate(BigDecimal("2"), BigDecimal("0.04"), BigDecimal("2"), BigDecimal("8")),
      )
    ),
    sourceUrl = "https://api-docs.deepseek.com/zh-cn/quick_start/pricing",
    verifiedOn = "2026-11-29",
    version = 1,
  )

  private fun presetV2() = presetV1.copy(
    version = 2,
    verifiedOn = "2026-12-15",
    baseRate = PriceRate(BigDecimal("1.1"), BigDecimal("0.022"), BigDecimal("1.1"), BigDecimal("4.4")),
  )

  @Test
  fun `首次应用官方预设 - 新建规则并记录预设版本`() {
    val application = OfficialPresets.apply(PriceRuleConfig(), presetV1, now = 1000L)
    assertEquals(PresetApplyResult.APPLIED, application.result)
    assertEquals("preset:deepseek-flash", application.ruleId)
    val rule = application.config.ruleOf("preset:deepseek-flash")!!
    assertEquals(PriceRuleSource.OFFICIAL_ADOPTED, rule.source)
    assertEquals("2026-11-29", rule.verifiedOn)
    assertEquals("https://api-docs.deepseek.com/zh-cn/quick_start/pricing", rule.sourceUrl)
    assertEquals(1, application.config.adoptedPresets["deepseek-flash"])
    assertFalse(rule.userModified)
  }

  @Test
  fun `重复应用同一版本 - 什么都不改`() {
    val once = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val twice = OfficialPresets.apply(once, presetV1)
    assertEquals(PresetApplyResult.UNCHANGED, twice.result)
    assertEquals(1, twice.config.rules.size)
  }

  @Test
  fun `官方更新 - 用户没改过就升级到新版本`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val updated = OfficialPresets.apply(adopted, presetV2())
    assertEquals(PresetApplyResult.UPDATED, updated.result)
    val rule = updated.config.ruleOf("preset:deepseek-flash")!!
    assertEquals(2, rule.adoptedPresetVersion)
    assertEquals("2026-12-15", rule.verifiedOn)
    assertEquals("1.1", Decimal.plain(rule.baseRate.cacheMiss))
    assertEquals(2, updated.config.adoptedPresets["deepseek-flash"])
  }

  @Test
  fun `官方更新 - 用户改过的配置不被覆盖`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val edited = adopted.upsert(
      adopted.ruleOf("preset:deepseek-flash")!!.copy(
        baseRate = PriceRate(BigDecimal("0.8"), BigDecimal("0.016"), BigDecimal("0.8"), BigDecimal("3.2"))
      )
    )
    assertTrue(edited.ruleOf("preset:deepseek-flash")!!.userModified)

    val outcome = OfficialPresets.apply(edited, presetV2())
    assertEquals(PresetApplyResult.SKIPPED_USER_MODIFIED, outcome.result)
    // 规则仍是用户那份:一点都没变
    val rule = outcome.config.ruleOf("preset:deepseek-flash")!!
    assertEquals("0.8", Decimal.plain(rule.baseRate.cacheMiss))
    assertEquals(1, rule.adoptedPresetVersion)
    assertTrue(outcome.message.contains("保留"))
  }

  @Test
  fun `差异展示 - 能列出新旧价格差异`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val diff = OfficialPresets.diff(adopted.ruleOf("preset:deepseek-flash"), presetV2())
    assertTrue(diff.isNewer)
    assertTrue(diff.hasChanges)
    assertTrue(diff.changes.any { it.contains("缓存未命中") })
    // 没应用过的预设:差异就是「尚未应用」
    val fresh = OfficialPresets.diff(null, presetV1)
    assertTrue(fresh.changes.any { it.contains("尚未应用") })
  }

  @Test
  fun `复制官方预设 - 生成一条独立的用户规则,原预设规则不受影响`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val copied = OfficialPresets.copyToUser(adopted, presetV1)
    assertEquals(2, copied.rules.size)
    val userRule = copied.ruleOf("user:deepseek-flash")!!
    assertEquals(PriceRuleSource.USER, userRule.source)
    assertTrue(userRule.userModified)
    // 官方那份仍是官方,官方更新只动它
    assertEquals(PriceRuleSource.OFFICIAL_ADOPTED, copied.ruleOf("preset:deepseek-flash")!!.source)
    val updated = OfficialPresets.apply(copied, presetV2())
    assertEquals(PresetApplyResult.UPDATED, updated.result)
    assertEquals("1", Decimal.plain(updated.config.ruleOf("user:deepseek-flash")!!.baseRate.cacheMiss))
  }

  @Test
  fun `恢复官方默认值 - 丢掉用户改动并回到预设版本`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    val edited = adopted.upsert(
      adopted.ruleOf("preset:deepseek-flash")!!.copy(
        baseRate = PriceRate(BigDecimal("9"), BigDecimal("9"), BigDecimal("9"), BigDecimal("9"))
      )
    )
    val reset = OfficialPresets.resetToOfficial(edited, presetV2())
    val rule = reset.ruleOf("preset:deepseek-flash")!!
    assertEquals("1.1", Decimal.plain(rule.baseRate.cacheMiss))
    assertFalse(rule.userModified)
    assertEquals(2, rule.adoptedPresetVersion)
  }

  @Test
  fun `删除规则 - 配置里没了,但已产生的快照仍是原值`() {
    val adopted = OfficialPresets.apply(PriceRuleConfig(), presetV1).config
    // 2026-11-30(周一)20:00 北京时间 —— 明确落在空闲档,不靠时间戳碰运气
    val at = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("Asia/Shanghai"), java.util.Locale.US).apply {
      clear()
      set(2026, 10, 30, 20, 0, 0)
    }.timeInMillis
    val query = PriceQuery(at, "api.deepseek.com", "", "deepseek-flash", "chat")
    val before = PriceEngine.price(
      PricingInput(query, 1_000_000, 0, 0),
      adopted.rules,
    )
    assertEquals(PricingStatus.ESTIMATED, before.snapshot.status)
    assertEquals("1", Decimal.plain(before.snapshot.amount!!))

    val removed = adopted.remove("preset:deepseek-flash")
    assertNull(removed.ruleOf("preset:deepseek-flash"))
    // 配置删了以后不再能算价 —— 但那条历史快照一动不动(它是不可变值)
    val after = PriceEngine.price(PricingInput(query, 1_000_000, 0, 0), removed.rules)
    assertEquals(PricingStatus.UNESTIMATED_NO_RULE, after.snapshot.status)
    assertEquals("1", Decimal.plain(before.snapshot.amount!!))
    assertEquals("preset:deepseek-flash", before.snapshot.ruleId)
  }

  @Test
  fun `自定义服务商与模型 - 空 id 忽略,其余登记进配置`() {
    val config = PriceRuleConfig().addProvider("my-gateway.example.com", "自建网关").addModel("my-model", "我的模型")
    assertEquals("自建网关", config.providers["my-gateway.example.com"])
    assertEquals("我的模型", config.models["my-model"])
    assertEquals(config, config.addProvider("  ", "x"))
    assertEquals(config, config.addModel("", "x"))
  }

  @Test
  fun `汇率 - 只接受正数,币种统一大写`() {
    val config = PriceRuleConfig().setFxRate("usd", BigDecimal("7.2"))
    assertEquals("7.2", Decimal.plain(config.fxRates["USD"]!!))
    // 0 与负数被忽略(留着只会让换算结果变成 0 或负数)
    assertEquals(config, config.setFxRate("USD", BigDecimal.ZERO))
    assertEquals(config, config.setFxRate("USD", BigDecimal("-1")))
  }

  // ---- 序列化往返 ----

  @Test
  fun `配置往返 - 十进制文本不经 Double,逐字段还原`() {
    val config = PriceRuleConfig()
      .addProvider("api.deepseek.com", "DeepSeek")
      .setFxRate("USD", BigDecimal("7.123456789"))
      .upsert(
        PriceRule(
          id = "u1",
          providerId = "api.deepseek.com",
          model = "deepseek-flash",
          type = PriceRuleType.TIME_OF_DAY,
          baseRate = PriceRate(BigDecimal("1"), BigDecimal("0.02"), BigDecimal("1"), BigDecimal("4")),
          periods = listOf(
            PricePeriod("peak", "高峰", setOf(1, 2, 3, 4, 5), 9 * 60, 12 * 60,
              PriceRate(BigDecimal("2"), BigDecimal("0.04"), BigDecimal("2"), BigDecimal("8")))
          ),
          timeZoneId = "Asia/Shanghai",
          verifiedOn = "2026-11-29",
        )
      )
    val restored = PriceRuleJson.decode(PriceRuleJson.encode(config))
    assertEquals(1, restored.rules.size)
    val rule = restored.rules.first()
    assertEquals("u1", rule.id)
    assertEquals(rule.baseRate.text(), restored.rules.first().baseRate.text())
    assertEquals("0.04", Decimal.plain(rule.periods.first().rate.cacheHit))
    assertEquals(setOf(1, 2, 3, 4, 5), rule.periods.first().days)
    assertEquals(9 * 60, rule.periods.first().startMinute)
    assertEquals("Asia/Shanghai", rule.timeZoneId)
    assertEquals("2026-11-29", rule.verifiedOn)
    assertEquals("7.123456789", Decimal.plain(restored.fxRates["USD"]!!))
    assertEquals("DeepSeek", restored.providers["api.deepseek.com"])
  }

  @Test
  fun `配置往返 - 极小单价不丢精度`() {
    val config = PriceRuleConfig().upsert(
      PriceRule(
        id = "tiny",
        model = "m",
        baseRate = PriceRate(BigDecimal("0.0000001"), BigDecimal("0.00000001"), BigDecimal("0.0000001"), BigDecimal("0.0000002")),
      )
    )
    val restored = PriceRuleJson.decode(PriceRuleJson.encode(config)).rules.first()
    assertEquals("0.00000001", Decimal.plain(restored.baseRate.cacheHit))
    assertEquals("0.0000002", Decimal.plain(restored.baseRate.output))
  }

  @Test
  fun `配置读取 - 坏 JSON 回到空配置,不抛也不清场`() {
    assertEquals(0, PriceRuleJson.decode("坏文本").rules.size)
    assertEquals("CNY", PriceRuleJson.decode(null).targetCurrency)
    // 一条坏规则只跳它自己,别的照读
    val partial = PriceRuleJson.decode(
      """{"rules":[{"id":"broken"},{"id":"ok","base_rate":{"input":"1","output":"2"}}],"target_currency":"USD"}"""
    )
    assertEquals(listOf("ok"), partial.rules.map { it.id })
    assertEquals("USD", partial.targetCurrency)
  }

  @Test
  fun `待更新预设 - 有新版本或用户没应用过的才会被列出来`() {
    val bundle = PricePresetBundle(presets = listOf(presetV1))
    // 未应用:待更新
    val empty = PriceRuleConfig()
    val pending = bundle.presets.filter { preset ->
      val rule = empty.ruleOf(OfficialPresets.ruleIdOf(preset))
      val diff = OfficialPresets.diff(rule, preset)
      rule == null || diff.isNewer || diff.hasChanges
    }
    assertEquals(1, pending.size)
    // 已应用同版本:不再提示
    val adopted = OfficialPresets.apply(empty, presetV1).config
    val settled = bundle.presets.filter { preset ->
      val rule = adopted.ruleOf(OfficialPresets.ruleIdOf(preset))
      val diff = OfficialPresets.diff(rule, preset)
      rule == null || diff.isNewer || diff.hasChanges
    }
    assertTrue(settled.isEmpty())
  }

  @Test
  fun `规则版本 - 每次编辑自增,便于追溯`() {
    val config = PriceRuleConfig()
    val base = PriceRule(id = "r", model = "m", baseRate = PriceRate(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE))
    val once = config.upsert(base)
    val twice = once.upsert(base)
    assertNotNull(once.ruleOf("r"))
    assertEquals(1, once.ruleOf("r")!!.version)
    assertEquals(2, twice.ruleOf("r")!!.version)
    assertEquals(1, twice.rules.size)
  }
}
