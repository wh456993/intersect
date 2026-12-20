package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.R
import com.reimei.intersect.data.ExportAccess
import com.reimei.intersect.data.PriceConfigStore
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.data.pricing.PriceRuleStore
import com.reimei.intersect.data.UsageDimensionV3
import com.reimei.intersect.data.UsageExport
import com.reimei.intersect.data.UsageExportFiles
import com.reimei.intersect.data.UsageFilter
import com.reimei.intersect.data.UsagePeriod
import com.reimei.intersect.data.UsageQueries
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.ExportOutcome
import com.reimei.intersect.ui.usage.UsageApiTab
import com.reimei.intersect.ui.usage.UsageCache
import com.reimei.intersect.ui.usage.UsageCharacterTab
import com.reimei.intersect.ui.usage.UsageDetailSegment
import com.reimei.intersect.ui.usage.UsageDetailTab
import com.reimei.intersect.ui.usage.UsageExportDialog
import com.reimei.intersect.ui.usage.UsageLegacyPriceSheet
import com.reimei.intersect.ui.usage.UsageOverviewTab
import com.reimei.intersect.ui.usage.UsagePriceCountdownBanner
import com.reimei.intersect.ui.usage.UsagePriceHost
import com.reimei.intersect.ui.usage.UsageRankDimension
import com.reimei.intersect.ui.usage.UsageRankMode
import com.reimei.intersect.ui.usage.UsageRoute
import com.reimei.intersect.ui.usage.UsageSettingsSheet
import com.reimei.intersect.ui.usage.UsageTab
import com.reimei.intersect.ui.usage.UsageTrendMetric
import com.reimei.intersect.ui.usage.UsageTrendTab
import com.reimei.intersect.ui.usage.UsageUiState
import com.reimei.intersect.ui.usage.UsageValueSort
import com.reimei.intersect.ui.usage.components.UsageRangeSheet
import com.reimei.intersect.ui.usage.components.UsageTabBar
import com.reimei.intersect.ui.usage.components.UsageText
import com.reimei.intersect.ui.usage.components.UsageTimeFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「消费统计」页:五个页签的统一容器。
 *
 * 这里只做四件事 —— 顶部标题与设置入口、页签行、时间范围行、把状态分发给当前 Tab。
 * 业务查询与界面结构都在 `ui/usage/` 下各自的文件里,不再堆在一个 1791 行的文件里。
 *
 * 三条口径(阶段 4 决策):
 * - 金额按**原币种**分行显示,不同币种不相加、不做汇率换算;
 * - 未估算(有 token 没价格)与未计量(连 token 都没有)严格分开;
 * - 新页面不读旧版折算后的 `cost: Double`;只有「导出 JSON」这条旧链路还用它。
 */
@Composable
fun UsagePage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
  keyGroupName: (String) -> String = { it },
  windowName: (String) -> String = { it },
  /** 角色卡 id → 名字。默认沿用联系人解析器(ShellPage 传的 windowName 就是这个)。 */
  characterName: (String) -> String = windowName,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val cache = remember { UsageCache() }
  var state by remember { mutableStateOf(UsageUiState()) }
  var route by remember { mutableStateOf(UsageRoute.Tabs) }
  var rangeSheet by remember { mutableStateOf(false) }
  var legacyPriceSheet by remember { mutableStateOf(false) }
  var priceConfig by remember { mutableStateOf(PriceConfigStore.load(context)) }
  // P0 —— 价格规则配置与当前时刻(顶部调价倒计时用;每 60 秒推进一次时刻)
  val priceRuleConfig = remember(state.refresh) { PriceRuleStore.load(context) }
  var clockMs by remember { mutableStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(60_000L)
      clockMs = System.currentTimeMillis()
    }
  }
  var exporting by remember { mutableStateOf(false) }
  var exportOutcome by remember { mutableStateOf<ExportOutcome?>(null) }

  fun update(block: (UsageUiState) -> UsageUiState) {
    state = block(state)
  }

  // 换区间 / 写过数据之后,旧缓存没有意义:直接丢,不要让它慢慢长大
  LaunchedEffect(state.range, state.refresh) { cache.clear() }

  BackHandler {
    if (route != UsageRoute.Tabs) route = UsageRoute.Tabs else onBack()
  }

  // 提示条 2.4 秒后自己消失:它是「刚才发生了什么」,不是需要手动关闭的弹窗
  state.notice?.let { notice ->
    LaunchedEffect(notice) {
      delay(UsageText.NOTICE_MILLIS)
      update { it.copy(notice = null) }
    }
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    UsageHeader(
      title = "消费统计",
      onBack = onBack,
      onSettings = { route = UsageRoute.Settings },
    )
    state.notice?.let { notice ->
      Text(
        notice,
        Modifier
          .fillMaxWidth()
          .background(AppTheme.colors.systemBubble)
          .padding(horizontal = 14.dp, vertical = 6.dp),
        fontSize = UsageText.tiny,
        color = AppTheme.colors.systemText,
      )
    }
    // P0 —— 调价倒计时:新价即将生效时在顶部提示(提前 2 天,精确到小时)
    UsagePriceCountdownBanner(config = priceRuleConfig, nowMs = clockMs)
    if (route == UsageRoute.Tabs) {
      UsageTimeFilter(
        range = state.range,
        onPick = { range -> update { it.copy(range = range, detailPages = 1) } },
        onMore = { rangeSheet = true },
      )
    }

    LazyColumn(
      Modifier
        .weight(1f),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
      item(key = "content") {
        Column(Modifier.fillMaxWidth()) {
          when (route) {
            UsageRoute.Tabs -> TabsContent(
              state = state,
              cache = cache,
              keyGroupName = keyGroupName,
              characterName = characterName,
              onUpdate = ::update,
              onPickProvider = { key -> update { it.copy(providerKey = key, apiConfigKey = null) } },
              onPickConfig = { key -> update { it.copy(apiConfigKey = key) } },
            )

            // 设置面板是底部面板(不是独立路由页):返回键由 BackHandler 先收回 Tabs
            UsageRoute.Settings -> Unit
            // 价格配置页(P4-B):官方预设 / 我的规则 / 历史结算,内容在 LazyColumn 的 item 里
            UsageRoute.Price -> UsagePriceHost(
              range = state.range,
              onNotice = { message -> update { it.copy(notice = message) } },
              onChanged = { update { it.copy(refresh = it.refresh + 1) } },
            )
          }
        }
      }
    }
    if (route == UsageRoute.Tabs) {
      Box(Modifier.navigationBarsPadding()) {
        UsageTabBar(current = state.tab, onPick = { tab -> update { it.copy(tab = tab) } })
      }
    }
  }

  if (rangeSheet) {
    UsageRangeSheet(
      current = state.range,
      onPick = {
        rangeSheet = false
        update { s -> s.copy(range = it, detailPages = 1) }
      },
      onDismiss = { rangeSheet = false },
    )
  }

  if (route == UsageRoute.Settings) {
    UsageSettingsSheet(
      state = state,
      cache = cache,
      exporting = exporting,
      onDismiss = { route = UsageRoute.Tabs },
      onExport = {
        if (exporting) return@UsageSettingsSheet
        // 附录 B / 统一导出授权门:默认保存位置导出前先拿到「所有文件访问权限」
        if (!ExportAccess.requireAllFiles(context)) {
          exportOutcome = ExportOutcome(path = null, error = ExportAccess.DENY_BODY)
          return@UsageSettingsSheet
        }
        exporting = true
        scope.launch {
          exportOutcome = runCatching {
            withContext(Dispatchers.IO) {
              // 导出仍走旧快照:结构不变,是唯一还读 cost: Double 的链路
              val snapshot = UsageQueries.load(
                context,
                UsageFilter(dimension = com.reimei.intersect.data.UsageDimension.All, value = null, range = state.range),
              )
              val json = UsageExport.build(
                snapshot = snapshot,
                period = UsagePeriod.Total,
                priceConfig = priceConfig,
                appVersion = UsageExportFiles.appVersion(context),
                keyGroupLabel = keyGroupName,
                windowLabel = windowName,
              )
              UsageExportFiles.save(context, json)
            }
          }.fold(
            onSuccess = { file -> ExportOutcome(path = file.absolutePath, bytes = file.length()) },
            onFailure = { error -> ExportOutcome(path = null, error = error.message ?: "保存失败") },
          )
          exporting = false
        }
      },
      onOpenLegacyPrice = {
        route = UsageRoute.Tabs
        legacyPriceSheet = true
      },
      // P4-B:价格配置入口接上独立路由页(设置面板里那一行从此可见)
      onOpenPrice = { route = UsageRoute.Price },
    )
  }

  if (legacyPriceSheet) {
    val models = rememberLegacyModels(state.range)
    UsageLegacyPriceSheet(
      config = priceConfig,
      models = models,
      onDismiss = { legacyPriceSheet = false },
      onSave = { config, recompute ->
        PriceConfigStore.save(context, config)
        priceConfig = config
        legacyPriceSheet = false
        if (recompute) {
          scope.launch {
            val summary = withContext(Dispatchers.IO) { PriceConfigStore.recompute(context) }
            update {
              it.copy(
                refresh = it.refresh + 1,
                notice = if (summary == null) "重算失败(原结算结果保留)" else
                  "已按现价重算 ${summary.scanned} 条历史流水(原结算结果保留)" +
                    (if (summary.auditRecorded == false) ";但审计日志写入失败" else ""),
              )
            }
          }
        } else {
          update { it.copy(refresh = it.refresh + 1) }
        }
      },
    )
  }

  exportOutcome?.let { outcome ->
    UsageExportDialog(outcome = outcome, onDismiss = { exportOutcome = null })
  }
}

/** 当前页签的内容分发:每个 Tab 一个文件,容器只负责把状态和回调接上。 */
@Composable
private fun TabsContent(
  state: UsageUiState,
  cache: UsageCache,
  keyGroupName: (String) -> String,
  characterName: (String) -> String,
  onUpdate: ((UsageUiState) -> UsageUiState) -> Unit,
  onPickProvider: (String?) -> Unit,
  onPickConfig: (String?) -> Unit,
) {
  when (state.tab) {
    UsageTab.Overview -> UsageOverviewTab(
      state = state,
      cache = cache,
      characterName = characterName,
      onRankDimension = { dimension -> onUpdate { it.copy(rankDimension = dimension) } },
      onDrill = { dimension, key ->
        when (dimension) {
          // 角色卡:切到角色卡 Tab 并直接打开那一行的详情面板
          UsageDimensionV3.Character -> onUpdate { it.copy(tab = UsageTab.Character, characterKey = key) }
          // 模型:切到明细 Tab,把模型作为筛选条件(明细里能看到具体流水)
          else -> onUpdate {
            it.copy(
              tab = UsageTab.Detail,
              segment = UsageDetailSegment.Metered,
              detailPages = 1,
              filter = it.filter.copy(model = key),
            )
          }
        }
      },
      onResetRange = { onUpdate { it.copy(range = UsageRange.All, detailPages = 1) } },
    )

    UsageTab.Character -> UsageCharacterTab(
      state = state,
      cache = cache,
      characterName = characterName,
      onRankMode = { mode -> onUpdate { it.copy(rankMode = mode) } },
      onValueSort = { sort -> onUpdate { it.copy(valueSort = sort) } },
      apiConfigName = keyGroupName,
      onOpen = { key -> onUpdate { it.copy(characterKey = key) } },
      onCloseDetail = { onUpdate { it.copy(characterKey = null) } },
    )

    UsageTab.Api -> UsageApiTab(
      state = state,
      cache = cache,
      keyGroupName = keyGroupName,
      onProvider = onPickProvider,
      onConfig = onPickConfig,
    )

    UsageTab.Trend -> UsageTrendTab(
      state = state,
      cache = cache,
      onGrain = { grain -> onUpdate { it.copy(trendGrain = grain) } },
      onMetric = { metric -> onUpdate { it.copy(trendMetric = metric) } },
      onCurrency = { currency -> onUpdate { it.copy(trendCurrency = currency) } },
    )

    UsageTab.Detail -> UsageDetailTab(
      state = state,
      cache = cache,
      characterName = characterName,
      apiConfigName = keyGroupName,
      onSegment = { segment -> onUpdate { it.copy(segment = segment, detailPages = 1) } },
      onSort = { sort -> onUpdate { it.copy(sort = sort, detailPages = 1) } },
      onFilter = { filter -> onUpdate { it.copy(filter = filter, detailPages = 1) } },
      onMorePages = { onUpdate { it.copy(detailPages = it.detailPages + 1) } },
    )
  }
}

/**
 * 「单价(旧口径兼容)」面板的模型列表:内置参考价 + 本区间出现过的模型。
 *
 * 只在面板打开时查一次,且只取模型名(不要金额)。
 */
@Composable
private fun rememberLegacyModels(range: UsageRange): List<String> {
  val context = LocalContext.current
  var models by remember(range) { mutableStateOf(Pricing.DEFAULT_PRICES.keys.toList()) }
  LaunchedEffect(range) {
    val extra = withContext(Dispatchers.IO) {
      runCatching {
        com.reimei.intersect.data.UsageAnalytics
          .slices(context, UsageDimensionV3.Model, range)
          .map { it.key }
      }.getOrDefault(emptyList())
    }
    models = (Pricing.DEFAULT_PRICES.keys + extra).filter { it.isNotBlank() }.distinct()
  }
  return models
}

/* ------------------------------ 顶部 ------------------------------ */

/**
 * 标题栏:与其余页面一致 —— 页面底色 + 炭黑标题(不再用主色渐变,蓝色渐变放在
 * 浅灰底的内容上显得又旧又割裂)。
 *
 * 右侧不再是「保存」,而是「设置」入口:导出挪进设置面板,
 * 顶部只留一个功能入口,避免两个按钮抢同一块位置。
 */
@Composable
private fun UsageHeader(
  title: String,
  onBack: () -> Unit,
  onSettings: () -> Unit,
) {
  val accent = AppTheme.colors.iconCurrent
  Row(
    Modifier
      .fillMaxWidth()
      .background(AppTheme.colors.background)
      .statusBarsPadding()
      .height(52.dp)
      .padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painterResource(R.drawable.ui_chevron_left),
      contentDescription = "返回",
      Modifier
        .clickable(onClick = onBack)
        .size(40.dp)
        .padding(8.dp),
      tint = AppTheme.colors.icon,
    )
    Spacer(Modifier.width(4.dp))
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 17.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
      maxLines = 1,
    )
    Box(
      Modifier
        .clip(RoundedCornerShape(50))
        .background(accent.copy(alpha = 0.10f))
        .clickable(onClick = onSettings)
        .padding(horizontal = 14.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text("设置", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
    }
    Spacer(Modifier.width(4.dp))
  }
}
