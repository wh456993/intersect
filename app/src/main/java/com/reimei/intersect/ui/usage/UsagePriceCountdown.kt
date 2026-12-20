package com.reimei.intersect.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.pricing.PriceCountdowns
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.UsageText

/**
 * P0 —— Token 统计页顶部的**调价倒计时**横幅。
 *
 * 只在新价格即将生效时出现:已启用、还没到生效时刻、且距现在不足 2 天(见 [PriceCountdowns])。
 * 倒计时精确到小时(向上取整),生效时刻按规则自己的时区显示成 `yyyy-MM-dd HH:mm` ——
 * 与价格规则页同一套时间口径,不在这里悄悄换成设备时区。
 *
 * 同一时刻只提示最近的一条:横幅是「提醒」,不是规则列表。
 */
@Composable
internal fun UsagePriceCountdownBanner(config: PriceRuleConfig, nowMs: Long) {
  val soonest = PriceCountdowns.soonest(config, nowMs) ?: return
  Text(
    "新价格即将生效:距生效还剩 ${soonest.hoursLeft} 小时(${soonest.effectiveLabel()} 生效)",
    Modifier
      .fillMaxWidth()
      .background(AppTheme.colors.systemBubble)
      .padding(horizontal = 14.dp, vertical = 6.dp),
    fontSize = UsageText.tiny,
    color = AppTheme.colors.systemText,
  )
}
