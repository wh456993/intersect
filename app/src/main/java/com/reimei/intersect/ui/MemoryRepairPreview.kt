package com.reimei.intersect.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import com.reimei.intersect.data.ApiKeyStore
import com.reimei.intersect.data.ChatStore
import com.reimei.intersect.data.PriceConfigStore
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.memory.MemoryPipeline
import com.reimei.intersect.data.memory.MemoryRepair
import com.reimei.intersect.data.memory.MemoryRepairDraft
import com.reimei.intersect.data.memory.MemoryRepairReport
import com.reimei.intersect.data.memory.MemoryRepairReportSetting
import com.reimei.intersect.data.memory.NodeSummarizer
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.theme.AppTheme
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一份备份文件的展示信息:[backup] 为 null 表示文件读不出来(损坏 / 不是备份文件)。 */
private data class BackupRow(val file: File, val backup: MemoryRepair.Backup?)

/** 打开修复弹窗时要读出来的全部现状。 */
private data class RepairData(
  val hasChat: Boolean,
  val plan: MemoryRepair.Plan?,
  val status: MemoryRepair.Status?,
  val backups: List<BackupRow>,
  /** 报告请求的输入 token 估算(确认页的「预计费用」在总是生成档要把它算进去)。 */
  val reportInputTokens: Int,
)

/**
 * 记忆修复弹窗:按现有聊天记录**全量重建**这个角色的记忆库。
 *
 * 界面顺序就是需求给的流水线:计数器(现状)→ 输入量 + 估价 → 选模型 → 用户确认 →
 * 备份 → 请求(提示词 + 拼接)→ 模型 → JSON → 解译 → 替换;任何一步失败都明确说「记忆未改动」。
 *
 * P0-U3 之后,确认页**只留四项**(U3-2):范围 / 预计请求次数 / 预计费用(仅「总是生成」档
 * 把报告费算进去)/ 替换风险;现状、请求拆分、选模型与估价、备份列表都收进可折叠的「详情」。
 *
 * 修复成功之后可以再生成一份**报告**(大白话说明记忆变了哪里,见 [MemoryRepairReport]):
 * - 档位两档([MemoryRepairReportSetting]):每次询问(默认)/ 总是生成,持久化;
 * - 「每次询问」档下,点下重建前弹三选一弹窗(拒绝 / 仅一次 / 总是),写明「报告会额外产生
 *   一次模型请求,预计费用约 X」;未选择退出就什么都不做,下次进来还会再弹;
 * - 报告只读前后两份快照 JSON,**不碰数据库**:失败只把报告状态置「生成失败」,记忆不受影响,
 *   可以单独重试。
 *
 * 三条消费约束:
 * - 除确认按钮之外不会发出任何请求 —— 打开弹窗、看估价、点模型都不花钱;
 * - 「恢复」也**不是一步到位的**:先弹确认,确认后自动把当前记忆另存一份备份再回滚 ——
 *   否则回滚本身就变成不可逆操作;
 * - 重建期间禁用整个弹窗(含关闭),避免用户以为已经退出而实际还在花钱。
 */
@Composable
internal fun MemoryRepairSheet(
  friendId: String,
  onClose: () -> Unit,
  onChanged: () -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val keys = remember { ApiKeyStore.load(context) }
  val priceConfig = remember { PriceConfigStore.load(context) }

  var data by remember(friendId) { mutableStateOf<RepairData?>(null) }
  var loadError by remember(friendId) { mutableStateOf<String?>(null) }
  var selected by remember(friendId) { mutableStateOf(keys.firstOrNull()?.id) }
  var busy by remember(friendId) { mutableStateOf(false) }
  /** 当前这次 busy 是「重建」还是「恢复备份」:两者都要画进度条,但说明文案不一样。 */
  var rebuilding by remember(friendId) { mutableStateOf(false) }
  var progress by remember(friendId) { mutableStateOf<String?>(null) }
  var result by remember(friendId) { mutableStateOf<String?>(null) }
  /** 示意进度条的填充值(0~0.94):**不是**真实进度,见 [FakeProgressBar] 的说明。 */
  var bar by remember(friendId) { mutableStateOf(0f) }
  /** 待恢复的那一份:非空时弹二次确认(回滚会覆盖当前记忆)。 */
  var pendingRestore by remember(friendId) { mutableStateOf<BackupRow?>(null) }
  /** 重读信号:重建完 / 恢复完 +1,备份列表与现状跟着刷新。 */
  var tick by remember(friendId) { mutableStateOf(0) }
  /** 「详情」折叠态:默认收起,确认页只露四项。 */
  var showDetails by remember(friendId) { mutableStateOf(false) }
  /** 报告状态(每角色一份 JSON 文件);null = 还没读出来。 */
  var reportState by remember(friendId) { mutableStateOf<MemoryRepairReport.State?>(null) }
  /** 「每次询问」档的三选一弹窗是否开着(未选择退出 → 什么都不做,下次还会再弹)。 */
  var askReport by remember(friendId) { mutableStateOf(false) }
  /** 报告档位(每次询问 / 总是生成),与持久化的设置同源。 */
  var reportMode by remember(friendId) {
    MemoryRepairReportSetting.init(context)
    mutableStateOf(MemoryRepairReportSetting.mode)
  }

  LaunchedEffect(friendId, tick) {
    loadError = null
    data = try {
      withContext(Dispatchers.IO) {
        val messages = MemoryRepair.messagesOf(context, friendId)
        val summaryTexts = runCatching {
          val snap = MemoryRepair.snapshot(context, friendId)
          snap.nodes.map { it.text } + snap.micros.map { it.text }
        }.getOrDefault(emptyList())
        RepairData(
          hasChat = messages != null,
          plan = messages?.let { MemoryRepair.plan(it, MemoryRepair.targetTokens(context, friendId)) },
          status = runCatching { MemoryRepair.status(context, friendId) }.getOrNull(),
          backups = MemoryRepair.files(context, friendId)
            .take(MemoryRepair.MAX_BACKUPS)
            .map { file -> BackupRow(file, MemoryRepair.read(file)) },
          reportInputTokens = MemoryRepairReport.estimatedInputTokens(summaryTexts),
        )
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (e: Exception) {
      loadError = t("读取记忆现状失败:{0}", e.message ?: t("未知错误"))
      null
    }
    reportState = runCatching {
      withContext(Dispatchers.IO) { MemoryRepairReport.read(context, friendId) }
    }.getOrNull()
  }

  /**
   * 用某一份备份把那三张表整表写回。
   *
   * **回滚也要能回滚**:写库之前先把当前记忆另存一份备份,写成功就把这份备份的
   * 文件名回显给用户 —— 万一点错了还能再恢复回来。
   */
  fun restore(row: BackupRow) {
    val backup = row.backup ?: return
    busy = true
    rebuilding = false
    result = null
    progress = t("正在恢复备份...")
    scope.launch {
      // 恢复同样是整表替换:先把流水线闸住,别让在飞的总结插进来(已有总结在跑就等一等)
      if (!MemoryPipeline.pauseForRepair(friendId)) {
        result = t("正在总结记忆,先等它结束再恢复(记忆未改动)")
        progress = null
        busy = false
        return@launch
      }
      val outcome = try {
        withContext(Dispatchers.IO) {
          runCatching {
            val current = MemoryRepair.snapshot(context, friendId)
            // 空库没有可回滚的内容,不必占一份备份额度
            val safety = if (current.isEmpty) null else MemoryRepair.write(context, current)
            val ok = MemoryRepair.restore(context, friendId, backup)
            Triple(ok, safety, current)
          }
        }
      } finally {
        MemoryPipeline.resumeForRepair(friendId)
      }
      val ok = outcome.getOrNull()
      result = when {
        ok == null -> t("恢复失败:写库出错,记忆未改动")
        !ok.first -> t("恢复失败:写库出错,记忆未改动")
        else -> {
          onChanged()
          val safety = ok.second
          if (safety == null) {
            t("已恢复 {0} 条微总结 + {1} 条大总结", backup.micros.size, backup.nodes.size)
          } else {
            t("已恢复 {0} 条微总结 + {1} 条大总结;恢复前的记忆已存为 {2}", backup.micros.size, backup.nodes.size, safety.name)
          }
        }
      }
      progress = null
      busy = false
      tick++
    }
  }

  /** 生成(或重试)这个角色的修复报告:只读前后快照 JSON,不碰数据库。 */
  fun generateReport() {
    val chosen = keys.firstOrNull { it.id == selected } ?: keys.firstOrNull()
    if (chosen == null || busy) return
    busy = true
    rebuilding = false
    progress = t("正在生成修复报告...")
    scope.launch {
      try {
        val ok = MemoryRepairReport.generate(context, friendId, chosen) { state ->
          scope.launch { reportState = state }
        }
        reportState = withContext(Dispatchers.IO) { MemoryRepairReport.read(context, friendId) }
        if (!ok) result = t("报告没有生成成功,可以再点一次重试;记忆不受影响。")
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        result = t("报告没有生成成功:{0}", e.message ?: t("未知错误"))
      } finally {
        progress = null
        busy = false
      }
    }
  }

  // 假进度条:一次修复是几十次请求,手上只有「第几次 / 共几次」,拿不到可用的百分比;
  // 这里给一条先快后慢、**永远爬不到头**的示意条,让人看得见「在动」,而不是干瞪眼一行字。
  // 每 200ms 吃掉剩余空间的一小部分 ⇒ 数学上趋近 0.94 而不越界,不需要任何真实数据驱动。
  LaunchedEffect(busy) {
    if (!busy) {
      bar = 0f
      return@LaunchedEffect
    }
    bar = 0.04f
    while (true) {
      delay(200)
      bar += (0.94f - bar) * 0.05f
    }
  }

  val current = data
  val plan = current?.plan
  val key = keys.firstOrNull { it.id == selected }
  val ready = !busy && current != null && plan != null && key != null

  /**
   * 开始重建。[withReport] 决定修复成功后是否登记并生成报告(用户已同意)。
   *
   * 报告只用同一个 Key、同一个模型;失败只写报告状态,不影响已经提交的记忆。
   */
  fun beginRebuild(withReport: Boolean) {
    val chosen = key ?: return
    val currentPlan = plan ?: return
    busy = true
    rebuilding = true
    result = null
    progress = t("正在备份现有记忆...")
    scope.launch {
      try {
        val outcome = MemoryRepair.rebuild(
          context = context,
          friendId = friendId,
          apiKey = chosen,
          plan = currentPlan,
          messageCount = { chatCount(context, friendId) },
          onProgress = { p ->
            val stage = when (p.stage) {
              MemoryRepair.Progress.Stage.Micro ->
                t("微总结 第 {0}-{1} 轮", p.fromRound, p.toRound)

              MemoryRepair.Progress.Stage.Node ->
                t("大总结 第 {0}-{1} 轮", p.fromRound, p.toRound)
            }
            scope.launch { progress = t("{0}({1}/{2})", stage, p.done, p.total) }
          },
        )
        result = when (outcome) {
          is MemoryRepair.Outcome.Ok ->
            t(
              "已重建 {0} 条微总结 + {1} 条大总结(调用 {2} 次,用量 {3} + {4} token)。备份:{5}",
              outcome.micros, outcome.nodes, outcome.calls,
              outcome.promptTokens, outcome.completionTokens, outcome.backup.name,
            )

          is MemoryRepair.Outcome.Fail -> failText(outcome)
        }
        if (outcome is MemoryRepair.Outcome.Ok) {
          onChanged()
          val after = outcome.after
          if (withReport && after != null) {
            // 登记「待处理」→ 立刻生成一次(失败会停在「生成失败」,可以单独重试)
            val state = MemoryRepairReport.request(
              context = context,
              friendId = friendId,
              taskId = outcome.taskId,
              beforePath = outcome.backup.absolutePath,
              afterPath = after.absolutePath,
            )
            reportState = state
            progress = t("正在生成修复报告...")
            MemoryRepairReport.generate(context, friendId, chosen) { next ->
              scope.launch { reportState = next }
            }
            reportState = withContext(Dispatchers.IO) { MemoryRepairReport.read(context, friendId) }
          }
        }
        tick++
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        result = t("重建失败:{0}", e.message ?: t("未知错误"))
      } finally {
        progress = null
        busy = false
      }
    }
  }

  // 确认页的「预计费用」:修复费 + 报告费(报告费只在「总是生成」档计入,见 U3-2)
  val reportIncluded = reportMode == MemoryRepairReportSetting.ALWAYS
  val repairCost = if (plan != null && key != null) MemoryRepair.estimateCost(priceConfig, key.model, plan) else 0.0
  val reportCost = if (reportIncluded && key != null) {
    MemoryRepairReport.estimateCost(priceConfig, key.model, current?.reportInputTokens ?: 0)
  } else 0.0

  AlertDialog(
    onDismissRequest = { if (!busy) onClose() },
    title = { Text(t("记忆修复:全量重建")) },
    text = {
      Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
        Note(
          t(
            "按现有聊天记录重建这个角色的大总结与微总结。请求只在你点下确认之后才会发出;" +
              "聊天记录会发送给所选服务商,费用以服务商计费为准。"
          ),
        )

        if (current == null && loadError == null) Note(t("正在统计聊天记录与现有记忆..."))
        loadError?.let { Note(it) }

        if (current != null && !current.hasChat) Note(t("没有找到这个角色的聊天记录,无法重建。"))
        if (current != null && current.hasChat && plan == null) Note(t("聊天记录里还没有可重建的轮次。"))

        // ── 确认摘要:只留四项(范围 / 预计请求次数 / 预计费用 / 替换风险) ──
        if (plan != null) {
          Section(t("本次修复"))
          Note(t("范围:全量重建第 1-{0} 轮", plan.totalRounds))
          Note(
            if (reportIncluded) t("预计请求次数:{0} 次(含报告 1 次)", plan.calls + 1)
            else t("预计请求次数:{0} 次", plan.calls)
          )
          Note(t("预计费用约 {0}(输入按未命中缓存、输出按上限算)", UsageFmt.money(repairCost + reportCost, priceConfig)))
          Note(
            t(
              "替换风险:成功后这个角色现有的全部微总结与大总结会被替换;滚动状态(好感 / 生命 / 饥饿 / 时间 / 地点)保持不变。" +
                "重建前自动把现有记忆备份成文件(保留最近 {0} 份);中途任何一步失败都会中止,库里的记忆原样保留。",
              MemoryRepair.MAX_BACKUPS,
            )
          )
          TextButton(enabled = !busy, onClick = { showDetails = !showDetails }) {
            Text(if (showDetails) t("收起详情") else t("详情"), fontSize = 12.sp)
          }
        }

        // ── 折叠详情:现状、请求拆分、选模型与估价、备份列表 ──
        if (showDetails) {
          val status = current?.status
          if (status != null) {
            Section(t("现状"))
            Note(
              t(
                "对话 {0} 轮;记忆覆盖到第 {1} 轮(落后 {2} 轮);现有微总结 {3} 条、大总结 {4} 条;" +
                  "检测到脏大总结 {5} 条。",
                status.rounds, status.covered, status.behind, status.micros, status.nodes, status.dirtyNodes,
              ),
            )
          }

          if (plan != null) {
            Section(t("这次要做的事"))
            Note(
              t(
                "全量重建第 1-{0} 轮:微总结 {1} 次请求(每 {2} 轮一条)+ 大总结 {3} 次请求" +
                  "(每 {4} 条微总结一条),共 {5} 次。",
                plan.totalRounds, plan.batches.size, MemoryPipeline.MICRO_EVERY_ROUNDS,
                plan.nodes.size, MemoryPipeline.MICRO_PER_NODE, plan.calls,
              ),
            )
            Note(
              t(
                "输入约 {0} token(估算,不含协议开销),输出上限 {1} token;" +
                  "超长原文按轮截断,与实时总结同一口径。",
                plan.inputTokens, plan.outputTokens,
              ),
            )

            Section(t("选模型与估价(输入按未命中缓存、输出按上限算)"))
            keys.forEach { item ->
              val cost = MemoryRepair.estimateCost(priceConfig, item.model, plan)
              TextButton(onClick = { selected = item.id; result = null }, enabled = !busy) {
                Text(
                  (if (selected == item.id) "✓ " else "") +
                    "${item.name} · ${item.model} · " + t("约 {0}", UsageFmt.money(cost, priceConfig)),
                  fontSize = 12.sp,
                )
              }
            }
            if (keys.isEmpty()) Note(t("还没有配置 API KEY,先去「我 → API KEY 管理」加一条。"))

            Section(t("代价与边界"))
            Note(
              t(
                "重建成功后会替换这个角色现有的全部微总结与大总结;滚动状态(好感 / 生命 / 饥饿 / 时间 / 地点)保持不变。" +
                  "重建前自动把现有记忆备份成文件(保留最近 {0} 份);中途任何一步失败都会中止,库里的记忆原样保留。",
                MemoryRepair.MAX_BACKUPS,
              ),
            )
          }

          val backups = current?.backups.orEmpty()
          if (backups.isNotEmpty()) {
            Section(t("备份(可恢复)"))
            backups.forEach { row ->
              Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                  backupLabel(row),
                  Modifier.weight(1f),
                  fontSize = 11.sp,
                  color = AppTheme.colors.textSecondary,
                )
                TextButton(
                  enabled = !busy && row.backup != null,
                  onClick = { pendingRestore = row },
                ) {
                  Text(t("恢复"), fontSize = 12.sp)
                }
              }
            }
          }
        }

        // ── 修复报告(U3):状态 / 正文 / 重试,以及两档设置 ──
        Section(t("修复报告"))
        val report = reportState
        when {
          report == null || !report.active ->
            Note(t("修复完成后可以生成一份报告,用大白话说明整理前后的记忆变了哪里。"))

          report.status == MemoryRepairReport.Status.PENDING ->
            Note(t("待处理:整理后的记忆已经保存,报告还没生成。"))

          report.status == MemoryRepairReport.Status.GENERATING ->
            Note(t("正在生成报告..."))

          report.status == MemoryRepairReport.Status.FAILED ->
            Note(t("生成失败:{0};记忆不受影响,可以单独重试。", reportErrorText(report)))

          report.status == MemoryRepairReport.Status.DONE ->
            Note(report.text.ifBlank { t("无需调整") })
        }
        if (report != null && MemoryRepairReport.Status.canGenerate(report.status)) {
          TextButton(enabled = !busy && keys.isNotEmpty(), onClick = { generateReport() }) {
            Text(if (report.status == MemoryRepairReport.Status.FAILED) t("重试") else t("生成报告"), fontSize = 12.sp)
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(t("报告档位:"), fontSize = 12.sp, color = AppTheme.colors.textSecondary)
          TextButton(
            enabled = !busy,
            onClick = {
              MemoryRepairReportSetting.set(context, MemoryRepairReportSetting.ASK)
              reportMode = MemoryRepairReportSetting.ASK
            },
          ) { Text((if (reportMode == MemoryRepairReportSetting.ASK) "✓ " else "") + t("每次询问"), fontSize = 12.sp) }
          TextButton(
            enabled = !busy,
            onClick = {
              MemoryRepairReportSetting.set(context, MemoryRepairReportSetting.ALWAYS)
              reportMode = MemoryRepairReportSetting.ALWAYS
            },
          ) { Text((if (reportMode == MemoryRepairReportSetting.ALWAYS) "✓ " else "") + t("总是生成"), fontSize = 12.sp) }
        }
        Note(t("每次询问:修复前问一次;总是生成:修复成功后直接生成一份报告(多一次模型请求,计入上面的预计费用)。"))

        if (busy) {
          FakeProgressBar(bar)
          if (rebuilding) {
            Note(
              t(
                "进度条只是示意:修复要发几十次请求,真实进度看上面的计数,长会话可能要几分钟。"
              )
            )
          }
        }
        progress?.let { Note(it) }
        result?.let { Note(it) }

        // 加载动画:两个等大蓝色波浪圆环,放在弹窗内容右下角(不新增全屏层)
        if (busy) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            WaveRings()
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        enabled = ready,
        onClick = {
          // 档位「每次询问」:先弹三选一(拒绝 / 仅一次 / 总是);「总是生成」直接带报告开始
          if (MemoryRepairReportSetting.mode == MemoryRepairReportSetting.ALWAYS) {
            beginRebuild(withReport = true)
          } else {
            askReport = true
          }
        },
      ) { Text(if (busy) t("重建中...") else t("备份并重建")) }
    },
    dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text(t("关闭")) } },
  )

  // 三选一:报告会额外产生一次模型请求。未选择(点遮罩 / 返回)就什么都不做 —— 下次进来还会再弹。
  if (askReport) {
    val askCost = if (key != null) {
      MemoryRepairReport.estimateCost(priceConfig, key.model, current?.reportInputTokens ?: 0)
    } else 0.0
    AlertDialog(
      onDismissRequest = { askReport = false },
      title = { Text(t("要生成修复报告吗")) },
      text = {
        Column(Modifier.fillMaxWidth()) {
          Note(
            t(
              "报告会用这次的 API KEY 与同一个模型,对整理前后的记忆做一次对比说明;" +
                "它只读整理前后的快照,不会改动记忆库。"
            )
          )
          Note(t("报告会额外产生一次模型请求,预计费用约 {0}。", UsageFmt.money(askCost, priceConfig)))
        }
      },
      confirmButton = {
        Row {
          TextButton(onClick = { askReport = false; beginRebuild(withReport = false) }) { Text(t("拒绝")) }
          TextButton(onClick = { askReport = false; beginRebuild(withReport = true) }) { Text(t("仅一次")) }
          TextButton(
            onClick = {
              MemoryRepairReportSetting.set(context, MemoryRepairReportSetting.ALWAYS)
              reportMode = MemoryRepairReportSetting.ALWAYS
              askReport = false
              beginRebuild(withReport = true)
            },
          ) { Text(t("总是")) }
        }
      },
      dismissButton = {},
    )
  }

  // 二次确认:恢复会覆盖当前记忆(上面 restore 里会先给当前记忆存一份备份,但要先说清楚)
  val restoreTarget = pendingRestore
  if (restoreTarget != null) {
    AlertDialog(
      onDismissRequest = { if (!busy) pendingRestore = null },
      title = { Text(t("要恢复这份备份吗")) },
      text = {
        Column(Modifier.fillMaxWidth()) {
          Note(backupLabel(restoreTarget))
          Note(
            t(
              "恢复会把当前记忆整个换成这份备份(微总结 ×{0} / 大总结 ×{1} / 滚动状态)。" +
                "恢复前会先把当前记忆另存一份备份,点错了还能再恢复回来。",
              restoreTarget.backup?.micros?.size ?: 0,
              restoreTarget.backup?.nodes?.size ?: 0,
            ),
          )
        }
      },
      confirmButton = {
        TextButton(
          enabled = !busy,
          onClick = {
            pendingRestore = null
            restore(restoreTarget)
          },
        ) { Text(t("恢复这份备份")) }
      },
      dismissButton = { TextButton(onClick = { pendingRestore = null }, enabled = !busy) { Text(t("取消")) } },
    )
  }
}

/**
 * 加载动画(U3-3):两个**等大**的蓝色波浪圆环,同速转动、初始相位差 180°。
 *
 * 动画状态只活在 Canvas 内部([rememberInfiniteTransition] 的读数只在绘制阶段用)——
 * 不会把整页拖着每帧重组。尺寸 64dp(在 56~72dp 的约定区间里),没有新增全屏层。
 */
@Composable
private fun WaveRings(modifier: Modifier = Modifier) {
  val blue = AppTheme.colors.iconCurrent
  val transition = rememberInfiniteTransition(label = "wave-rings")
  val phase by transition.animateFloat(
    initialValue = 0f,
    targetValue = (2 * PI).toFloat(),
    animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
    label = "wave-phase",
  )
  Canvas(modifier.size(64.dp)) {
    val strokeWidth = 3.dp.toPx()
    val center = Offset(size.width / 2f, size.height / 2f)
    val radius = size.minDimension / 2f - strokeWidth
    val amplitude = radius * 0.14f
    val style = Stroke(width = strokeWidth)
    drawPath(waveRing(center, radius, amplitude, phase), color = blue, style = style)
    // 第二个环:同样大小、同样速度,只是相位差半个周期
    drawPath(waveRing(center, radius, amplitude, phase + PI.toFloat()), color = blue, style = style)
  }
}

/** 一条闭合的波浪圆环路径:半径沿圆周做正弦起伏。 */
private fun waveRing(center: Offset, radius: Float, amplitude: Float, phase: Float): Path {
  val path = Path()
  val waves = 5
  val steps = 180
  for (i in 0..steps) {
    val t = (i.toFloat() / steps) * (2 * PI).toFloat()
    val r = radius - amplitude + amplitude * sin(waves * t + phase)
    val x = center.x + r * cos(t)
    val y = center.y + r * sin(t)
    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
  }
  path.close()
  return path
}

/** 报告失败的那句原因:失败码在数据层,句子在这里按当前语言拼。 */
private fun reportErrorText(state: MemoryRepairReport.State): String = when (state.error) {
  MemoryRepairReport.ERR_SNAPSHOT -> t("整理前后的快照读不出来")
  "empty" -> t("没有可用的快照内容")
  "invalidkey" -> t("API KEY、模型名或接口地址无效")
  "insecure" -> t("仅支持 HTTPS,以保护 API KEY 和聊天记录不被明文泄露")
  "incomplete" -> t("模型返回不完整或为空,已作废")
  "transport" -> state.errorDetail.ifBlank { t("未知错误") }
  else -> t("未知错误")
}

/**
 * 重建失败的那句话。
 *
 * 数据层只给 [MemoryRepair.Outcome.FailReason](哪一类失败 + 涉及哪一段),句子在这里按当前语言拼
 * —— 否则英文界面会直接露出一整句中文。每一种失败都要明确「记忆有没有被改动」:
 * 这是花了几十次请求之后用户最想知道的一件事。
 */
private fun failText(fail: MemoryRepair.Outcome.Fail): String =
  when (fail.reason) {
    MemoryRepair.Outcome.FailReason.PipelineBusy ->
      t("已有总结在跑,记忆修复没有开始(记忆未改动);等它结束再点一次")

    MemoryRepair.Outcome.FailReason.BackupFailed ->
      t("备份失败,未开始重建:{0}(记忆未改动)", fail.detail ?: t("未知错误"))

    MemoryRepair.Outcome.FailReason.BackupWriteFailed ->
      t("备份写盘失败,未开始重建:{0}(记忆未改动)", fail.detail ?: t("未知错误"))

    MemoryRepair.Outcome.FailReason.ChatChanged ->
      t("重建期间聊天记录变了(新增 / 删除 / 回滚),已中止,记忆未改动")

    MemoryRepair.Outcome.FailReason.MicroFailed ->
      t("第 {0}-{1} 轮重建失败:{2};已中止,记忆未改动", fail.fromRound, fail.toRound, draftText(fail.draft))

    MemoryRepair.Outcome.FailReason.MicroUnusable ->
      t(
        "第 {0}-{1} 轮返回的正文不可用(清洗后汉字不足 {2} 个),已中止,记忆未改动",
        fail.fromRound, fail.toRound, NodeSummarizer.MIN_CJK_CHARS,
      )

    MemoryRepair.Outcome.FailReason.NodeFailed ->
      t("第 {0}-{1} 轮的大总结失败:{2};已中止,记忆未改动", fail.fromRound, fail.toRound, draftText(fail.draft))

    MemoryRepair.Outcome.FailReason.NodeUnusable ->
      t(
        "第 {0}-{1} 轮的大总结不可用(清洗后汉字不足 {2} 个),已中止,记忆未改动",
        fail.fromRound, fail.toRound, NodeSummarizer.MIN_CJK_CHARS,
      )

    MemoryRepair.Outcome.FailReason.CommitFailed ->
      t("写库失败,记忆未改动:{0}", fail.detail ?: t("未知错误"))
  }

/** 请求层的失败原因;网络与服务商的原文照抄([MemoryRepairDraft.Result.Fail.Reason.Transport])。 */
private fun draftText(fail: MemoryRepairDraft.Result.Fail?): String = when (fail?.reason) {
  null -> t("未知错误")
  MemoryRepairDraft.Result.Fail.Reason.Empty -> t("没有可重建的内容")
  MemoryRepairDraft.Result.Fail.Reason.InvalidKey -> t("API KEY、模型名或接口地址无效")
  MemoryRepairDraft.Result.Fail.Reason.Insecure ->
    t("仅支持 HTTPS,以保护 API KEY 和聊天记录不被明文泄露")

  MemoryRepairDraft.Result.Fail.Reason.Incomplete -> t("模型返回不完整或不是约定的 JSON,已作废")
  MemoryRepairDraft.Result.Fail.Reason.Transport -> fail.detail ?: t("未知错误")
}

/** 这个角色当前的会话消息条数:重建期间用它判断「聊天记录有没有被改过」。 */
private fun chatCount(context: Context, friendId: String): Int =
  ChatStore.load(context)?.firstOrNull { it.friend.id == friendId }?.msgs?.size ?: 0

/** 一行备份的说明:时间 + 条数(读不出来就说读不出来,不假装有内容)。 */
private fun backupLabel(row: BackupRow): String {
  val backup = row.backup ?: run {
    val stamp = row.file.name.substringAfterLast('-').removeSuffix(".json").toLongOrNull()
    return t("{0} · 文件读不出来", stamp?.let { TimeManager.formatMinute(it) } ?: row.file.name)
  }
  return t(
    "{0} · {1} 条微总结 / {2} 条大总结",
    TimeManager.formatMinute(backup.createdAt), backup.micros.size, backup.nodes.size,
  )
}

/**
 * 示意进度条:**故意是假的**。
 *
 * 修复的每次请求耗时差得很远(输入长短、服务商快慢),按「已完成/总数」直接画会让滚动卡在
 * 一个值上很久(看起来像卡死),所以这里只画「还在动」。真正的进度靠上面那行「第几 / 共几」
 * 计数与分阶段文字,不靠这条条子。
 */
@Composable
private fun FakeProgressBar(value: Float) {
  LinearProgressIndicator(
    progress = value.coerceIn(0f, 1f),
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
  )
}

/** 段落小标题。 */
@Composable
private fun Section(title: String) {
  Text(
    title,
    Modifier.padding(top = 10.dp, bottom = 2.dp),
    fontSize = 13.sp,
    fontWeight = FontWeight.Medium,
    color = AppTheme.colors.textPrimary,
  )
}

/** 一段说明文字(次要色、小字)。 */
@Composable
private fun Note(text: String) {
  Text(
    text,
    Modifier.padding(top = 2.dp),
    fontSize = 12.sp,
    color = AppTheme.colors.textSecondary,
  )
}
