package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.UsageModelRole
import com.reimei.intersect.data.UsageStatus
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PricingStatus
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 状态标签:正常 / 未估算 / 未计量 / 未知。
 *
 * 三种「没钱」的原因在界面上必须能分开读:
 * - 未估算 = 有 token,但没有价格规则能算钱;
 * - 未计量 = 连 token 都没记下来;
 * - 未知 = 历史数据没有这个信息(阶段 1/2 的流水),不去猜。
 */
internal enum class UsageStatusKind(val label: String) {
  Estimated("已估算"),
  UnestimatedNoRule("无价格规则"),
  UnestimatedConflict("规则冲突"),
  UnestimatedTimeZone("时区非法"),
  UnestimatedError("计算异常"),
  Unestimated("未估算"),
  UnmeteredMissingUsage("未返回 Usage"),
  UnmeteredRequestFailed("请求失败"),
  UnmeteredCancelled("已取消"),
  UnmeteredUnmeasurable("无法计量"),
  Unmetered("未计量"),
  Unknown("未知"),
  Success("成功"),
  Failed("失败"),
}

internal fun statusKindOf(pricingStatus: String, meteringStatus: String): UsageStatusKind = when {
  MeteringStatus.isUnmetered(meteringStatus) -> when (meteringStatus) {
    MeteringStatus.MISSING_USAGE -> UsageStatusKind.UnmeteredMissingUsage
    MeteringStatus.REQUEST_FAILED -> UsageStatusKind.UnmeteredRequestFailed
    MeteringStatus.CANCELLED -> UsageStatusKind.UnmeteredCancelled
    MeteringStatus.UNMEASURABLE -> UsageStatusKind.UnmeteredUnmeasurable
    else -> UsageStatusKind.Unmetered
  }

  pricingStatus == PricingStatus.ESTIMATED -> UsageStatusKind.Estimated
  pricingStatus == PricingStatus.UNESTIMATED_NO_RULE -> UsageStatusKind.UnestimatedNoRule
  pricingStatus == PricingStatus.UNESTIMATED_CONFLICT -> UsageStatusKind.UnestimatedConflict
  pricingStatus == PricingStatus.UNESTIMATED_INVALID_TIMEZONE -> UsageStatusKind.UnestimatedTimeZone
  pricingStatus == PricingStatus.UNESTIMATED_ERROR -> UsageStatusKind.UnestimatedError
  PricingStatus.isUnestimated(pricingStatus) -> UsageStatusKind.Unestimated
  else -> UsageStatusKind.Unknown
}

/** 计价状态 → 给人看的一句话(设置面板的「为什么不是每笔都有钱」用)。 */
internal fun pricingStatusLabel(status: String): String = when (status) {
  PricingStatus.ESTIMATED -> "已估算"
  PricingStatus.UNESTIMATED_NO_RULE -> "无匹配价格规则"
  PricingStatus.UNESTIMATED_CONFLICT -> "规则冲突"
  PricingStatus.UNESTIMATED_INVALID_TIMEZONE -> "时区非法"
  PricingStatus.UNESTIMATED_ERROR -> "计算异常"
  PricingStatus.UNKNOWN -> "历史数据无价格信息"
  else -> status.ifBlank { "未知" }
}

/** 计量状态 → 给人看的一句话。 */
internal fun meteringStatusLabel(status: String): String = when (status) {
  MeteringStatus.RECORDED -> "已计量"
  MeteringStatus.MISSING_USAGE -> "服务商未返回 Usage"
  MeteringStatus.REQUEST_FAILED -> "请求失败"
  MeteringStatus.CANCELLED -> "已取消"
  MeteringStatus.UNMEASURABLE -> "无法计量"
  MeteringStatus.UNKNOWN -> "未知"
  else -> status.ifBlank { "未知" }
}

/** 请求结果 → 给人看的一句话。 */
internal fun requestStatusLabel(status: String): String = when (status) {
  UsageStatus.SUCCESS -> "成功"
  UsageStatus.ERROR -> "失败"
  UsageStatus.UNKNOWN -> "未知"
  else -> status.ifBlank { "未知" }
}

/** 模型角色 → 给人看的一句话。 */
internal fun modelRoleLabel(role: String): String = when (role) {
  UsageModelRole.CHAT -> "主模型"
  UsageModelRole.MEMORY -> "记忆"
  UsageModelRole.MEMORY_REPAIR -> "修复"
  UsageModelRole.DEV_CONSOLE -> "控制台"
  UsageModelRole.PRE_MODEL -> "前置模型"
  UsageModelRole.DIAGNOSTIC -> "诊断"
  UsageModelRole.UNKNOWN -> "未知"
  else -> role.ifBlank { "未知" }
}

/** 一枚状态小胶囊。已估算用弱色(它是常态),其余用主色 / 危险色区分。 */
@Composable
internal fun UsageStatusChip(kind: UsageStatusKind) {
  val (bg, fg) = when (kind) {
    UsageStatusKind.Estimated, UsageStatusKind.Success ->
      AppTheme.colors.background to AppTheme.colors.textSecondary

    UsageStatusKind.Unknown ->
      AppTheme.colors.background to AppTheme.colors.textSecondary

    UsageStatusKind.UnmeteredRequestFailed, UsageStatusKind.Failed ->
      AppTheme.colors.systemBubble to AppTheme.colors.badge

    else ->
      AppTheme.colors.systemBubble to AppTheme.colors.systemText
  }
  Text(
    kind.label,
    Modifier
      .clip(RoundedCornerShape(50))
      .background(bg)
      .padding(horizontal = 7.dp, vertical = 2.dp),
    fontSize = 9.sp,
    color = fg,
    maxLines = 1,
  )
}
