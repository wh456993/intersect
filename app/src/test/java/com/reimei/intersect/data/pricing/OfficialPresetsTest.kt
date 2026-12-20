package com.reimei.intersect.data.pricing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 官方价格预设(本地资源 `assets/price_presets.json`)的单元测试。
 *
 * 这一组测试的作用不止是「解析器没写坏」:它还**守着价格的出处**——每份预设必须带
 * 官方来源链接和核实日期,否则它就不配进入这个文件(编一个价,历史账就是假的)。
 *
 * 单测的工作目录是模块目录(`app/`),所以这里直接读源文件而不是 Android 的 AssetManager:
 * 资源文件的内容与打包进 APK 的是同一份。
 */
class OfficialPresetsTest {

  private val asset = File("src/main/assets/price_presets.json")

  private val bundle: PricePresetBundle by lazy {
    assertTrue("官方预设资源文件不存在:${asset.absolutePath}", asset.exists())
    OfficialPresets.parse(asset.readText(Charsets.UTF_8))
  }

  @Test
  fun `资源文件能解析出预设包`() {
    assertEquals(OfficialPresets.SCHEMA, bundle.schema)
    assertTrue(bundle.version >= 1)
    assertTrue(bundle.updatedAt.isNotBlank())
    assertTrue(bundle.presets.isNotEmpty())
  }

  @Test
  fun `每份预设都带来源链接与核实日期`() {
    bundle.presets.forEach { preset ->
      assertTrue("${preset.id} 缺少官方来源链接", preset.sourceUrl.startsWith("https://"))
      assertTrue("${preset.id} 缺少价格核实日期", preset.verifiedOn.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
      assertTrue("${preset.id} 缺少服务商标识", preset.providerId.isNotBlank())
      assertTrue("${preset.id} 缺少模型名", preset.model.isNotBlank())
      // 单价必须非负:负数只可能是写错了
      listOf(preset.baseRate).plus(preset.periods.map { it.rate }).forEach { rate ->
        assertFalse(rate.input.signum() < 0)
        assertFalse(rate.cacheHit.signum() < 0)
        assertFalse(rate.cacheMiss.signum() < 0)
        assertFalse(rate.output.signum() < 0)
        assertTrue(rate.unitTokens > 0)
      }
    }
  }

  @Test
  fun `DeepSeek 预设 - 峰谷结构完整,时区是北京时间`() {
    val flash = bundle.presetOf("deepseek-flash")
    assertNotNull(flash)
    assertEquals("DeepSeek", flash!!.providerName)
    assertEquals(PriceRuleType.TIME_OF_DAY, flash.type)
    assertEquals("Asia/Shanghai", flash.timeZoneId)
    assertEquals("CNY", flash.currency)
    assertEquals(DEFAULT_UNIT_TOKENS, flash.unitTokens)
    assertEquals(2, flash.periods.size)
    // 空闲档 = 默认档(其余时段全走它)
    assertEquals("1", Decimal.plain(flash.baseRate.cacheMiss))
    assertEquals("0.02", Decimal.plain(flash.baseRate.cacheHit))
    assertEquals("4", Decimal.plain(flash.baseRate.output))
    // 高峰档:周一至周五 09:00-12:00 / 14:00-18:00
    val morning = flash.periods.first { it.id == "peak-morning" }
    assertEquals(9 * 60, morning.startMinute)
    assertEquals(12 * 60, morning.endMinute)
    assertEquals(setOf(1, 2, 3, 4, 5), morning.days)
    assertEquals("2", Decimal.plain(morning.rate.cacheMiss))
    assertEquals("0.04", Decimal.plain(morning.rate.cacheHit))
    assertEquals("8", Decimal.plain(morning.rate.output))
  }

  @Test
  fun `DeepSeek 预设 - 预设转成规则后能直接参与计价`() {
    val preset = bundle.presetOf("deepseek-v4-pro")!!
    val rule = OfficialPresets.toRule(preset)
    assertEquals("preset:deepseek-v4-pro", rule.id)
    assertEquals(rule.id, OfficialPresets.ruleIdOf(preset))
    assertEquals(PriceRuleSource.OFFICIAL_ADOPTED, rule.source)
    assertEquals(preset.verifiedOn, rule.verifiedOn)
    assertEquals(preset.version, rule.adoptedPresetVersion)
    assertFalse(rule.userModified)
    // 规则本身要通得过校验(时段不重叠、时区合法、单价非负)
    assertTrue(PriceRuleValidator.issues(listOf(rule)).toString(), PriceRuleValidator.issues(listOf(rule)).isEmpty())
  }

  @Test
  fun `重复复制不会覆盖已编辑规则且显式 id 冲突也安全`() {
    val preset = bundle.presets.first()
    val first = OfficialPresets.copyToUser(PriceRuleConfig(), preset, now = 1)
    val edited = first.rules.single().copy(note = "用户编辑")
    val config = first.copy(rules = listOf(edited))
    val second = OfficialPresets.copyToUser(config, preset, now = 2)
    assertEquals(edited, second.ruleOf(edited.id))
    assertEquals(2, second.rules.size)
    val third = OfficialPresets.copyToUser(second, preset, now = 3, ruleId = edited.id)
    assertEquals(edited, third.ruleOf(edited.id))
    assertEquals(3, third.rules.map { it.id }.toSet().size)
    assertTrue(third.rules.none { it.enabled })
    val adopted = OfficialPresets.apply(PriceRuleConfig(), preset).config
    val withCopy = OfficialPresets.copyToUser(adopted, preset)
    assertEquals(1, withCopy.rules.count { it.enabled })
  }

  @Test
  fun `复制默认停用且不会改变已应用的官方规则`() {
    val preset = bundle.presets.first()
    val adopted = OfficialPresets.apply(PriceRuleConfig(), preset, now = 10).config
    val copied = OfficialPresets.copyToUser(adopted, preset, now = 20)
    val official = adopted.ruleOf(OfficialPresets.ruleIdOf(preset))!!
    val user = copied.ruleOf("user:${preset.id}")!!

    assertEquals(official, copied.ruleOf(official.id))
    assertFalse(user.enabled)
    assertEquals(PriceRuleSource.USER, user.source)
    assertEquals(preset.baseRate, user.baseRate)
    assertEquals(adopted.adoptedPresets, copied.adoptedPresets)
  }

  @Test
  fun `官方更新不覆盖用户编辑的已应用规则`() {
    val preset = bundle.presets.first()
    val adopted = OfficialPresets.apply(PriceRuleConfig(), preset, now = 10).config
    val edited = adopted.rules.single().copy(userModified = true, note = "我的价格", enabled = false)
    val config = adopted.copy(rules = listOf(edited))
    val update = OfficialPresets.apply(config, preset.copy(version = preset.version + 1), now = 20)

    assertEquals(PresetApplyResult.SKIPPED_USER_MODIFIED, update.result)
    assertEquals(config, update.config)
  }

  @Test
  fun `同版本计价字段变化仍会更新`() {
    val preset = bundle.presets.first()
    val adopted = OfficialPresets.apply(PriceRuleConfig(), preset).config
    val changed = preset.copy(baseRate = preset.baseRate.copy(input = preset.baseRate.input.add(java.math.BigDecimal.ONE)))
    assertTrue(OfficialPresets.diff(adopted.rules.single(), changed).hasChanges)
    assertEquals(PresetApplyResult.UPDATED, OfficialPresets.apply(adopted, changed).result)
    assertTrue(OfficialPresets.diff(adopted.rules.single(), preset.copy(effectiveFromDate = "2030-01-01")).hasChanges)
    assertTrue(OfficialPresets.diff(adopted.rules.single(), preset.copy(providerId = "other")).hasChanges)
  }

  @Test
  fun `坏资源文件 - 返回空包,不抛也不编造价格`() {
    assertEquals(0, OfficialPresets.parse("").presets.size)
    assertEquals(0, OfficialPresets.parse("{}").presets.size)
    assertEquals(0, OfficialPresets.parse("这不是 JSON").presets.size)
    // 缺少 base_rate 的条目整条跳过,其余仍然可用
    val partial = OfficialPresets.parse(
      """{"presets":[{"id":"x","model":"m"},{"id":"y","model":"m","base_rate":{"input":"1","output":"2"}}]}"""
    )
    assertEquals(listOf("y"), partial.presets.map { it.id })
  }

  @Test
  fun `节假日不内置 - 预设里没有节假日窗口时不会自己推断`() {
    bundle.presets.forEach { preset ->
      assertTrue(
        "${preset.id} 不应内置节假日价格(没有权威节假日数据时不得推断)",
        preset.holidays.isEmpty()
      )
    }
  }
}
