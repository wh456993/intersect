package com.reimei.intersect.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.ApiKeyStore
import com.reimei.intersect.data.ChatStore
import com.reimei.intersect.data.PriceConfigStore
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.memory.MemoryPipeline
import com.reimei.intersect.data.memory.MemoryRepair
import com.reimei.intersect.data.memory.MemoryRepairDraft
import com.reimei.intersect.data.memory.NodeSummarizer
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.i18n.t
import com.reimei.intersect.ui.theme.AppTheme
import java.io.File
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
)

/**
 * 记忆修复弹窗:按现有聊天记录**全量重建**这个角色的记忆库。
 *
 * 界面顺序就是需求给的流水线:计数器(现状)→ 输入量 + 估价 → 选模型 → 用户确认 →
 * 备份 → 请求(提示词 + 拼接)→ 模型 → JSON → 解译 → 替换;任何一步失败都明确说「记忆未改动」。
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

  LaunchedEffect(friendId, tick) {
    loadError = null
    data = try {
      withContext(Dispatchers.IO) {
        val messages = MemoryRepair.messagesOf(context, friendId)
        RepairData(
          hasChat = messages != null,
          plan = messages?.let { MemoryRepair.plan(it, MemoryRepair.targetTokens(context, friendId)) },
          status = runCatching { MemoryRepair.status(context, friendId) }.getOrNull(),
          backups = MemoryRepair.files(context, friendId)
            .take(MemoryRepair.MAX_BACKUPS)
            .map { file -> BackupRow(file, MemoryRepair.read(file)) },
        )
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (e: Exception) {
      loadError = t("读取记忆现状失败:{0}", e.message ?: t("未知错误"))
      null
    }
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

        if (current != null && !current.hasChat) Note(t("没有找到这个角色的聊天记录,无法重建。"))
        if (current != null && current.hasChat && plan == null) Note(t("聊天记录里还没有可重建的轮次。"))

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
    },
    confirmButton = {
      TextButton(
        enabled = ready,
        onClick = {
          val chosen = key ?: return@TextButton
          val currentPlan = plan ?: return@TextButton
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
              if (outcome is MemoryRepair.Outcome.Ok) onChanged()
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
        },
      ) { Text(if (busy) t("重建中...") else t("备份并重建")) }
    },
    dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text(t("关闭")) } },
  )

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
