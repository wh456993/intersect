package com.reimei.intersect.data.memory

import android.content.Context
import androidx.room.withTransaction
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.ApiUsage
import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.ChatStore
import com.reimei.intersect.data.MemoryRounds
import com.reimei.intersect.data.MemoryStore
import com.reimei.intersect.data.Msg
import com.reimei.intersect.data.PriceConfig
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.data.TimeManager
import com.reimei.intersect.data.TokenEstimator
import com.reimei.intersect.data.UsageLog
import com.reimei.intersect.data.UsageCharacters
import com.reimei.intersect.data.UsageModelRole
import com.reimei.intersect.data.UsageProviders
import com.reimei.intersect.search.SearchIndexer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 记忆修复:按现有聊天记录**全量重建**这个角色的记忆库。
 *
 * 一条流水线,每一步都不可跳过(与需求给的顺序一致):
 *
 * ```
 * 计数器 / 手动触发 → 算输入量 + 估价格 → 用户确认(选模型)→ 数据备份
 *   → 提示词 → 拼接 → 模型 → JSON → 解译 → 替换
 * ```
 *
 * 三条硬约束:
 * 1. **花钱的活只在用户点下确认之后发生**。计数器([Status.suggested])只负责在界面上提示
 *    「落后了多少轮」,不会自己发请求 —— 一次重建是几十次调用,不能自动花。
 * 2. **先备份再动库**。备份是 memory.db 里这个角色三张表的完整快照(JSON 落盘,
 *    保留最近 [MAX_BACKUPS] 份),[restore] 能把它们原样写回去。备份写不出来就不开始重建。
 * 3. **要么整批替换,要么一点不动**。所有请求都在内存里攒齐、全部校验通过之后,
 *    才在一个事务里删掉旧的微总结/大总结并写入新的;中途任何一次失败(模型格式不对、
 *    正文洗不出中文、聊天记录在重建期间变了)都直接中止,库里的旧记忆原样保留。
 *
 * 重建用的是**现有流水线的粒度**([MemoryPipeline.MICRO_EVERY_ROUNDS] 轮一条微总结、
 * 每 [MemoryPipeline.MICRO_PER_NODE] 条微总结一条大总结),而不是把整段历史塞进一次请求 ——
 * 长会话一次请求必然超出上下文窗口,而分批还能沿用实时总结那套已验证的截断与清洗纪律。
 *
 * 滚动状态([RollingMetaEntity],即好感 / 生命 / 饥饿 / 时间 / 地点)属于**当前状态**,
 * 不是历史记忆:重建不动它,页面文案里也明说这一点。
 */
object MemoryRepair {

  /** 每个角色留多少份备份。多了没意义:修复是低频操作,留几份够回滚。 */
  const val MAX_BACKUPS = 5

  /** 备份目录(应用私有空间,不需要任何权限)。 */
  private const val BACKUP_DIR = "memory-repair"

  // ── 计划 ──

  /** 一次重建里的一段微总结输入。 */
  data class MicroBatch(val fromRound: Int, val toRound: Int, val rounds: List<List<Msg>>) {
    val count: Int get() = rounds.size
  }

  /** 一次重建里的一段大总结输入:[firstBatch] 是它消费的前 3 个批次的起始下标。 */
  data class NodeGroup(val fromRound: Int, val toRound: Int, val firstBatch: Int)

  /**
   * 重建计划:要发几次请求、输入多少 token、输出上限多少。纯数据,单测直接钉。
   *
   * [inputTokens] 是**估算**(本工程不引分词器,口径见 [TokenEstimator]);
   * [outputTokens] 是各次请求 `max_tokens` 之和,也就是花钱的上界。
   */
  data class Plan(
    val totalRounds: Int,
    val messageCount: Int,
    val maxTokens: Int,
    val batches: List<MicroBatch>,
    val nodes: List<NodeGroup>,
    val inputTokens: Int,
    val outputTokens: Int,
  ) {
    val calls: Int get() = batches.size + nodes.size
  }

  /**
   * 算出这次重建要做什么;没有可重建的轮次时返回 null。
   *
   * [maxTokens] 是每条微总结的正文上限(沿用记忆设置页的滑块,夹在 250~600);
   * 大总结固定 [NodeSummarizer.MAX_TOKENS]。
   */
  fun plan(messages: List<Msg>, maxTokens: Int = MicroSummarizer.MAX_TOKENS): Plan? {
    val rounds = MemoryRepairDraft.summaryRounds(messages)
    if (rounds.isEmpty()) return null
    val size = maxTokens.coerceIn(MicroSummarizer.MIN_TOKENS, MicroSummarizer.MAX_TOKENS)
    val batches = rounds.chunked(MemoryPipeline.MICRO_EVERY_ROUNDS).mapIndexed { index, chunk ->
      val from = index * MemoryPipeline.MICRO_EVERY_ROUNDS + 1
      MicroBatch(fromRound = from, toRound = from + chunk.size - 1, rounds = chunk)
    }
    val nodes = mutableListOf<NodeGroup>()
    var at = 0
    while (at + MemoryPipeline.MICRO_PER_NODE <= batches.size) {
      val group = batches.subList(at, at + MemoryPipeline.MICRO_PER_NODE)
      nodes += NodeGroup(fromRound = group.first().fromRound, toRound = group.last().toRound, firstBatch = at)
      at += MemoryPipeline.MICRO_PER_NODE
    }
    var input = 0
    batches.forEach { batch ->
      val texts = MemoryRounds.texts(batch.rounds, batch.fromRound)
      input += TokenEstimator.estimate(MemoryRepairDraft.MICRO_PROMPT) +
        TokenEstimator.estimate(MemoryRepairDraft.microUserContent(texts))
    }
    // 大总结的输入是那 3 条微总结:按每条最多 size token 估上界(此刻还没生成)
    nodes.forEach {
      input += TokenEstimator.estimate(MemoryRepairDraft.NODE_PROMPT) +
        MemoryPipeline.MICRO_PER_NODE * size + 40
    }
    val output = batches.size * MicroSummarizer.requestMaxTokens(size) +
      nodes.size * MemoryRepairDraft.NODE_REQUEST_MAX_TOKENS
    return Plan(
      totalRounds = rounds.size,
      messageCount = messages.size,
      maxTokens = size,
      batches = batches,
      nodes = nodes,
      inputTokens = input,
      outputTokens = output,
    )
  }

  /**
   * 按当前单价估这次重建的人民币花费。
   *
   * 口径与消耗统计一致([Pricing.costInCny]),按「输入全部未命中缓存、输出走满上限」算,
   * 也就是**上界**。单价未知的模型算出来是 0 —— 与统计页一样,宁可显示 0 也不编一个价。
   */
  fun estimateCost(config: PriceConfig, model: String, plan: Plan): Double =
    Pricing.costInCny(
      price = config.priceOf(model),
      promptTokens = plan.inputTokens,
      cachedTokens = 0,
      completionTokens = plan.outputTokens,
      usdToCny = config.usdToCny,
    )

  // ── 现状检测(计数器) ──

  /**
   * 这个角色的记忆现状。[behind] 是「聊天已经走到第几轮、记忆只覆盖到第几轮」的差,
   * [dirtyNodes] 是库里混进英文思考过程的大总结条数。
   *
   * 两者任一不为 0 就建议修复([suggested])—— 但**只是建议**:界面上给一行提示,
   * 点不点是用户的事(见文件头的约束 1)。
   */
  data class Status(
    val rounds: Int,
    val covered: Int,
    val micros: Int,
    val nodes: Int,
    val dirtyNodes: Int,
  ) {
    val behind: Int get() = (rounds - covered).coerceAtLeast(0)
    val suggested: Boolean get() = behind > 0 || dirtyNodes > 0
  }

  suspend fun status(context: Context, friendId: String): Status = withContext(Dispatchers.IO) {
    val rounds = messagesOf(context, friendId)?.let { MemoryRepairDraft.summaryRounds(it).size } ?: 0
    val repository = MemoryRepository.get(context)
    val covered = runCatching { repository.recentMicro(friendId, 1).firstOrNull()?.toRound ?: 0 }
      .getOrDefault(0)
    val micros = runCatching { repository.microCount(friendId) }.getOrDefault(0)
    val nodes = runCatching { repository.allNode(friendId).size }.getOrDefault(0)
    val dirty = runCatching { repository.scanDirtyNodes(friendId) }.getOrNull()
      ?.let { it.rewrites.size + it.deletes.size } ?: 0
    Status(rounds = rounds, covered = covered, micros = micros, nodes = nodes, dirtyNodes = dirty)
  }

  /** 这个角色的会话消息;找不到(比如控制台的保留 id)就是 null。 */
  fun messagesOf(context: Context, friendId: String): List<Msg>? =
    ChatStore.load(context)?.firstOrNull { it.friend.id == friendId }?.msgs?.toList()

  /** 微总结的正文上限:与流水线同一口径(记忆设置页的滑块,夹在 250~600)。 */
  fun targetTokens(context: Context, friendId: String): Int =
    runCatching { MemoryStore.load(context, friendId).targetTokens }
      .getOrDefault(MicroSummarizer.MAX_TOKENS)
      .coerceIn(MicroSummarizer.MIN_TOKENS, MicroSummarizer.MAX_TOKENS)

  // ── 备份 ──

  /** 一次修复前的备份:这个角色的微总结 / 大总结 / 滚动状态。 */
  data class Backup(
    val friendId: String,
    val createdAt: Long,
    val micros: List<MicroSummaryEntity>,
    val nodes: List<NodeSummaryEntity>,
    val rolling: RollingMetaEntity?,
    /**
     * 这次修复/快照对应的任务 id(P0-U3 加)。
     *
     * 报告状态文件里记的 taskId 与后快照里记的是同一个值 —— 报告靠它把「前后两份」
     * 对到同一次修复上。旧备份/旧快照没有这一项,读出来是空串。
     */
    val taskId: String = "",
  ) {
    val isEmpty: Boolean get() = micros.isEmpty() && nodes.isEmpty() && rolling == null
  }

  suspend fun snapshot(context: Context, friendId: String): Backup = withContext(Dispatchers.IO) {
    val repository = MemoryRepository.get(context)
    Backup(
      friendId = friendId,
      createdAt = TimeManager.nowSecond(),
      micros = repository.allMicro(friendId),
      nodes = repository.allNode(friendId),
      rolling = repository.rollingMeta(friendId),
    )
  }

  /** 备份写盘;**失败会抛异常** —— 调用方据此决定要不要开始重建。 */
  fun write(context: Context, backup: Backup): File {
    val dir = File(context.applicationContext.filesDir, BACKUP_DIR)
    if (!dir.exists() && !dir.mkdirs()) error("建不了备份目录")
    val file = File(dir, "${safeName(backup.friendId)}-${backup.createdAt}.json")
    file.writeText(toJson(backup).toString(), Charsets.UTF_8)
    // 只留最近 MAX_BACKUPS 份:备份是低频回滚用的,不是归档。
    // P0-U3:还被「待处理 / 生成中」的修复报告引用的快照**不删** —— 删了报告就没得对比。
    val protectedPaths = runCatching { MemoryRepairReport.protectedPaths(context, backup.friendId) }
      .getOrDefault(emptySet())
    files(context, backup.friendId)
      .drop(MAX_BACKUPS)
      .filter { it.absolutePath !in protectedPaths }
      .forEach { runCatching { it.delete() } }
    return file
  }

  /** 这个角色的备份文件,新的在前。 */
  fun files(context: Context, friendId: String): List<File> {
    val prefix = "${safeName(friendId)}-"
    return File(context.applicationContext.filesDir, BACKUP_DIR)
      .listFiles { file -> file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".json") }
      ?.sortedByDescending { it.name }
      ?.toList()
      .orEmpty()
  }

  /** 读一份备份;文件损坏或不是备份文件时返回 null(不抛异常)。 */
  fun read(file: File): Backup? = runCatching {
    fromJson(JSONObject(file.readText(Charsets.UTF_8)))
  }.getOrNull()

  fun toJson(backup: Backup): JSONObject = JSONObject().apply {
    put("format", 1)
    put("friendId", backup.friendId)
    put("createdAt", backup.createdAt)
    // P0-U3:taskId 把「同一份快照」和报告状态对上;没有任务的快照写空串
    put("taskId", backup.taskId)
    put("micros", JSONArray().apply {
      backup.micros.forEach { row ->
        put(JSONObject().apply {
          put("fromRound", row.fromRound)
          put("toRound", row.toRound)
          put("text", row.text)
          put("score", row.score)
          put("createdAt", row.createdAt)
          // P1-2:稳定 uid 与正文指纹一起入快照 —— 同区间沿用同一 uid,内容变了只改状态
          put("uid", uidOf(row))
          put("hash", MemoryIds.fingerprint(row.text))
        })
      }
    })
    put("nodes", JSONArray().apply {
      backup.nodes.forEach { row ->
        put(JSONObject().apply {
          put("fromRound", row.fromRound)
          put("toRound", row.toRound)
          put("text", row.text)
          put("createdAt", row.createdAt)
          put("uid", uidOf(row))
          put("hash", MemoryIds.fingerprint(row.text))
        })
      }
    })
    backup.rolling?.let { row ->
      put("rolling", JSONObject().apply {
        put("favorability", row.favorability)
        put("health", row.health)
        put("hunger", row.hunger)
        put("timeText", row.timeText)
        put("location", row.location)
        put("others", row.others)
        put("updatedAt", row.updatedAt)
      })
    }
  }

  /** 解析备份;[friendId] 缺失或为空就是非法备份。 */
  fun fromJson(obj: JSONObject): Backup? {
    val friendId = obj.optString("friendId").takeIf { it.isNotBlank() } ?: return null
    val micros = (0 until (obj.optJSONArray("micros")?.length() ?: 0)).mapNotNull { index ->
      obj.optJSONArray("micros")?.optJSONObject(index)?.let { item ->
        val text = item.optString("text")
        if (text.isBlank()) return@let null
        MicroSummaryEntity(
          friendId = friendId,
          fromRound = item.optInt("fromRound"),
          toRound = item.optInt("toRound"),
          text = text,
          score = item.optInt("score", MicroSummarizer.SCORE_DEFAULT),
          createdAt = item.optLong("createdAt"),
          // 旧备份(没存 uid / hash)按同一套规则现算,不报错
          uid = item.optString("uid").ifBlank {
            MemoryIds.microUid(friendId, item.optInt("fromRound"), item.optInt("toRound"))
          },
          st = MemoryState.NEW,
          src = MemoryState.SRC_MICRO,
          chg = MemoryState.CHG_TEXT,
          hash = item.optString("hash").ifBlank { MemoryIds.fingerprint(text) },
        )
      }
    }
    val nodes = (0 until (obj.optJSONArray("nodes")?.length() ?: 0)).mapNotNull { index ->
      obj.optJSONArray("nodes")?.optJSONObject(index)?.let { item ->
        val text = item.optString("text")
        if (text.isBlank()) return@let null
        NodeSummaryEntity(
          friendId = friendId,
          fromRound = item.optInt("fromRound"),
          toRound = item.optInt("toRound"),
          text = text,
          createdAt = item.optLong("createdAt"),
          uid = item.optString("uid").ifBlank {
            MemoryIds.nodeUid(friendId, item.optInt("fromRound"), item.optInt("toRound"))
          },
          st = MemoryState.NEW,
          src = MemoryState.SRC_NODE,
          chg = MemoryState.CHG_TEXT,
          hash = item.optString("hash").ifBlank { MemoryIds.fingerprint(text) },
        )
      }
    }
    val rolling = obj.optJSONObject("rolling")?.let { item ->
      RollingMetaEntity(
        friendId = friendId,
        favorability = item.optInt("favorability"),
        health = item.optInt("health"),
        hunger = item.optInt("hunger"),
        timeText = item.optString("timeText"),
        location = item.optString("location"),
        others = item.optString("others").ifBlank { "{}" },
        updatedAt = item.optLong("updatedAt"),
      )
    }
    return Backup(friendId, obj.optLong("createdAt"), micros, nodes, rolling, obj.optString("taskId"))
  }

  /**
   * 把一份备份写回库(整表替换这个角色的三张表)。返回 false 表示写库出错。
   *
   * [friendId] 必须与备份里记的角色一致:备份文件名可以被随便改,但**不能**拿 A 的备份
   * 去覆盖 B 的记忆 —— 那等于凭空删掉另一个角色的全部记忆。
   */
  suspend fun restore(context: Context, friendId: String, backup: Backup): Boolean = withContext(Dispatchers.IO) {
    if (backup.friendId != friendId) return@withContext false
    val ok = runCatching {
      val db = MemoryDb.getInstance(context.applicationContext)
      db.withTransaction {
        val dao = db.memory()
        dao.deleteMicro(backup.friendId)
        dao.deleteNode(backup.friendId)
        backup.micros.forEach { dao.insertMicro(normalizeMicro(it, backup.friendId)) }
        backup.nodes.forEach { dao.insertNode(normalizeNode(it, backup.friendId)) }
        backup.rolling?.let { dao.upsertRollingMeta(it) }
        // P2:整表写回之后,清掉这个角色已经失效的权重行(uid 不再对应任何有效总结)
        dao.pruneWeights(backup.friendId)
      }
    }.isSuccess
    // 恢复也是不可逆操作(覆盖当前记忆),与重建一样留痕
    if (ok) {
      // 恢复回来的行全部置 NEW + TXT:库里内容与向量索引已对不上,得让回填重新对一遍
      runCatching { SearchIndexer.scheduleOnce(context.applicationContext) }
      // 覆盖掉了记忆,手上那份还没生成的修复报告(前后快照)已经失去对照意义 → 清掉
      runCatching { MemoryRepairReport.clear(context.applicationContext, friendId) }
      BugLog.log(
        "总结",
        "记忆修复:恢复备份 friend=$friendId · ${backup.micros.size} 条微总结 + " +
          "${backup.nodes.size} 条大总结 · 备份时间 ${backup.createdAt}",
      )
    }
    ok
  }

  // ── 重建 ──

  /**
   * 进度:已经完成 [done] 次调用,共 [total] 次;[stage] 说明这一段是微总结还是大总结,
   * 覆盖第 [fromRound]~[toRound] 轮。
   *
   * 这里**不拼好整句**交给界面:界面要按当前语言显示(见 `i18n/t`),数据层拼中文会让英文界面
   * 露出一整句中文。所以只给结构化字段,文案由调用方组合。
   */
  data class Progress(
    val done: Int,
    val total: Int,
    val stage: Stage,
    val fromRound: Int,
    val toRound: Int,
  ) {
    enum class Stage { Micro, Node }
  }

  sealed class Outcome {
    data class Ok(
      val micros: Int,
      val nodes: Int,
      val calls: Int,
      val promptTokens: Int,
      val completionTokens: Int,
      val backup: File,
      /** P0-U3 修复后快照(报告拿它当「整理后」那一半);写不出来时为 null,报告就生成不了。 */
      val after: File? = null,
      /** 这次修复的任务 id(报告状态文件里记的是同一个值)。 */
      val taskId: String = "",
    ) : Outcome()

    /**
     * 失败。**不拼整句**:[reason] 说明是哪一种失败,句子由界面按当前语言组合
     * (与 [Progress] 同一条纪律)。[fromRound] / [toRound] 供「第几轮失败」用,
     * [draft] 是请求层的失败原因(要再翻一次),[detail] 是异常 / 数据库的原始说明。
     *
     * [backup] 非 null 表示已经开始(备份已写好)但后来失败,库里的记忆仍然是旧的。
     */
    data class Fail(
      val reason: FailReason,
      val fromRound: Int = 0,
      val toRound: Int = 0,
      val draft: MemoryRepairDraft.Result.Fail? = null,
      val detail: String? = null,
      val backup: File? = null,
    ) : Outcome()

    /** 失败的种类:界面据此挑一句本地化文案,不靠字符串匹配。 */
    enum class FailReason {
      /** 已有总结在跑,连闸都没来得及关;记忆一点没动。 */
      PipelineBusy,

      /** 读库做备份失败。 */
      BackupFailed,

      /** 备份写盘失败。 */
      BackupWriteFailed,

      /** 重建期间聊天记录变了(新增 / 删除 / 回滚)。 */
      ChatChanged,

      /** 某一段微总结的请求失败。 */
      MicroFailed,

      /** 某一段微总结的正文脏得不能用(清洗后汉字不足)。 */
      MicroUnusable,

      /** 某一组大总结的请求失败。 */
      NodeFailed,

      /** 某一组大总结的正文脏得不能用(清洗后汉字不足)。 */
      NodeUnusable,

      /** 最后整表替换时写库失败。 */
      CommitFailed,
    }
  }

  /**
   * 执行一次全量重建。
   *
   * [messageCount] 在开始前与每次调用前后各读一次:期间用户发了新消息、删了消息或回滚过
   * (条数变了),这次重建就整批作废 —— 用「旧快照」换掉「新记忆」比不修复糟得多。
   *
   * 开工第一件事是**强行暂停这个角色的总结流水线**([MemoryPipeline.pauseForRepair]):
   * 重建最后要整表替换,期间自动 / 手动总结若写进一条微总结,那条要么被覆盖(白花钱),
   * 要么把水位留在半路。已经有总结在跑就不开始 —— 这份代码不做并发,让用户过一会儿再点。
   * 暂停一定在 finally 里放开,失败时流水线照常恢复。
   *
   * [onProgress] 在 IO 线程回调,调用方自己切回主线程更新界面。
   */
  suspend fun rebuild(
    context: Context,
    friendId: String,
    apiKey: ApiKey,
    plan: Plan,
    messageCount: () -> Int,
    onProgress: (Progress) -> Unit = {},
  ): Outcome {
    if (!MemoryPipeline.pauseForRepair(friendId)) {
      return Outcome.Fail(Outcome.FailReason.PipelineBusy)
    }
    try {
      return rebuildPaused(context, friendId, apiKey, plan, messageCount, onProgress)
    } finally {
      MemoryPipeline.resumeForRepair(friendId)
    }
  }

  /** 流水线已暂停之后的真正重建体(备份 → 逐批请求 → 事务替换),见 [rebuild]。 */
  private suspend fun rebuildPaused(
    context: Context,
    friendId: String,
    apiKey: ApiKey,
    plan: Plan,
    messageCount: () -> Int,
    onProgress: (Progress) -> Unit = {},
  ): Outcome = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val snapshotCount = messageCount()
    // P0-U3:这次修复的任务 id —— 修复后快照与报告状态文件都记它,靠它把前后两份对起来
    val taskId = java.util.UUID.randomUUID().toString()

    // 1) 先备份:备份写不出来就一步都不做
    val backup = runCatching { snapshot(appContext, friendId) }.getOrElse { error ->
      return@withContext Outcome.Fail(
        Outcome.FailReason.BackupFailed,
        detail = error.message ?: "未知错误",
      )
    }
    val backupFile = runCatching { write(appContext, backup) }.getOrElse { error ->
      return@withContext Outcome.Fail(
        Outcome.FailReason.BackupWriteFailed,
        detail = error.message ?: "未知错误",
      )
    }

    val total = plan.calls
    var done = 0
    var promptTokens = 0
    var completionTokens = 0
    val micros = mutableListOf<MicroSummaryEntity>()

    fun recordUsage(usage: ApiUsage?) {
      if (usage != null) {
        promptTokens += usage.promptTokens
        completionTokens += usage.completionTokens
      }
    }

    val requestUsage = MemoryRequestUsage(appContext, apiKey, friendId, UsageModelRole.MEMORY_REPAIR)

    // 2) 逐批重建微总结(内存里攒着,不落库)
    plan.batches.forEach { batch ->
      if (messageCount() != snapshotCount) {
        return@withContext Outcome.Fail(Outcome.FailReason.ChatChanged, backup = backupFile)
      }
      val texts = MemoryRounds.texts(batch.rounds, batch.fromRound)
      when (
        val result = MemoryRepairDraft.call(
          apiKey = apiKey,
          prompt = MemoryRepairDraft.MICRO_PROMPT,
          userContent = MemoryRepairDraft.microUserContent(texts),
          expectedSegments = batch.count,
          maxTokens = MicroSummarizer.requestMaxTokens(plan.maxTokens),
          onRequestResult = requestUsage::result,
          onRequestCancelled = requestUsage::cancelled,
        )
      ) {
        is MemoryRepairDraft.Result.Fail -> return@withContext Outcome.Fail(
          Outcome.FailReason.MicroFailed,
          fromRound = batch.fromRound,
          toRound = batch.toRound,
          draft = result,
          backup = backupFile,
        )

        is MemoryRepairDraft.Result.Ok -> {
          recordUsage(result.usage)
          val text = NodeSummarizer.sanitize(result.draft.summary)
          if (!NodeSummarizer.isBodyUsable(text)) {
            return@withContext Outcome.Fail(
              Outcome.FailReason.MicroUnusable,
              fromRound = batch.fromRound,
              toRound = batch.toRound,
              backup = backupFile,
            )
          }
          micros += MemoryRepository.newMicro(
            friendId = friendId,
            fromRound = batch.fromRound,
            toRound = batch.toRound,
            text = TokenEstimator.truncate(text, plan.maxTokens),
            score = result.draft.score.coerceIn(0, 100),
            createdAt = TimeManager.nowSecond(),
          )
        }
      }
      done++
      onProgress(Progress(done, total, Progress.Stage.Micro, batch.fromRound, batch.toRound))
    }

    // 3) 每 3 条微总结压一条主线大总结
    val nodes = mutableListOf<NodeSummaryEntity>()
    plan.nodes.forEach { group ->
      if (messageCount() != snapshotCount) {
        return@withContext Outcome.Fail(Outcome.FailReason.ChatChanged, backup = backupFile)
      }
      val source = micros.subList(group.firstBatch, group.firstBatch + MemoryPipeline.MICRO_PER_NODE)
      when (
        val result = MemoryRepairDraft.call(
          apiKey = apiKey,
          prompt = MemoryRepairDraft.NODE_PROMPT,
          userContent = MemoryRepairDraft.nodeUserContent(source.map { it.text }),
          expectedSegments = source.size,
          maxTokens = MemoryRepairDraft.NODE_REQUEST_MAX_TOKENS,
          onRequestResult = requestUsage::result,
          onRequestCancelled = requestUsage::cancelled,
        )
      ) {
        is MemoryRepairDraft.Result.Fail -> return@withContext Outcome.Fail(
          Outcome.FailReason.NodeFailed,
          fromRound = group.fromRound,
          toRound = group.toRound,
          draft = result,
          backup = backupFile,
        )

        is MemoryRepairDraft.Result.Ok -> {
          recordUsage(result.usage)
          val text = NodeSummarizer.sanitize(result.draft.summary)
          if (!NodeSummarizer.isBodyUsable(text)) {
            return@withContext Outcome.Fail(
              Outcome.FailReason.NodeUnusable,
              fromRound = group.fromRound,
              toRound = group.toRound,
              backup = backupFile,
            )
          }
          nodes += MemoryRepository.newNode(
            friendId = friendId,
            fromRound = group.fromRound,
            toRound = group.toRound,
            text = TokenEstimator.truncate(text, NodeSummarizer.MAX_TOKENS),
            createdAt = TimeManager.nowSecond(),
          )
        }
      }
      done++
      onProgress(Progress(done, total, Progress.Stage.Node, group.fromRound, group.toRound))
    }

    // 4) 全部通过之后才一次性替换(事务:旧的删掉 + 新的写入,中间不会留下半套记忆)
    if (messageCount() != snapshotCount) {
      return@withContext Outcome.Fail(Outcome.FailReason.ChatChanged, backup = backupFile)
    }
    runCatching { replaceAll(appContext, friendId, micros, nodes) }.getOrElse { error ->
      return@withContext Outcome.Fail(
        Outcome.FailReason.CommitFailed,
        detail = error.message ?: "未知错误",
        backup = backupFile,
      )
    }
    BugLog.log(
      "总结",
      "记忆修复:全量重建 friend=$friendId · ${micros.size} 条微总结 + ${nodes.size} 条大总结 · " +
        "调用 $done 次 · 备份 ${backupFile.name}",
    )
    // 修复后快照(P0-U3):写进 memory-repair/after/ 子目录 —— 不进备份列表、不参与轮转。
    // 写不出来不当失败:修复本身已经提交,只是之后报告没法生成(状态会停在「无待处理」)。
    val afterFile = runCatching {
      MemoryRepairReport.writeAfter(appContext, snapshot(appContext, friendId), taskId)
    }.getOrNull()
    Outcome.Ok(micros.size, nodes.size, done, promptTokens, completionTokens, backupFile, afterFile, taskId)
  }

  /**
   * 事务性替换这个角色的微总结与大总结(滚动状态不动)。
   *
   * P1-2 —— 不再是「删表重写」,而是**按 uid 对齐**:
   * - 同 uid 且指纹相同:一行不改(不白重算向量);
   * - 同 uid 但指纹不同:就地改写正文并置 `MOD` / `TXT`;
   * - 新 uid:插入并置 `NEW`;
   * - 旧库里有、新结果里没了的 uid:立墓碑(`DEL`),不物理删 —— 向量要等回填清。
   *
   * 事务提交后再排一次索引回填(还是充电 + 息屏才跑,不抢前台)。
   */
  private suspend fun replaceAll(
    context: Context,
    friendId: String,
    micros: List<MicroSummaryEntity>,
    nodes: List<NodeSummaryEntity>,
  ) {
    val db = MemoryDb.getInstance(context)
    db.withTransaction {
      val dao = db.memory()

      val oldMicros = dao.allMicroWithTombstones(friendId).associateBy { uidOf(it) }
      val newMicroUids = micros.map { uidOf(it) }.toSet()
      for (row in micros) {
        val uid = uidOf(row)
        val hash = MemoryIds.fingerprint(row.text)
        val old = oldMicros[uid]
        val plan = MemoryState.planFor(
          old?.let { MemoryState.RowKey(uid, it.hash, it.st, it.chg) }, hash
        )
        when {
          old == null -> dao.insertMicro(
            row.copy(
              id = 0, uid = uid, hash = hash,
              st = plan.state, src = MemoryState.SRC_MICRO, chg = plan.change,
            )
          )
          // 内容变了,或者这一行本来立了墓碑、现在又被重新总结出来 → 就地改写,id 不变
          plan.state == MemoryState.MOD || old.st == MemoryState.DEL -> dao.updateMicroByUid(
            uid = uid,
            text = row.text,
            score = row.score,
            createdAt = row.createdAt,
            hash = hash,
            st = if (old.st == MemoryState.DEL) MemoryState.NEW else plan.state,
            chg = if (old.st == MemoryState.DEL) MemoryState.CHG_NONE else plan.change,
            src = MemoryState.SRC_MICRO,
          )
          // 同 uid 同指纹:原样不动,不白重算向量
          else -> Unit
        }
      }
      for (uid in MemoryState.tombstones(
        oldMicros.values.map { MemoryState.RowKey(uidOf(it), it.hash, it.st, it.chg) },
        newMicroUids,
      )) {
        dao.markMicroDeleted(uid)
      }

      val oldNodes = dao.allNodeWithTombstones(friendId).associateBy { uidOf(it) }
      val newNodesUids = nodes.map { uidOf(it) }.toSet()
      for (row in nodes) {
        val uid = uidOf(row)
        val hash = MemoryIds.fingerprint(row.text)
        val old = oldNodes[uid]
        val plan = MemoryState.planFor(
          old?.let { MemoryState.RowKey(uid, it.hash, it.st, it.chg) }, hash
        )
        when {
          old == null -> dao.insertNode(
            row.copy(
              id = 0, uid = uid, hash = hash,
              st = plan.state, src = MemoryState.SRC_NODE, chg = plan.change,
            )
          )
          plan.state == MemoryState.MOD || old.st == MemoryState.DEL -> dao.updateNodeByUid(
            uid = uid,
            text = row.text,
            createdAt = row.createdAt,
            hash = hash,
            st = if (old.st == MemoryState.DEL) MemoryState.NEW else plan.state,
            chg = if (old.st == MemoryState.DEL) MemoryState.CHG_NONE else plan.change,
            src = MemoryState.SRC_NODE,
          )
          else -> Unit
        }
      }
      for (uid in MemoryState.tombstones(
        oldNodes.values.map { MemoryState.RowKey(uidOf(it), it.hash, it.st, it.chg) },
        newNodesUids,
      )) {
        dao.markNodeDeleted(uid)
      }
      // P2:新结果里已经没有的区间立了墓碑,它们对应的权重行也就失效了 —— 同一事务里清掉
      dao.pruneWeights(friendId)
    }
    // 事务提了才排回填:回填会重算 MOD / NEW 的向量,并在收尾时物理删墓碑
    runCatching { SearchIndexer.scheduleOnce(context) }
  }

  /** 摘要行的 uid:旧行(迁移前 / 老备份)可能没存 uid,按同一套规则现拼。 */
  private fun uidOf(row: MicroSummaryEntity): String =
    row.uid.ifBlank { MemoryIds.microUid(row.friendId, row.fromRound, row.toRound) }

  private fun uidOf(row: NodeSummaryEntity): String =
    row.uid.ifBlank { MemoryIds.nodeUid(row.friendId, row.fromRound, row.toRound) }

  /** 写回库之前把一行微总结归一化:去 id、补 uid / 指纹、状态置 NEW + TXT。 */
  private fun normalizeMicro(row: MicroSummaryEntity, friendId: String): MicroSummaryEntity = row.copy(
    id = 0,
    friendId = friendId,
    uid = MemoryIds.microUid(friendId, row.fromRound, row.toRound),
    st = MemoryState.NEW,
    src = MemoryState.SRC_MICRO,
    chg = MemoryState.CHG_TEXT,
    hash = MemoryIds.fingerprint(row.text),
  )

  /** 同 [normalizeMicro],大总结版。 */
  private fun normalizeNode(row: NodeSummaryEntity, friendId: String): NodeSummaryEntity = row.copy(
    id = 0,
    friendId = friendId,
    uid = MemoryIds.nodeUid(friendId, row.fromRound, row.toRound),
    st = MemoryState.NEW,
    src = MemoryState.SRC_NODE,
    chg = MemoryState.CHG_TEXT,
    hash = MemoryIds.fingerprint(row.text),
  )

  /** 文件名里只留安全字符(friendId 可能是 uid 之类,不能直接当文件名)。 */
  private fun safeName(friendId: String): String =
    friendId.map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '_' }.joinToString("")
}
