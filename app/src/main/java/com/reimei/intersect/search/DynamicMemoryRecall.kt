package com.reimei.intersect.search

import android.content.Context
import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.TokenEstimator
import com.reimei.intersect.data.memory.MemoryRepository
import com.reimei.intersect.data.memory.MemoryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 动态记忆召回(P1)—— 每次发消息前,用**这一轮的输入**去向量库里捞相关的旧总结。
 *
 * 链路:混合检索([HybridSearchEngine],按 `friendId` 过滤)→ 只留 `memory_micro` / `memory_node`
 * → 拼出候选(相似度、层级、micro.score、距当前多少轮、权重表里的权重) →
 * [MemoryRanking] 排序(阈值 / 时间近因 / 层级先验 / 锚定层 / 普通层配额)→
 * [DynamicMemory] 裁到「最多 3 条、每条 240 字、总预算 1024 token」→ 拼块。
 *
 * 只读:唯一一次写是给权重表记命中([MemoryRepository.recordRecalls]) —— 那只是排序统计,
 * 不是记忆内容。**任何失败都只当「这一轮没有动态记忆」**:不发消息的前提永远不被打断。
 *
 * 诊断日志走 [BugLog](召回数、耗时、来源分布、token 占用),不给用户看。
 */
object DynamicMemoryRecall {

  /** 一次召回的结果:[texts] 直接交给 [com.reimei.intersect.data.ChatService.messages]。 */
  data class Result(
    val picks: List<DynamicMemory.Pick>,
    val block: String,
    val tokens: Int,
    val candidates: Int,
    val elapsedMs: Long,
    val sources: Map<String, Int>,
  ) {
    val texts: List<String> get() = picks.map { it.text }
  }

  /** 生产入口:自己搭引擎与仓库(向量库 / memory.db 都是进程单例)。 */
  suspend fun recall(
    context: Context,
    query: String,
    friendId: String,
    currentRound: Int,
    excludeTexts: Set<String> = emptySet(),
    limit: Int = DynamicMemory.MAX_ITEMS,
  ): Result = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val engine = HybridSearchEngine(VectorDb.getInstance(app).vectors())
    val repository = MemoryRepository.get(app)
    recall(engine, repository, query, friendId, currentRound, excludeTexts, limit)
  }

  /** 可注入的重载(引擎与仓库由调用方给,便于将来接测试替身)。 */
  suspend fun recall(
    engine: SearchEngine,
    repository: MemoryRepository,
    query: String,
    friendId: String,
    currentRound: Int,
    excludeTexts: Set<String> = emptySet(),
    limit: Int = DynamicMemory.MAX_ITEMS,
  ): Result {
    if (query.isBlank() || limit <= 0) return Result(emptyList(), "", 0, 0, 0, emptyMap())
    val started = System.currentTimeMillis()

    val hits = runCatching { engine.search(query, mapOf("friendId" to friendId)) }.getOrElse { emptyList() }
    val memoryHits = hits.filter {
      it.sourceType == MemoryState.SOURCE_MICRO || it.sourceType == MemoryState.SOURCE_NODE
    }
    if (memoryHits.isEmpty()) return Result(emptyList(), "", 0, 0, System.currentTimeMillis() - started, emptyMap())

    val micros = runCatching { repository.allMicro(friendId) }.getOrDefault(emptyList()).associateBy { it.uid }
    val nodes = runCatching { repository.allNode(friendId) }.getOrDefault(emptyList()).associateBy { it.uid }
    val weights = runCatching { repository.weights(friendId) }.getOrDefault(emptyList()).associateBy { it.uid }

    val candidates = memoryHits.mapNotNull { hit ->
      val micro = micros[hit.id]
      val node = nodes[hit.id]
      // 索引里还在、库里已经没了(墓碑或已物理删)→ 不召回;uid 对不上的老索引行也一样
      if (micro == null && node == null) return@mapNotNull null
      val toRound = micro?.toRound ?: node!!.toRound
      MemoryRanking.Candidate(
        uid = hit.id,
        text = hit.content,
        similarity = MemoryRanking.similarityOfRrf(hit.rrfScore),
        tier = if (hit.sourceType == MemoryState.SOURCE_NODE) 2 else 1,
        microScore = micro?.score,
        ageRounds = (currentRound - toRound).coerceAtLeast(0),
        weight = weights[hit.id]?.weight ?: 0.0,
        // 领域标签本轮没有可信来源:domain 留空、confidence 0 → 不偏置也不排除
      )
    }

    val ranked = MemoryRanking.rank(candidates, query, limit = limit)
    val picks = DynamicMemory.select(
      input = ranked.map {
        DynamicMemory.Pick(
          uid = it.candidate.uid,
          text = it.candidate.text,
          score = it.score,
          source = if (it.candidate.tier >= 2) MemoryState.SOURCE_NODE else MemoryState.SOURCE_MICRO,
        )
      },
      excludedTexts = excludeTexts,
      maxItems = limit,
    )
    val block = DynamicMemory.block(picks)
    val tokens = TokenEstimator.estimate(block)
    val elapsed = System.currentTimeMillis() - started
    val sources = picks.groupingBy { it.source }.eachCount()
    if (picks.isNotEmpty()) {
      // 权重表:命中的记忆记一次(只增不减;uid 消失时由 Repository / MemoryRepair 清理)
      runCatching { repository.recordRecalls(friendId, picks.map { it.uid }) }
    }
    BugLog.log(
      "检索",
      "动态记忆:召回 ${picks.size} 条 · 候选 ${candidates.size} · 检索命中 ${memoryHits.size} · " +
        "来源 $sources · token $tokens · 耗时 ${elapsed}ms"
    )
    return Result(picks, block, tokens, candidates.size, elapsed, sources)
  }
}
