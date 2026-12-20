package com.reimei.intersect.ui.usage

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reimei.intersect.data.RecomputeRun
import com.reimei.intersect.data.RecomputeSummary
import com.reimei.intersect.data.SettlementFilter
import com.reimei.intersect.data.SettlementRow
import com.reimei.intersect.data.SettlementTotals
import com.reimei.intersect.data.UsageRange
import com.reimei.intersect.data.UsageRecompute
import com.reimei.intersect.data.UsageRecomputeLog
import com.reimei.intersect.data.UsageSettlement
import com.reimei.intersect.data.pricing.PriceRule
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleDiff
import com.reimei.intersect.data.pricing.PriceRuleStore
import com.reimei.intersect.data.pricing.PriceText
import com.reimei.intersect.data.pricing.RuleDraft
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.UsageCard
import com.reimei.intersect.ui.usage.components.UsageText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 结算列表每页条数(价格页在 LazyColumn 的单个 item 里,长列表只能分页而不是自己滚动)。 */
private const val PRICE_PAGE_SIZE = 20

/** 结算列表一次最多展示多少条(再往上就别在手机上一屏铺了,让用户缩小时间区间)。 */
private const val PRICE_MAX_ROWS = 500

/**
 * 阶段 4-B 的价格配置页宿主。
 *
 * 三件事:
 * 1. **官方预设**:来源 / 核实日期 / 生效日期 / 基准价 / 峰谷时段,四个动作(应用、复制、
 *    修改、恢复默认)。所有判定(是否已应用、有没有新版本、用户是否改过)都来自
 *    [UsagePriceLogic] + [com.reimei.intersect.data.pricing.OfficialPresets],这里只做接线。
 * 2. **我的规则**:新增 / 编辑 / 删除 / 启停,时段与节假日窗口编辑走 [UsagePriceSheets] 里的草稿层。
 * 3. **历史结算**:原始结算与现价重算并排看,重算只写 `recomputed_*` 五列,
 *    清除重算结果要二次确认。
 *
 * 页面内容渲染在容器 `LazyColumn` 的 item 里,**这里不许再套 verticalScroll**
 * (嵌套滚动会让价格页在长列表下卡住并且滚不到底);长列表用 [PRICE_PAGE_SIZE] 分页。
 */
@Composable
internal fun UsagePriceHost(
  modifier: Modifier = Modifier,
  range: UsageRange = UsageRange.All,
  onNotice: (String) -> Unit = {},
  onChanged: () -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var section by remember { mutableStateOf(UsagePriceSection.Presets) }
  var filter by remember { mutableStateOf(SettlementFilter.All) }
  var pages by remember { mutableStateOf(1) }
  var tick by remember { mutableStateOf(0) }
  var busy by remember { mutableStateOf(false) }
  var loadState by remember { mutableStateOf<PricePageLoadState>(PricePageLoadState.Loading) }
  var expanded by remember { mutableStateOf<Long?>(null) }
  var sheet by remember { mutableStateOf<PriceSheet?>(null) }

  val loadKey = PricePageKey(range, filter, pages, tick)
  fun isCurrent(key: PricePageKey): Boolean =
    key == PricePageKey(range, filter, pages, tick) &&
      (loadState as? PricePageLoadState.Ready)?.key == key && !busy

  // 结果必须与当前参数匹配;参数变化时即使 effect 尚未启动也不会展示旧页。
  LaunchedEffect(loadKey) {
    loadState = PricePageLoadState.Loading
    try {
      val loaded = withContext(Dispatchers.IO) {
        loadPricePage(context, loadKey.range, loadKey.filter, loadKey.pages * PRICE_PAGE_SIZE)
      }
      loadState = PricePageLoadState.Ready(loadKey, loaded)
    } catch (error: CancellationException) {
      throw error
    } catch (error: Exception) {
      loadState = PricePageLoadState.Failed(loadKey, error.message ?: "未知错误")
      onNotice("加载价格页面失败:${error.message ?: "未知错误"}")
    }
  }

  /** 写配置后的统一收尾:模型缓存已是新值,页面重新读一遍,容器也刷新统计。 */
  fun afterWrite(notice: String) {
    tick++
    onNotice(notice)
    onChanged()
  }

  fun runWrite(notice: String, block: () -> String) {
    if (busy) return
    busy = true
    scope.launch {
      try {
        val message = try {
          withContext(Dispatchers.IO) { block() }.ifBlank { notice }
        } catch (error: CancellationException) {
          throw error
        } catch (error: Exception) {
          "操作失败:${error.message ?: "未知错误"}"
        }
        afterWrite(message)
      } finally {
        busy = false
      }
    }
  }

  val ready = (loadState as? PricePageLoadState.Ready)?.takeIf { it.key == loadKey }
  val page = ready?.page

  Column(modifier.fillMaxWidth()) {
    UsagePriceSectionTabs(current = section, onPick = { section = it })
    if (page == null) {
      val failure = (loadState as? PricePageLoadState.Failed)?.takeIf { it.key == loadKey }
      Text(
        if (failure != null) "加载价格页面失败:${failure.message}" else "正在加载价格页面...",
        fontSize = UsageText.body,
        color = AppTheme.colors.textSecondary,
      )
      if (failure != null) PriceActionChip("重试") { tick++ }
    } else when (section) {
      UsagePriceSection.Presets -> UsagePresetSection(
        data = page.data,
        onApply = { item ->
          runWrite("已应用预设 ${item.preset.displayName.ifBlank { item.preset.model }}") {
            val application = PriceRuleStore.applyPreset(context, item.preset.id)
              ?: return@runWrite "预设已不存在:${item.preset.id}"
            application.message.ifBlank {
              when (application.result) {
                com.reimei.intersect.data.pricing.PresetApplyResult.SKIPPED_USER_MODIFIED ->
                  "你改过这条规则,官方更新不会覆盖它"
                else -> "已应用预设 ${item.preset.id}"
              }
            }
          }
        },
        onCopy = { item ->
          runWrite("已复制为我的规则") {
            PriceRuleStore.copyPreset(context, item.preset.id)
              ?: return@runWrite "预设已不存在:${item.preset.id}"
            "已复制为停用的规则;请调整范围或停用冲突规则后再启用"
          }
        },
        onEdit = { item ->
          val rule = item.appliedRule
          if (rule == null) {
            onNotice("这条预设还没有应用,先「应用」或「复制」再改")
          } else {
            sheet = PriceSheet.Editor(
              draft = RuleDraft.of(rule).copy(userModified = true, source = rule.source),
              existing = rule,
            )
          }
        },
        onReset = { item ->
          runWrite("已恢复官方默认价") {
            PriceRuleStore.resetToOfficial(context, item.preset.id)?.let { "已恢复官方默认价" }
              ?: "这条预设没有可恢复的官方规则"
          }
        },
      )

      UsagePriceSection.Rules -> UsageRuleSection(
        data = page.data,
        onCreate = {
          sheet = PriceSheet.Editor(
            draft = RuleDraft.blank(
              id = "user:p-${System.currentTimeMillis()}",
              timeZoneId = page.data.rules.firstOrNull()?.rule?.timeZoneId
                ?: com.reimei.intersect.data.pricing.DEFAULT_ZONE_ID,
              currency = page.config.targetCurrency,
            ),
            existing = null,
          )
        },
        onEdit = { item -> sheet = PriceSheet.Editor(draft = RuleDraft.of(item.rule), existing = item.rule) },
        onToggle = { item, enabled ->
          runWrite(if (enabled) "已启用规则" else "已停用规则") {
            PriceRuleStore.upsert(context, item.rule.copy(enabled = enabled))
            if (enabled) "已启用 ${item.rule.model}" else "已停用 ${item.rule.model}(数据保留,随时可开)"
          }
        },
        onDelete = { item ->
          runWrite("已删除规则") {
            PriceRuleStore.remove(context, item.rule.id)
            "已删除规则 ${item.rule.model};历史结算不受影响"
          }
        },
      )

      UsagePriceSection.Settlements -> SettlementSection(
        page = page,
        filter = filter,
        onFilter = { filter = it; pages = 1 },
        expanded = expanded,
        onToggle = { id -> expanded = if (expanded == id) null else id },
        busy = busy,
        onPreview = {
          if (!isCurrent(loadKey)) return@SettlementSection
          busy = true
          val previewRange = range
          scope.launch {
            val summary = try {
              withContext(Dispatchers.IO) { UsageRecompute.preview(context, previewRange) }
            } catch (error: CancellationException) {
              throw error
            } catch (error: Exception) {
              onNotice("预览失败:${error.message ?: "未知错误"}")
              null
            } finally {
              busy = false
            }
            if (summary != null && isCurrent(loadKey)) sheet = PriceSheet.Preview(summary, previewRange, loadKey)
          }
        },
        onClear = { if (isCurrent(loadKey)) sheet = PriceSheet.Clear(page.totals.recomputedRows, page.range, loadKey) },
        onMore = { if (isCurrent(loadKey)) pages += 1 },
        onRuns = { if (isCurrent(loadKey)) sheet = PriceSheet.Runs(page.runs) },
      )
    }
  }

  when (val current = sheet) {
    null -> Unit

    is PriceSheet.Editor -> RuleEditorSheet(
      initial = current.draft,
      existing = current.existing,
      onDismiss = {
        sheet = null
        // 取消编辑没有写库:这里不刷新,避免把用户没保存的东西当成已生效
      },
      onSubmit = { rule ->
        // 先给用户看差异,确认后才落库
        val changes = PriceRuleDiff.describe(current.existing, rule)
        if (changes.isEmpty()) {
          sheet = null
          runWrite("规则未变化") { PriceRuleStore.upsert(context, rule); "规则已保存" }
        } else {
          sheet = PriceSheet.Confirm(current.existing, rule, changes)
        }
      },
    )

    is PriceSheet.Confirm -> PriceDiffSheet(
      changes = current.changes,
      onDismiss = { sheet = PriceSheet.Editor(RuleDraft.of(current.rule), current.old) },
      onConfirm = {
        sheet = null
        runWrite("规则已保存") {
          PriceRuleStore.upsert(context, current.rule)
          "规则已保存;历史结算按原快照保留,可用「历史结算」重算"
        }
      },
    )

    is PriceSheet.Preview -> RecomputeSheet(
      step = RecomputeStep.Preview(current.summary),
      runs = page?.runs ?: emptyList(),
      busy = busy,
      onDismiss = { if (!busy) sheet = null },
      onRun = {
        // 防重入:预览/执行期间 busy 为真,按钮已禁用,这里再挡一次(连点不并发跑两批)
        if (!isCurrent(current.key)) return@RecomputeSheet
        busy = true
        scope.launch {
          val result = try {
            withContext(Dispatchers.IO) { UsageRecompute.run(context, current.range) }
          } catch (error: CancellationException) {
            throw error
          } catch (error: Exception) {
            onNotice("重算失败:${error.message ?: "未知错误"}")
            null
          } finally {
            // 无论成功、失败还是被取消,都要把 busy 放掉,否则页面会永久卡在「执行中」
            busy = false
          }
          sheet = PriceSheet.Result(result)
          tick++
          onChanged()
        }
      },
    )

    is PriceSheet.Result -> RecomputeSheet(
      step = RecomputeStep.Done(current.summary),
      runs = page?.runs ?: emptyList(),
      busy = busy,
      onDismiss = { sheet = null },
      onRun = null,
    )

    is PriceSheet.Runs -> RecomputeRunSheet(runs = current.runs, onDismiss = { sheet = null })

    is PriceSheet.Clear -> RecomputeClearSheet(
      count = current.count,
      rangeLabel = current.range.label,
      onDismiss = { sheet = null },
      onConfirm = {
        if (!isCurrent(current.key)) {
          sheet = null
          onNotice("页面数据已过期或加载失败,请重新加载后再清除")
          return@RecomputeClearSheet
        }
        sheet = null
        runWrite("已清除重算结果") {
          // 与确认框里的条数同口径:只清当前时间区间内的重算结果
          val cleared = UsageRecompute.clear(context, current.range)
          "已清除 $cleared 条重算结果;原始结算一直没被改动"
        }
      },
    )
  }
}

private data class PricePageKey(val range: UsageRange, val filter: SettlementFilter, val pages: Int, val tick: Int)

private sealed interface PricePageLoadState {
  data object Loading : PricePageLoadState
  data class Ready(val key: PricePageKey, val page: PricePageData) : PricePageLoadState
  data class Failed(val key: PricePageKey, val message: String) : PricePageLoadState
}

/** 页面数据(一次 IO 读全,避免来回切线程)。 */
private data class PricePageData(
  val range: UsageRange = UsageRange.All,
  val data: UsagePriceData = UsagePriceData(),
  val config: PriceRuleConfig = PriceRuleConfig(),
  val settlements: List<SettlementRow> = emptyList(),
  val settlementTotal: Int = 0,
  val totals: SettlementTotals = SettlementTotals(),
  val runs: List<RecomputeRun> = emptyList(),
)

private fun loadPricePage(
  context: Context,
  range: UsageRange,
  filter: SettlementFilter,
  limit: Int,
): PricePageData {
  val config = PriceRuleStore.load(context)
  val bundle = PriceRuleStore.presets(context)
  return PricePageData(
    range = range,
    data = UsagePriceLogic.data(bundle.presets, bundle.version, bundle.updatedAt, config),
    config = config,
    settlements = UsageSettlement.page(context, range, filter, limit = limit.coerceIn(1, PRICE_MAX_ROWS)),
    settlementTotal = UsageSettlement.count(context, range, filter),
    totals = UsageSettlement.totals(context, range),
    runs = UsageRecomputeLog.entries(context),
  )
}

/** 结算分段:顶部合计 + 筛选 + 记录列表 + 加载更多。 */
@Composable
private fun SettlementSection(
  page: PricePageData,
  filter: SettlementFilter,
  onFilter: (SettlementFilter) -> Unit,
  expanded: Long?,
  onToggle: (Long) -> Unit,
  busy: Boolean,
  onPreview: () -> Unit,
  onClear: () -> Unit,
  onMore: () -> Unit,
  onRuns: () -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    SettlementSummaryCard(
      originalByCurrency = page.totals.originalByCurrency.filterKeys { it.isNotBlank() },
      recomputedByCurrency = page.totals.recomputedByCurrency.filterKeys { it.isNotBlank() },
      recomputedRows = page.totals.recomputedRows,
      scannedHint = buildString {
        append("区间内 ${page.totals.rows} 条")
        // 与筛选器同口径:「未估算」= 该有金额却算不出来;历史无价格单列,不混进来
        if (page.totals.unestimatedRows > 0) append(" · 未估算 ${page.totals.unestimatedRows} 条")
        if (page.totals.unknownRows > 0) append(" · 历史无价格 ${page.totals.unknownRows} 条")
        if (page.totals.hasUnknownCurrency) append(" · 有未知币种的结算,未参与合计")
      },
      busy = busy,
      onPreview = onPreview,
      onClear = onClear,
      sheetButton = {
        if (page.runs.isNotEmpty()) PriceActionChip("重算记录") { onRuns() }
      },
    )
    Row(
      Modifier.fillMaxWidth().padding(top = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      SettlementFilterRow(current = filter, onPick = onFilter)
      Text(
        "${page.settlements.size} / ${page.settlementTotal}",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.textSecondary,
      )
    }
    if (page.settlements.isEmpty()) {
      UsageCard {
        Text(
          if (filter == SettlementFilter.All) "这个区间没有历史结算" else "这个筛选条件下没有记录",
          fontSize = UsageText.body,
          color = AppTheme.colors.textPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
          "换一个时间区间或筛选条件试试。",
          fontSize = UsageText.tiny,
          color = AppTheme.colors.textSecondary,
        )
      }
    }
    page.settlements.forEach { row ->
      SettlementRowCard(row = row, expanded = expanded == row.id, onToggle = { onToggle(row.id) })
    }
    if (page.settlements.size < page.settlementTotal && page.settlements.size < PRICE_MAX_ROWS) {
      Spacer(Modifier.height(10.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        PriceActionChip("加载更多") { onMore() }
      }
    } else if (page.settlements.size >= PRICE_MAX_ROWS && page.settlements.size < page.settlementTotal) {
      // 到上限就明说,不摆一个点了没反应的按钮
      Spacer(Modifier.height(6.dp))
      Text(
        "只显示最近 $PRICE_MAX_ROWS 条;要看更早的记录,换一个更小的时间区间。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.more,
      )
    }
    Spacer(Modifier.height(6.dp))
    Text(
      "原始结算与重算结果并排显示:重算只写 recomputed_* 列,cost / 原始金额 / 价格快照都不会变。",
      fontSize = UsageText.tiny,
      color = AppTheme.colors.more,
    )
    // 规则来源提示:结算行里的 ruleId 要能对应到「我的规则」里的某一条
    if (page.data.rules.isEmpty()) {
      Spacer(Modifier.height(4.dp))
      Text(
        "当前没有任何价格规则:重算只会把记录标成「未估算」,不会写 0 元。",
        fontSize = UsageText.tiny,
        color = AppTheme.colors.systemText,
      )
    }
  }
}

/** 价格页弹出的面板(一个 sealed 集合,宿主只按类型分派)。 */
private sealed interface PriceSheet {
  /** 编辑一条规则(新建时 [existing] 为 null)。 */
  data class Editor(val draft: RuleDraft, val existing: PriceRule?) : PriceSheet

  /** 保存前的新旧差异确认。 */
  data class Confirm(val old: PriceRule?, val rule: PriceRule, val changes: List<String>) : PriceSheet

  /** 重算预览(只算不写)。 */
  data class Preview(val summary: RecomputeSummary, val range: UsageRange, val key: PricePageKey) : PriceSheet

  /** 重算结果([summary] 为 null 表示整批失败)。 */
  data class Result(val summary: RecomputeSummary?) : PriceSheet

  /** 清除重算结果确认。 */
  data class Clear(val count: Int, val range: UsageRange, val key: PricePageKey) : PriceSheet

  /** 最近几次重算的执行记录。 */
  data class Runs(val runs: List<RecomputeRun>) : PriceSheet
}
