package com.reimei.intersect.data.pricing

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 —— 调价倒计时与调价记录(纯 Kotlin 部分,不碰 Context)。
 *
 * 钉住三件事:
 * - 倒计时只在「提前 2 天」窗口内出现,小时数向上取整(精确到小时);
 * - 已生效 / 已停用的规则不进倒计时;
 * - 新价按规则时区在生效日期当天 00:00 生效(生效前一毫秒不算,生效时刻当秒就算)。
 */
class PriceCountdownTest {

  private fun rule(
    id: String,
    from: Long?,
    enabled: Boolean = true,
    rate: String = "2",
  ): PriceRule = PriceRule(
    id = id,
    baseRate = PriceRate.flat(BigDecimal(rate), BigDecimal("8")),
    effectiveFrom = from,
    enabled = enabled,
  )

  @Test
  fun `提前两天内才提醒_还剩几小时向上取整`() {
    val now = 1_000_000_000_000L
    // 超过 2 天:不提醒
    assertNull(PriceCountdowns.soonest(PriceRuleConfig(rules = listOf(rule("far", now + PriceCountdowns.LEAD_MILLIS + 1))), now))
    // 还剩 3 小时零 1 毫秒 → 向上取整成 4 小时
    val soon = PriceRuleConfig(rules = listOf(rule("near", now + 3L * 60 * 60 * 1000 + 1)))
    val countdown = PriceCountdowns.soonest(soon, now)!!
    assertEquals("near", countdown.ruleId)
    assertEquals(4, countdown.hoursLeft)
  }

  @Test
  fun `已生效或已停用的规则不进倒计时`() {
    val now = 1_000_000_000_000L
    val config = PriceRuleConfig(
      rules = listOf(
        rule("past", now - 1),
        rule("off", now + 60_000L, enabled = false),
      )
    )
    assertTrue(PriceCountdowns.upcoming(config, now).isEmpty())
  }

  @Test
  fun `新价在规则时区的生效日期零点生效`() {
    val from = PricingClockAt.startOfDay("2026-12-21", DEFAULT_ZONE_ID)!!
    val newRule = rule("new", from)
    // 生效前一毫秒:还不生效
    assertEquals(false, newRule.isEffectiveAt(from - 1))
    // 生效时刻当秒:生效
    assertEquals(true, newRule.isEffectiveAt(from))
    // 生效时刻在当地是 2026-12-21 00:00
    val local = PricingClockAt.of(from, DEFAULT_ZONE_ID)!!
    assertEquals("2026-12-21", local.date)
    assertEquals(0, local.minuteOfDay)
  }

  @Test
  fun `调价记录能往返编解码`() {
    val record = PriceChangeRecord(
      at = 1_700_000_000_000L,
      ruleId = "user:deepseek",
      scope = "DeepSeek / 任意配置 / deepseek-chat / 任意角色",
      changes = listOf("默认档 输入 CNY 2 → CNY 3"),
      effectiveFrom = 1_700_100_000_000L,
      effectiveTo = null,
      timeZoneId = DEFAULT_ZONE_ID,
    )
    val decoded = PriceChangeLog.decode(PriceChangeLog.encode(listOf(record)))
    assertEquals(listOf(record), decoded)
    // 坏文本不抛,读成空表
    assertTrue(PriceChangeLog.decode("not json").isEmpty())
    assertTrue(PriceChangeLog.decode(null).isEmpty())
  }
}
