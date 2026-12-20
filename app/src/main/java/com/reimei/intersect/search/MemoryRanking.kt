package com.reimei.intersect.search

/**
 * 动态记忆的排序与阈值(P2)—— 纯函数,不碰数据库、不发请求,JVM 单测直接钉。
 *
 * **作用范围写死**:只用于「聊天请求前的动态记忆召回」这一条链路
 * ([DynamicMemoryRecall]);不改 [HybridSearchEngine] 的三路融合排序(那是通用检索 / 旧 UI
 * 搜索的排序),也不改记忆库页的展示顺序。
 *
 * 四件事:
 * 1. **阈值** = 相对相似度 + 绝对下限:低于本轮最高分 [RELATIVE_MIN] 比例的淘汰,
 *    再相对也不能低于 [ABSOLUTE_MIN] —— 防止「矮子里拔将军」把不相干的记忆召回来。
 * 2. **时间近因 + 层级先验**:越新的记忆越高分(半衰期 10 轮);大总结(主线)高于微总结(细节)。
 * 3. **权重**(`memory_weight` 的命中次数折算)与 **micro.score**(AI 给的 0~100 评分)
 *    是两个**独立**的辅助信号,各自占一小份权重,不互相顶替。
 * 4. **锚定层**:与问题共享 ≥ [PROMOTE_ANCHOR_HITS] 个不同锚点(见 [MemoryAnchors])的候选
 *    升到二级,排在普通命中之前;但普通层保留 [ORDINARY_QUOTA] 条保底配额 ——
 *    锚点命中再多也不能把普通命中挤光。
 *
 * 领域标签:只有置信度 ≥ [DOMAIN_CONFIDENCE_MIN] 且与问题领域一致时才加分;
 * 置信度低**不偏置也不排除** —— 普通记忆该不该出现只看相似度与上面的信号。
 */
object MemoryRanking {

  // ── 阈值 ──

  /** 相对相似度门槛:低于本轮最高分的这个比例 → 淘汰。 */
  const val RELATIVE_MIN = 0.55

  /** 绝对下限:相对再高也不能低于这个相似度(0~1)。 */
  const val ABSOLUTE_MIN = 0.10

  /** 升到锚定层(二级)需要命中的不同锚点数。 */
  const val PROMOTE_ANCHOR_HITS = 2

  /** 普通层保底配额:结果里至少给普通命中留这么多条(不够时按实际)。 */
  const val ORDINARY_QUOTA = 1

  /** 领域标签置信度低于这个值:不偏置、不排除。 */
  const val DOMAIN_CONFIDENCE_MIN = 0.6

  // ── 权重(基础分之和 = 1) ──

  const val W_RELATIVE = 0.55
  const val W_RECENCY = 0.15
  const val W_TIER = 0.10
  const val W_MICRO_SCORE = 0.10
  const val W_WEIGHT = 0.10

  /** 高置信度且领域一致时的加分(很小:只做微调,不改变排序的主力)。 */
  const val DOMAIN_BOOST = 0.05

  // ── 折算 ──

  /** RRF 的满格:三路都排第 1(3 × 1/(60+1)),把它折算成相似度 1.0。 */
  const val RRF_FULL = 3.0 / 61.0

  /** RRF 分 → 0..1 的相似度。 */
  fun similarityOfRrf(rrf: Double): Double = (rrf / RRF_FULL).coerceIn(0.0, 1.0)

  /** 时间近因:距离当前轮差 [ageRounds] 轮,半衰期 10 轮,值域 (0,1]。 */
  fun recencyOf(ageRounds: Int): Double = 1.0 / (1.0 + ageRounds.coerceAtLeast(0) / 10.0)

  /** 命中次数 → 0..1 的权重(3 次命中到 0.5,越用越靠前但不会一家独大)。 */
  fun weightOf(hits: Int): Double {
    val h = hits.coerceAtLeast(0)
    return h / (h + 3.0)
  }

  /** 层级先验:大总结(2)是主线,高于微总结(1)。 */
  fun tierPriorOf(tier: Int): Double = if (tier >= 2) 1.0 else 0.5

  /** micro.score(0~100)当独立辅助信号,大总结没有评分按 0 计。 */
  fun microScoreOf(score: Int?): Double = score?.let { it.coerceIn(0, 100) / 100.0 } ?: 0.0

  // ── 候选与结果 ──

  /** 一条待排序的记忆候选(由 [DynamicMemoryRecall] 从检索命中 + memory.db 拼出来)。 */
  data class Candidate(
    val uid: String,
    val text: String,
    /** 0..1 的相似度(由 [similarityOfRrf] 折算)。 */
    val similarity: Double,
    /** 1 = 微总结,2 = 大总结。 */
    val tier: Int = 1,
    /** 微总结的 AI 评分(0~100);大总结为 null。 */
    val microScore: Int? = null,
    /** 距当前多少轮(越小越新)。 */
    val ageRounds: Int = 0,
    /** 权重表里的权重(0..1);没有权重行时是 0。 */
    val weight: Double = 0.0,
    /** 领域标签(本轮没有可靠来源,恒为空串)。 */
    val domain: String = "",
    /** 领域标签置信度;**恒为 0** 表示「没有可信的领域标签」→ 不偏置、不排除。 */
    val domainConfidence: Double = 0.0,
  )

  /** 排序后的一条:分数、锚点命中数、是否升到锚定层。 */
  data class Ranked(
    val candidate: Candidate,
    val score: Double,
    val anchorHits: Int,
    val promoted: Boolean,
  )

  /** 单条得分(0..1 + 领域加分)。[relative] 是本轮最高分归一后的相对相似度。 */
  fun score(candidate: Candidate, relative: Double, queryDomain: String = ""): Double {
    val base = relative * W_RELATIVE +
      recencyOf(candidate.ageRounds) * W_RECENCY +
      tierPriorOf(candidate.tier) * W_TIER +
      microScoreOf(candidate.microScore) * W_MICRO_SCORE +
      candidate.weight.coerceIn(0.0, 1.0) * W_WEIGHT
    val domainOk = queryDomain.isNotBlank() &&
      candidate.domain == queryDomain &&
      candidate.domainConfidence >= DOMAIN_CONFIDENCE_MIN
    return base + if (domainOk) DOMAIN_BOOST else 0.0
  }

  /**
   * 排序并截到 [limit] 条。
   *
   * 顺序:先阈值淘汰 → 打分 → 锚定层优先占位(但给普通层留 [ORDINARY_QUOTA] 条保底) →
   * 结果里锚定层在前、普通层在后,各自按分数降序,同分按 uid 定序(结果可复现)。
   *
   * [queryDomain] 留空 = 不做任何领域偏置。
   */
  fun rank(
    candidates: List<Candidate>,
    query: String,
    limit: Int,
    queryDomain: String = "",
  ): List<Ranked> {
    if (limit <= 0 || candidates.isEmpty()) return emptyList()
    val best = candidates.maxOf { it.similarity }
    if (best < ABSOLUTE_MIN) return emptyList()
    val queryTokens = MemoryAnchors.tokens(query)
    val survivors = candidates
      .filter { it.similarity >= ABSOLUTE_MIN && it.similarity >= best * RELATIVE_MIN }
      .map { c ->
        val relative = if (best > 0.0) c.similarity / best else 0.0
        val hits = MemoryAnchors.hits(c.text, queryTokens)
        Ranked(
          candidate = c,
          score = score(c, relative, queryDomain),
          anchorHits = hits,
          promoted = hits >= PROMOTE_ANCHOR_HITS,
        )
      }
      .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.candidate.uid })

    val promoted = survivors.filter { it.promoted }
    val ordinary = survivors.filterNot { it.promoted }
    val reserved = minOf(ORDINARY_QUOTA, ordinary.size)
    val promotedTake = minOf(promoted.size, limit - reserved)
    val picked = ArrayList<Ranked>(limit)
    picked += promoted.take(promotedTake)
    picked += ordinary.take(limit - picked.size)
    if (picked.size < limit) picked += promoted.drop(promotedTake).take(limit - picked.size)
    // 锚定层在前(各自按分数降序):已排序的两段直接拼接
    return picked.sortedWith(
      compareByDescending<Ranked> { it.promoted }.thenByDescending { it.score }.thenBy { it.candidate.uid }
    )
  }
}
