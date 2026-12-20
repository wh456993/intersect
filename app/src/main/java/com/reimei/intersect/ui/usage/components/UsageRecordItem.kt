package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.UnmeteredEvent
import com.reimei.intersect.data.UsageRecord
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PricingStatus
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 明细页的一条**已计量**流水。
 *
 * 金额永远带原币种;算不出钱时显示状态标签与「未估算」,不显示 `0.00` ——
 * 「没算出来」和「花了 0 元」是两件事(决策 2 / 决策 5)。
 */
@Composable
internal fun UsageMeteredRecordItem(
  record: UsageRecord,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)? = null,
) {
  val kind = statusKindOf(record.pricingStatus, record.meteringStatus)
  Column(
    modifier
      .fillMaxWidth()
      .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
      .padding(vertical = 9.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        ModelNames.display(record.model),
        Modifier.weight(1f),
        fontSize = UsageText.body,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.width(6.dp))
      Text(
        amountTextOf(record),
        fontSize = UsageText.body,
        color = if (record.pricingStatus == PricingStatus.ESTIMATED) {
          AppTheme.colors.textPrimary
        } else {
          AppTheme.colors.textSecondary
        },
        maxLines = 1,
      )
    }
    Spacer(Modifier.height(3.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        usageTimeText(record.timestamp),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
      )
      Spacer(Modifier.width(6.dp))
      if (kind != UsageStatusKind.Estimated) UsageStatusChip(kind)
    }
    Spacer(Modifier.height(3.dp))
    Text(
      tokenLineOf(record),
      fontSize = UsageText.tiny,
      color = AppTheme.colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    val facts = recordFacts(record)
    if (facts.isNotEmpty()) {
      Spacer(Modifier.height(2.dp))
      Text(
        facts.joinToString(" · "),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/**
 * 明细页的一条**未计量**事件。
 *
 * 它与流水长得刻意不一样:没有 token 行、没有金额,只有状态与原因。
 * 把它塞进正常流水列表就等于把「没测到」说成「测得 0」(决策 4)。
 */
@Composable
internal fun UsageUnmeteredRecordItem(
  event: UnmeteredEvent,
  modifier: Modifier = Modifier,
) {
  Column(modifier.fillMaxWidth().padding(vertical = 9.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        ModelNames.display(event.model.ifBlank { "未知模型" }),
        Modifier.weight(1f),
        fontSize = UsageText.body,
        color = AppTheme.colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.width(6.dp))
      UsageStatusChip(unmeteredKindOf(event.status))
    }
    Spacer(Modifier.height(3.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        usageTimeText(event.timestamp),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
      )
      Spacer(Modifier.width(6.dp))
      Text(
        "无 Token 数据",
        Modifier
          .clip(RoundedCornerShape(50))
          .background(AppTheme.colors.background)
          .padding(horizontal = 6.dp, vertical = 1.dp),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
      )
      if (event.requestStatus.isNotBlank()) {
        Spacer(Modifier.width(6.dp))
        Text(
          requestStatusLabel(event.requestStatus),
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
          maxLines = 1,
        )
      }
    }
    if (event.reason.isNotBlank()) {
      Spacer(Modifier.height(2.dp))
      Text(
        event.reason,
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** 未计量事件的状态 → 标签(缺省状态不猜,统一落「未计量」)。 */
internal fun unmeteredKindOf(status: String): UsageStatusKind = when (status) {
  MeteringStatus.MISSING_USAGE -> UsageStatusKind.UnmeteredMissingUsage
  MeteringStatus.REQUEST_FAILED -> UsageStatusKind.UnmeteredRequestFailed
  MeteringStatus.CANCELLED -> UsageStatusKind.UnmeteredCancelled
  MeteringStatus.UNMEASURABLE -> UsageStatusKind.UnmeteredUnmeasurable
  else -> UsageStatusKind.Unmetered
}

/** 已计量流水的一行金额文本:已估算给原币种金额,否则给「未估算」。 */
internal fun amountTextOf(record: UsageRecord): String {
  if (record.pricingStatus != PricingStatus.ESTIMATED) return "未估算"
  val amount = parseAmount(record.amountText) ?: return "未估算"
  return UsageFmt.money(amount, record.currency)
}

private fun parseAmount(text: String): BigDecimal? =
  if (text.isBlank()) null else Decimal.parse(text)

/** Token 行:输入(含缓存)/ 输出 / 缓存写入 / 推理,为 0 的项不出现。 */
internal fun tokenLineOf(record: UsageRecord): String = buildList {
  add("输入 ${UsageFmt.tokens(record.promptTokens.toLong())}")
  if (record.cachedTokens > 0) add("缓存命中 ${UsageFmt.tokens(record.cachedTokens.toLong())}")
  add("输出 ${UsageFmt.tokens(record.completionTokens.toLong())}")
  if (record.cacheWriteTokens > 0) add("缓存写入 ${UsageFmt.tokens(record.cacheWriteTokens.toLong())}")
  if (record.reasoningTokens > 0) add("推理 ${UsageFmt.tokens(record.reasoningTokens.toLong())}")
}.joinToString(" · ")

/** 附加事实:延迟 / 流式 / 请求结果 / 规则与时段。缺失的不编造。 */
internal fun recordFacts(record: UsageRecord): List<String> = buildList {
  val latency = record.latencyMs
  if (latency != null && latency > 0) add("${latency}ms")
  if (record.isStream) add("流式")
  if (record.status.isNotBlank()) add(requestStatusLabel(record.status))
  if (record.modelRole.isNotBlank()) add(modelRoleLabel(record.modelRole))
  if (record.pricePeriodLabel.isNotBlank()) add(record.pricePeriodLabel)
  if (record.pricingStatus != PricingStatus.ESTIMATED && record.pricingStatus.isNotBlank()) {
    add(pricingStatusLabel(record.pricingStatus))
  }
}

/** 明细里的时间:`MM-dd HH:mm`,不是今年的带上年份。 */
internal fun usageTimeText(epochMillis: Long): String {
  if (epochMillis <= 0L) return "—"
  val full = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMillis))
  val thisYear = SimpleDateFormat("yyyy", Locale.US).format(Date(System.currentTimeMillis()))
  return if (full.startsWith(thisYear)) full.removePrefix("$thisYear-") else full
}

