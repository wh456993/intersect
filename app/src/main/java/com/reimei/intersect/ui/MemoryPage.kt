package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.memory.MemoryPipeline
import com.reimei.intersect.data.memory.MemoryRepair
import com.reimei.intersect.data.memory.MemoryRepository
import com.reimei.intersect.data.memory.MicroSummaryEntity
import com.reimei.intersect.data.memory.NodeSummaryEntity
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.theme.AppTheme
import kotlinx.coroutines.CancellationException

/** 记忆库的三个页签:一个页签对应一个datasource,页面上不放任何配置项。 */
private enum class MemoryLayer(val title: String) {
  Immediate("即时记忆层"),
  Clue("引导线索层"),
  LongTerm("长期记忆层"),
}

/**
 * 记忆库页:角色信息页里「记忆库」那一行点进来的地方。
 *
 * **这一页只展示数据**,不放任何配置项(总结提示词开关、长度滑块在**这个角色自己的聊天页
 * → 附件 → 记忆设置**里,见 [MemorySettingsSheet]),也不放开发者面板 ——
 * 配置与数据混在一条列表里极易误触。
 *
 * 三个页签严格对齐三个数据源:
 * - **即时记忆层** → memory.db 的 `micro_summary` 表:每 [MemoryPipeline.MICRO_EVERY_ROUNDS] 轮
 *   自动生成一条微总结,按时间倒序展示(轮次区间 / 评分 / 正文);
 * - **引导线索层** → memory.db 的 `node_summary` 表:每 [MemoryPipeline.MICRO_PER_NODE] 条微总结
 *   压成一条 10~50 词的主线大总结,卡片只给轮次跨度与正文;
 * - **长期记忆层** → 暂为占位页(只显示「即将上线」):这一层还没接任何界面,
 *   检索本身(`search/` 那套混合检索)保留不动,只是这里不再摆测试搜索框。
 *
 * 每个页签都支持下拉刷新:直接重读数据库(总结可能在聊天页后台跑完,不用退出重进)。
 *
 * [version] 由调用方给:主聊天取 ViewModel 的记忆版本号,它一变(自动总结跑完)就重读一次。
 */
@Composable
fun MemoryLibraryPage(
  modifier: Modifier = Modifier,
  friendId: String,
  version: Int = 0,
  /** 顶部一行说明(控制台用它标一句「这份记忆挂在哪个数据源上」);null 不显示。 */
  note: String? = null,
  onBack: () -> Unit,
  allowRepairPreview: Boolean = false,
  /** 记忆被改动过(修复 / 恢复备份)之后的通知:调用方据此让聊天页重新读库。 */
  onChanged: () -> Unit = {},
) {
  BackHandler { onBack() }

  val context = LocalContext.current

  var showRepair by remember(friendId) { mutableStateOf(false) }
  /** 修复入口那一行的现状(计数器):落后多少轮、有几条脏大总结。只读库,不发请求。 */
  var repairStatus by remember(friendId) { mutableStateOf<MemoryRepair.Status?>(null) }
  var layer by remember(friendId) { mutableStateOf(MemoryLayer.Immediate) }
  // 新的在前:轮次越靠后越新(同一轮次的再按 id 排)
  var micros by remember(friendId) { mutableStateOf<List<MicroSummaryEntity>>(emptyList()) }
  var nodes by remember(friendId) { mutableStateOf<List<NodeSummaryEntity>>(emptyList()) }
  /** 卡片的展开态:两类卡片 id 来自不同表,key 带前缀防撞号。 */
  var expanded by remember(friendId) { mutableStateOf(setOf<String>()) }
  /** 重读信号:下拉刷新 / 总结跑完(version)/ 换角色都重读一次库。 */
  var reloadTick by remember(friendId) { mutableStateOf(0) }
  /** 下拉刷新的转圈:数据落位后由 LaunchedEffect 收起。 */
  var refreshing by remember(friendId) { mutableStateOf(false) }

  val repository = remember(context) { MemoryRepository.get(context) }

  LaunchedEffect(friendId, version, reloadTick) {
    micros = loadOrElse({ repository.allMicro(friendId) }, emptyList())
      .sortedWith(compareByDescending<MicroSummaryEntity> { it.toRound }.thenByDescending { it.id })
    nodes = loadOrElse({ repository.allNode(friendId) }, emptyList())
      .sortedWith(compareByDescending<NodeSummaryEntity> { it.toRound }.thenByDescending { it.id })
    refreshing = false
  }

  // 修复入口的现状:换角色 / 总结跑完 / 修复完都重读一次(纯读库)
  LaunchedEffect(friendId, version, reloadTick, allowRepairPreview) {
    if (!allowRepairPreview) return@LaunchedEffect
    repairStatus = loadOrElse({ MemoryRepair.status(context, friendId) }, null)
  }
  if (showRepair) {
    MemoryRepairSheet(
      friendId = friendId,
      onClose = { showRepair = false },
      onChanged = {
        reloadTick++
        onChanged()
      },
    )
  }

  /** 各层统一的刷新:只重读数据库。 */
  fun refreshData() {
    refreshing = true
    reloadTick++
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = "记忆库",
      actionText = "",
      actionEnabled = false,
      onBack = onBack,
      onAction = {}
    )
    if (allowRepairPreview) {
      MemoryRepairRow(status = repairStatus, onClick = { showRepair = true })
    }
    MemoryLayerTabs(current = layer, onPick = { layer = it })
    if (note != null) {
      Text(
        note,
        Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        fontSize = 10.sp,
        color = AppTheme.colors.more
      )
    }
    when (layer) {
      MemoryLayer.Immediate -> ImmediateLayer(
        modifier = Modifier.weight(1f),
        micros = micros,
        expanded = expanded,
        refreshing = refreshing,
        onRefresh = { refreshData() },
        onToggle = { id -> expanded = expanded.toggle(id) },
      )

      MemoryLayer.Clue -> ClueLayer(
        modifier = Modifier.weight(1f),
        nodes = nodes,
        expanded = expanded,
        refreshing = refreshing,
        onRefresh = { refreshData() },
        onToggle = { id -> expanded = expanded.toggle(id) },
      )

      MemoryLayer.LongTerm -> LongTermLayer(
        modifier = Modifier.weight(1f),
        refreshing = refreshing,
        onRefresh = { refreshData() },
      )
    }
  }
}

/**
 * 「记忆修复」入口那一行。
 *
 * 右边一行是计数器算出来的现状:落后多少轮 / 有几条脏大总结(见 [MemoryRepair.Status]);
 * 两者都没问题时说「已同步」。**只提示,不自动修复**:一次全量重建是几十次付费请求,
 * 必须由用户点进去确认(选模型、看估价、备份)之后才发。
 */
@Composable
private fun MemoryRepairRow(status: MemoryRepair.Status?, onClick: () -> Unit) {
  val label = when {
    status == null -> t("分析中...")
    status.dirtyNodes > 0 && status.behind > 0 -> t("落后 {0} 轮 · 脏 {1} 条", status.behind, status.dirtyNodes)
    status.dirtyNodes > 0 -> t("脏大总结 {0} 条", status.dirtyNodes)
    status.behind > 0 -> t("落后 {0} 轮", status.behind)
    else -> t("已同步 · 共 {0} 轮", status.rounds)
  }
  Row(
    Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text("记忆修复", Modifier.weight(1f), fontSize = 13.sp, color = AppTheme.colors.iconCurrent)
    Text(
      label,
      fontSize = 11.sp,
      color = if (status?.suggested == true) AppTheme.colors.iconCurrent else AppTheme.colors.more,
    )
  }
}

/** 三个页签的切换行:选中项用主题色 + 一条短底线,和设置页的分段选择一致。 */@Composable
private fun MemoryLayerTabs(current: MemoryLayer, onPick: (MemoryLayer) -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 4.dp)
  ) {
    MemoryLayer.entries.forEach { layer ->
      val selected = layer == current
      Column(
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(8.dp))
          .clickable { onPick(layer) }
          .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Text(
          layer.title,
          fontSize = 14.sp,
          fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
          color = if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.textSecondary,
          maxLines = 1
        )
        Spacer(Modifier.height(5.dp))
        Box(
          Modifier
            .width(20.dp)
            .height(2.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(if (selected) AppTheme.colors.iconCurrent else AppTheme.colors.background)
        )
      }
    }
  }
}

/**
 * 即时记忆层:只有微总结卡片,没有滑块也没有提示词编辑框。
 *
 * 每张卡片三样东西 —— 轮次区间、评分、正文;正文默认折到 4 行,点一下展开。
 */
@Composable
private fun ImmediateLayer(
  modifier: Modifier = Modifier,
  micros: List<MicroSummaryEntity>,
  expanded: Set<String>,
  refreshing: Boolean,
  onRefresh: () -> Unit,
  onToggle: (String) -> Unit,
) {
  RefreshableList(
    modifier = modifier,
    refreshing = refreshing,
    onRefresh = onRefresh,
  ) {
    item {
      LayerCaption(
        "每 ${MemoryPipeline.MICRO_EVERY_ROUNDS} 轮对话自动压一条微总结,共 ${micros.size} 条(新的在前)。"
      )
    }
    if (micros.isEmpty()) {
      item { EmptyHint(title = "还没有即时记忆", detail = emptyImmediateDetail()) }
      return@RefreshableList
    }
    items(micros, key = { microKey(it.id) }) { micro ->
      MicroCard(
        micro = micro,
        expanded = microKey(micro.id) in expanded,
        onClick = { onToggle(microKey(micro.id)) }
      )
      Spacer(Modifier.height(8.dp))
    }
  }
}

/**
 * 引导线索层:每 [MemoryPipeline.MICRO_PER_NODE] 条微总结压出来的主线大总结。
 *
 * 卡片只放两样东西 —— 轮次跨度(如「第 1-60 轮」)与正文。
 */
@Composable
private fun ClueLayer(
  modifier: Modifier = Modifier,
  nodes: List<NodeSummaryEntity>,
  expanded: Set<String>,
  refreshing: Boolean,
  onRefresh: () -> Unit,
  onToggle: (String) -> Unit,
) {
  RefreshableList(
    modifier = modifier,
    refreshing = refreshing,
    onRefresh = onRefresh,
  ) {
    item {
      LayerCaption(
        "每 ${MemoryPipeline.MICRO_PER_NODE} 条微总结压成一条主线大总结(10~50 词),共 ${nodes.size} 条(新的在前)。"
      )
    }
    if (nodes.isEmpty()) {
      item {
        EmptyHint(
          title = "还没有引导线索",
          detail = "攒够 ${MemoryPipeline.MICRO_EVERY_ROUNDS * MemoryPipeline.MICRO_PER_NODE} 轮对话才会压出第一条主线大总结。"
        )
      }
      return@RefreshableList
    }
    items(nodes, key = { nodeKey(it.id) }) { node ->
      ClueCard(
        node = node,
        expanded = nodeKey(node.id) in expanded,
        onClick = { onToggle(nodeKey(node.id)) }
      )
      Spacer(Modifier.height(8.dp))
    }
  }
}

/**
 * 长期记忆层:占位页。
 *
 * 这里原先挂着一个检索测试框(手动输关键字看向量选择器能召回什么)。本轮把那个测试入口
 * 撤掉了 —— 长期记忆层还没真正上线,页面上不该摆一个只有测试员才用的搜索框。
 * 检索实现(`search/` 的混合检索、vectors 表、后台回填)全部保留,只是不再从这里触发。
 */
@Composable
private fun LongTermLayer(
  modifier: Modifier = Modifier,
  refreshing: Boolean,
  onRefresh: () -> Unit,
) {
  RefreshableList(
    modifier = modifier,
    refreshing = refreshing,
    onRefresh = onRefresh,
  ) {
    item {
      EmptyHint(
        title = "即将上线",
        detail = "把反复出现的人、地点与约定沉淀成长期设定,不必每次都从总结里推断。"
      )
    }
  }
}

/**
 * 一条微总结:轮次区间 + 评分 + 正文。
 *
 * 点一下展开全文 —— 折叠时正文最多 4 行,展开后不截断。
 */
@Composable
private fun MicroCard(micro: MicroSummaryEntity, expanded: Boolean, onClick: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem)
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 12.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        micro.roundLabel(),
        Modifier.weight(1f),
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary
      )
      Text("评分 ${micro.score}", fontSize = 12.sp, color = AppTheme.colors.iconCurrent)
    }
    Spacer(Modifier.height(8.dp))
    Text(
      micro.text,
      fontSize = 13.sp,
      color = AppTheme.colors.textPrimary,
      maxLines = if (expanded) Int.MAX_VALUE else 4,
      overflow = TextOverflow.Ellipsis
    )
    ExpandHint(expanded = expanded, text = micro.text)
  }
}

/** 一条主线大总结:只显示轮次跨度与正文。 */
@Composable
private fun ClueCard(node: NodeSummaryEntity, expanded: Boolean, onClick: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem)
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 12.dp)
  ) {
    Text(
      node.roundLabel(),
      Modifier.fillMaxWidth(),
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary
    )
    Spacer(Modifier.height(8.dp))
    Text(
      node.text,
      fontSize = 13.sp,
      color = AppTheme.colors.textPrimary,
      maxLines = if (expanded) Int.MAX_VALUE else 4,
      overflow = TextOverflow.Ellipsis
    )
    ExpandHint(expanded = expanded, text = node.text)
  }
}

/** 卡片右下角的「展开 / 收起」:正文本来就短时不显示(没什么可展开的)。 */
@Composable
private fun ExpandHint(expanded: Boolean, text: String) {
  if (text.length <= EXPAND_HINT_MIN_LENGTH) return
  Text(
    if (expanded) "收起" else "展开",
    Modifier
      .fillMaxWidth()
      .padding(top = 6.dp),
    fontSize = 11.sp,
    color = AppTheme.colors.more,
    textAlign = TextAlign.End
  )
}

/** 每个页签顶部的一行说明:数据从哪来、一共多少条。 */
@Composable
private fun LayerCaption(text: String) {
  Text(
    text,
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 4.dp, vertical = 8.dp),
    fontSize = 11.sp,
    color = AppTheme.colors.textSecondary
  )
}

/** 空状态 / 出错 / 检索中的统一提示块。 */
@Composable
private fun EmptyHint(title: String, detail: String) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 40.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Text(title, fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    Text(
      detail,
      Modifier.padding(top = 8.dp),
      fontSize = 12.sp,
      color = AppTheme.colors.textSecondary,
      textAlign = TextAlign.Center
    )
  }
}

private fun emptyImmediateDetail(): String =
  "聊满 ${MemoryPipeline.MICRO_EVERY_ROUNDS} 轮会自动总结一次;总结之后这些轮的原文不再发给模型,只发总结。"

/** 列表卡片折叠时会显示「展开」的最小正文长度(比 4 行短的基本没必要展开)。 */
private const val EXPAND_HINT_MIN_LENGTH = 80

/** 微总结卡片在 [expanded] 集合里的 key:两类卡片 id 来自不同表,加前缀避免撞号。 */
private fun microKey(id: Long): String = "micro_$id"

private fun nodeKey(id: Long): String = "node_$id"

private fun Set<String>.toggle(key: String): Set<String> =
  if (key in this) this - key else this + key

/**
 * 读库失败当作「没有数据」,但**协程取消必须继续抛**:
 *
 * 刷新 / 搜索的信号连点两次时,旧协程会被取消;把 CancellationException 一起吞掉的话,
 * 旧协程会把空列表写回界面(明明有总结却显示「还没有」),或把取消当成「检索失败」。
 */
private suspend fun <T> loadOrElse(block: suspend () -> T, fallback: T): T =
  try {
    block()
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (_: Throwable) {
    fallback
  }

/**
 * 页签内容容器:上下拉一下即刷新(重读数据库)。
 *
 * 三个页签共用:同一个转圈、同一套内边距,列表内容由各层自己给。
 */
@OptIn(ExperimentalMaterialApi::class)
@Composable
private fun RefreshableList(
  modifier: Modifier = Modifier,
  refreshing: Boolean,
  onRefresh: () -> Unit,
  resetScrollKey: Any? = null,
  content: LazyListScope.() -> Unit,
) {
  val state = rememberPullRefreshState(refreshing = refreshing, onRefresh = onRefresh)
  val listState = rememberLazyListState()
  // 换了一批结果(比如又搜了一次)就回到顶部:停在上一批的位置会让人以为「没反应」
  LaunchedEffect(resetScrollKey) {
    if (resetScrollKey != null && listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
  }
  Box(modifier.pullRefresh(state)) {
    LazyColumn(
      Modifier
        .fillMaxSize()
        .navigationBarsPadding(),
      state = listState,
      contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
      verticalArrangement = Arrangement.Top,
      content = content,
    )
    PullRefreshIndicator(
      refreshing = refreshing,
      state = state,
      Modifier.align(Alignment.TopCenter),
      backgroundColor = AppTheme.colors.listItem,
      contentColor = AppTheme.colors.iconCurrent,
    )
  }
}
