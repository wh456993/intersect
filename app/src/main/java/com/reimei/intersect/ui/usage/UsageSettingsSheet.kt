package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageCoverage
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.StoredRecompute
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.RowDivider
import com.reimei.intersect.ui.usage.components.SettingsRow
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageKeyValue
import com.reimei.intersect.ui.usage.components.UsageSheetShell
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.meteringStatusLabel
import com.reimei.intersect.ui.usage.components.pricingStatusLabel
import com.reimei.intersect.ui.usage.components.rememberUsageData
import java.math.BigDecimal

/** 设置面板要的两块数据:覆盖情况 + 已落库的重算结果(都只读)。 */
internal data class UsageSettingsData(
  val coverage: UsageCoverage,
  val recomputed: StoredRecompute,
)

internal fun loadSettingsData(context: Context, range: UsageRange): UsageSettingsData = UsageSettingsData(
  coverage = UsageAnalytics.coverage(context, range),
  recomputed = UsageAnalytics.recomputed(context, range),
)

/**
 * 设置面板(右上角 ⚙)。
 *
 * 里面放的是「口径说明 + 数据完整率 + 重算结果 + 两个旧入口」:
 * - 导出 JSON:保留原功能与结构;
 * - 单价(旧口径兼容):保留,仍写 v1 兼容列;
 * - 价格配置(阶段 4-B):P4-A 传 null ⇒ 连按钮都不渲染,不出现假入口。
 */
@Composable
internal fun UsageSettingsSheet(
  state: UsageUiState,
  cache: UsageCache,
  exporting: Boolean,
  onDismiss: () -> Unit,
  onExport: () -> Unit,
  onOpenLegacyPrice: () -> Unit,
  onOpenPrice: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Overview, "settings"), cache) {
    loadSettingsData(context, range)
  }
  UsageSheetShell(
    title = "统计设置",
    subtitle = "统计范围:${range.label}",
    onDismiss = onDismiss,
  ) {
    Column(Modifier.fillMaxWidth().height(420.dp).verticalScroll(rememberScrollState())) {
      if (state.notice != null) {
        Text(state.notice, fontSize = UsageText.meta, color = AppTheme.colors.iconCurrent)
        Spacer(Modifier.height(6.dp))
      }

      Text("金额口径", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
      Text(
        "· 金额按原始币种分行显示,不同币种不相加,不做汇率换算。\n" +
          "· 未估算的请求没有金额,不显示 0.00(它们不是花了 0 元)。\n" +
          "· 历史流水缺少币种时显示「未知」,不冒充任何一种货币。\n" +
          "· 原始结算结果与「按现价重算」并存,重算不覆盖原始结算。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textPrimary,
      )

      if (data.loading) {
        Spacer(Modifier.height(10.dp))
        Text("正在统计...", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      } else if (data.error != null) {
        Spacer(Modifier.height(10.dp))
        Text("读取失败:${data.error}", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      } else {
        data.value?.let { value ->
          Spacer(Modifier.height(10.dp))
          RowDivider()
          CoverageBlock(value.coverage)
          Spacer(Modifier.height(10.dp))
          RowDivider()
          RecomputeBlock(value.recomputed)
        }
      }

      Spacer(Modifier.height(10.dp))
      RowDivider()
      SettingsRow(
        title = "导出 JSON",
        value = if (exporting) "保存中" else "保存到本机",
        hint = "含当前范围",
        onClick = onExport,
      )
      RowDivider()
      SettingsRow(
        title = "单价(旧口径兼容)",
        value = "每百万 token · 汇率",
        onClick = onOpenLegacyPrice,
      )
      if (onOpenPrice != null) {
        RowDivider()
        // 阶段 4-B 的价格配置入口:P4-A 没有实现时整行都不出现
        SettingsRow(title = "价格规则与预设", value = "官方预设 · 我的规则", onClick = onOpenPrice)
      }
      RowDivider()
      Spacer(Modifier.height(8.dp))
      Text(
        "统计只读本地流水与心跳表;改这里的任何设置都不会删改原始记录。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
  }
}

/** 完整率:为什么不是每笔都有钱 —— 逐状态计数,不用一个笼统百分比代替。 */
@Composable
private fun CoverageBlock(coverage: UsageCoverage) {
  UsageCard {
    CardTitle("数据完整率")
    Spacer(Modifier.height(6.dp))
    UsageKeyValue("请求总数", coverage.requests.toString())
    UsageKeyValue("已估算", coverage.estimatedRequests.toString())
    UsageKeyValue("覆盖率", UsageFmt.percent(coverage.estimatedRatio))
    if (coverage.unestimatedByStatus.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      Text("未估算(有 token,没价格)", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      coverage.unestimatedByStatus.entries.sortedBy { it.key }.forEach { (status, count) ->
        UsageKeyValue(pricingStatusLabel(status), "$count 条")
      }
    }
    if (coverage.unmeteredByStatus.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      Text("未计量(连 token 都没有)", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary)
      coverage.unmeteredByStatus.entries.sortedBy { it.key }.forEach { (status, count) ->
        UsageKeyValue(meteringStatusLabel(status), "$count 条")
      }
    }
  }
}

/**
 * 已落库的重算结果(只读)。
 *
 * 跨币种不加总:只有一种币种时才并排列出「原始合计 / 重算合计」,多币种时只按币种分行,
 * 因为「把美元和人民币加在一起」得到的那个数没有任何意义(决策 2)。
 */
@Composable
private fun RecomputeBlock(recomputed: StoredRecompute) {
  UsageCard {
    CardTitle("历史重算结果") { Text("只读", fontSize = UsageText.tiny, color = AppTheme.colors.textSecondary) }
    Spacer(Modifier.height(6.dp))
    if (!recomputed.hasResult) {
      Text("还没有重算过历史流水", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
      Text(
        "重算入口在阶段 4-B 的价格配置页提供",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      return@UsageCard
    }
    UsageKeyValue("已重算", "${recomputed.recomputedRows} 条")
    val currencies = recomputed.byCurrency.keys.sorted()
    run {
      Text(
        "重算金额按币种分行;原始金额和币种无法可靠匹配,不显示差额",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      currencies.forEach { currency ->
        UsageKeyValue(currency, UsageFmt.money(recomputed.byCurrency[currency] ?: BigDecimal.ZERO, currency))
      }
    }
    Text(
      "重算只写 recomputed_* 列,原始结算结果不变",
      fontSize = UsageText.tiny,
      color = AppTheme.colors.textSecondary,
    )
  }
}

private fun deltaText(delta: BigDecimal, currency: String): String {
  val sign = if (delta.signum() >= 0) "+" else "-"
  return sign + UsageFmt.money(delta.abs(), currency)
}
