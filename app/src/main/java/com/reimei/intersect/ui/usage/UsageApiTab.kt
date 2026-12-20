package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.UsageAnalytics
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageSlice
import com.reimei.intersect.data.UsageSliceFilter
import com.reimei.intersect.data.pricing.PriceRuleStore
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.CardTitle
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageChip
import com.reimei.intersect.ui.usage.components.UsageEmptyState
import com.reimei.intersect.ui.usage.components.UsageRankEmpty
import com.reimei.intersect.ui.usage.components.UsageRankList
import com.reimei.intersect.ui.usage.components.UsageRankRow
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.modelRoleLabel
import com.reimei.intersect.ui.usage.components.rememberUsageData

/**
 * API Tab 的三层数据:服务商 → API 配置 → 模型 / 模型角色。
 *
 * 下层按上层选中的 id 过滤;没选就不查(懒加载),切回去还能用缓存。
 */
internal data class UsageApiData(
  val providerNames: Map<String, String>,
  val providers: List<UsageSlice>,
  val configs: List<UsageSlice>,
  val models: List<UsageSlice>,
  val modelRoles: List<UsageSlice>,
)

internal fun loadApiData(
  context: Context,
  range: UsageRange,
  providerKey: String?,
  apiConfigKey: String?,
): UsageApiData {
  val configFilter = providerKey?.let { UsageSliceFilter(providerId = it) }
  val modelFilter = apiConfigKey?.let { UsageSliceFilter(apiConfigId = it) }
  return UsageApiData(
    // 服务商显示名来自阶段 3 的价格规则配置;查不到就原样显示 host,不编造名字
    providerNames = runCatching { PriceRuleStore.load(context).providers }.getOrDefault(emptyMap()),
    providers = UsageAnalytics.slices(context, UsageDimensionV3.Provider, range),
    configs = if (configFilter == null) {
      emptyList()
    } else {
      UsageAnalytics.slices(context, UsageDimensionV3.ApiConfig, range, configFilter)
    },
    models = if (modelFilter == null) {
      emptyList()
    } else {
      UsageAnalytics.slices(context, UsageDimensionV3.Model, range, modelFilter)
    },
    modelRoles = if (modelFilter == null) {
      emptyList()
    } else {
      UsageAnalytics.slices(context, UsageDimensionV3.ModelRole, range, modelFilter)
    },
  )
}

/**
 * API Tab:服务商 → 该服务商下的 API 配置 → 该配置的模型分布。
 *
 * 上层永远显示,下层在原位往下展开,这样「我在哪一层」不用靠面板叠面板来记。
 */
@Composable
internal fun UsageApiTab(
  state: UsageUiState,
  cache: UsageCache,
  keyGroupName: (String) -> String,
  onProvider: (String?) -> Unit,
  onConfig: (String?) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val range = state.range
  val data = rememberUsageData(state.queryKey(UsageTab.Api), cache) {
    loadApiData(context, range, state.providerKey, state.apiConfigKey)
  }

  Column(modifier.fillMaxWidth()) {
    if (data.loading) {
      UsageEmptyState(loading = true)
      return@Column
    }
    if (data.error != null) {
      UsageEmptyState(loading = false, title = "读取失败", hint = data.error)
      return@Column
    }
    val value = data.value
    if (value == null || value.providers.isEmpty()) {
      UsageEmptyState(loading = false, title = "这段时间没有 API 调用记录")
      return@Column
    }

    UsageCard {
      CardTitle("服务商")
      Text(
        "按 API 请求的 host 统计 · 点一行看它下面的配置",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
      Spacer(Modifier.height(4.dp))
      UsageRankList(
        rows = value.providers.map { slice ->
          UsageRankRow(
            key = slice.key,
            name = providerDisplayName(slice.key, value.providerNames),
            tokens = slice.totalTokens,
            amountLines = amountsOf(slice.estimatedByCurrency),
            unestimated = slice.unestimatedRequests,
            unknownPricing = slice.unknownPricingRequests,
          )
        },
        maxValue = value.providers.maxOf { it.totalTokens },
        onClick = { key -> onProvider(if (state.providerKey == key) null else key) },
      )
    }

    val providerKey = state.providerKey
    if (providerKey != null) {
      UsageCard {
        CardTitle("API 配置") {
          UsageChip(text = "返回服务商", active = false, onClick = { onProvider(null) })
        }
        Text(
          providerDisplayName(providerKey, value.providerNames),
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        if (value.configs.isEmpty()) {
          UsageRankEmpty("这个服务商下没有可归属的 API 配置")
        } else {
          UsageRankList(
            rows = value.configs.map { slice ->
              UsageRankRow(
                key = slice.key,
                name = apiConfigName(slice.key, keyGroupName),
                tokens = slice.totalTokens,
                amountLines = amountsOf(slice.estimatedByCurrency),
                unestimated = slice.unestimatedRequests,
                unknownPricing = slice.unknownPricingRequests,
              )
            },
            maxValue = value.configs.maxOf { it.totalTokens },
            onClick = { key -> onConfig(if (state.apiConfigKey == key) null else key) },
          )
        }
      }
    }

    val apiConfigKey = state.apiConfigKey
    if (apiConfigKey != null) {
      UsageCard {
        CardTitle("模型与角色") {
          UsageChip(text = "返回配置", active = false, onClick = { onConfig(null) })
        }
        Text(
          apiConfigName(apiConfigKey, keyGroupName),
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        if (value.models.isEmpty()) {
          UsageRankEmpty("这个配置下没有已计量的模型流水")
        } else {
          UsageRankList(
            rows = value.models.map { slice ->
              UsageRankRow(
                key = slice.key,
                name = ModelNames.display(slice.key),
                tokens = slice.totalTokens,
                amountLines = amountsOf(slice.estimatedByCurrency),
                unestimated = slice.unestimatedRequests,
                unknownPricing = slice.unknownPricingRequests,
              )
            },
            maxValue = value.models.maxOf { it.totalTokens },
          )
        }
        if (value.modelRoles.size > 1) {
          Spacer(Modifier.height(8.dp))
          Text("模型角色分布", fontSize = UsageText.meta, color = AppTheme.colors.textSecondary)
          ModelRoleChips(value.modelRoles)
          Spacer(Modifier.height(6.dp))
          UsageRankList(
            rows = value.modelRoles.map { slice ->
              UsageRankRow(
                key = slice.key,
                name = modelRoleLabel(slice.key),
                tokens = slice.totalTokens,
                amountLines = amountsOf(slice.estimatedByCurrency),
              )
            },
            maxValue = value.modelRoles.maxOf { it.totalTokens },
          )
        }
      }
    }
  }
}

/** 角色分布:一排只读 chip(名称 + 占比),不参与点击。 */
@Composable
private fun ModelRoleChips(roles: List<UsageSlice>) {
  val total = roles.sumOf { it.totalTokens }
  Row(
    Modifier.fillMaxWidth().padding(top = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    roles.take(4).forEach { slice ->
      Text(
        "${modelRoleLabel(slice.key)} ${UsageFmt.percent(slice.totalTokens, total)}",
        Modifier
          .clip(RoundedCornerShape(50))
          .background(AppTheme.colors.background)
          .padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
      )
    }
  }
}

/** 服务商 id(host) → 用户配置过的显示名;没有就原样显示 host。 */
internal fun providerDisplayName(key: String, names: Map<String, String>): String {
  if (key.isBlank()) return "未知服务商"
  return names[key]?.takeIf { it.isNotBlank() } ?: key
}

/** API 配置 id → 名字;配置已被删除时原样显示 id(便于对照日志)。 */
internal fun apiConfigName(key: String, keyGroupName: (String) -> String): String {
  if (key.isBlank()) return "未知配置"
  return keyGroupName(key).ifBlank { key }
}

