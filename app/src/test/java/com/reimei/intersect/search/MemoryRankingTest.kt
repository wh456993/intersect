package com.reimei.intersect.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P2 动态记忆排序的纯逻辑验收(锚点规范化 / 阈值 / 时间近因 / 层级先验 / 锚定层 / 普通层配额 /
 * 领域标签)。不碰数据库也不碰 Android API —— 这一层错在界面上看不见,只能靠单测钉住。
 */
class MemoryRankingTest {

  // ── 锚点:规范化 ──

  @Test
  fun `规范化去空白去标点 全半角统一 大小写统一`() {
    assertEquals("abc你好", MemoryAnchors.normalize(" A B C,你好! "))
    assertEquals("abc你好", MemoryAnchors.normalize("AbC,你好。"))
    assertEquals("", MemoryAnchors.normalize(" ,。! \n"))
  }

  @Test
  fun `日期写法归一 2006年12月18日 与 2006-12-18 相同`() {
    assertEquals(MemoryAnchors.normalize("2006年12月18日"), MemoryAnchors.normalize("2006-12-18"))
    assertEquals(MemoryAnchors.normalize("2006年12月18日"), MemoryAnchors.normalize("2006/12/18"))
    assertEquals("20061218", MemoryAnchors.normalize("2006年12月18日"))
    // 前导零去掉:06 月 → 6 月
    assertEquals(MemoryAnchors.normalize("2006-01-05"), MemoryAnchors.normalize("2006年1月5日"))
  }

  // ── 锚点:切词与命中 ──

  @Test
  fun `汉字取二元组 英文数字取整串`() {
    assertEquals(setOf("约定", "定明", "明天"), MemoryAnchors.tokens("约定明天"))
    assertEquals(setOf("ab", "cd12"), MemoryAnchors.tokens("ab cd12"))
    // 单个汉字保留原字(不产生空二元组)
    assertEquals(setOf("海"), MemoryAnchors.tokens("海"))
  }

  @Test
  fun `命中的是不同锚点的个数`() {
    val query = MemoryAnchors.tokens("约定明天去看海")
    val hits = MemoryAnchors.hits("两人约好明天一起去看海", query)
    assertEquals(3, hits) // 明天 / 去看 / 看海
    assertEquals(0, MemoryAnchors.hits("咖啡馆的雨夜很安静", query))
    assertEquals(0, MemoryAnchors.hits("约定明天", emptySet()))
  }

  // ── 排序 ──

  private fun candidate(
    uid: String,
    text: String = "无关正文",
    similarity: Double = 0.8,
    tier: Int = 1,
    microScore: Int? = null,
    ageRounds: Int = 0,
    weight: Double = 0.0,
    domain: String = "",
    domainConfidence: Double = 0.0,
  ) = MemoryRanking.Candidate(
    uid = uid, text = text, similarity = similarity, tier = tier,
    microScore = microScore, ageRounds = ageRounds, weight = weight,
    domain = domain, domainConfidence = domainConfidence,
  )

  @Test
  fun `低于相对相似度门槛的候选被淘汰`() {
    val ranked = MemoryRanking.rank(
      listOf(candidate("a", similarity = 0.80), candidate("low", similarity = 0.30)),
      query = "随便问问",
      limit = 3,
    )
    assertEquals(listOf("a"), ranked.map { it.candidate.uid })
  }

  @Test
  fun `全部低于绝对下限时一条都不召回`() {
    val ranked = MemoryRanking.rank(
      listOf(candidate("a", similarity = 0.09), candidate("b", similarity = 0.05)),
      query = "随便问问",
      limit = 3,
    )
    assertTrue(ranked.isEmpty())
  }

  @Test
  fun `越新的记忆分越高`() {
    val ranked = MemoryRanking.rank(
      listOf(
        candidate("old", similarity = 0.9, ageRounds = 30),
        candidate("new", similarity = 0.9, ageRounds = 0),
      ),
      query = "问问",
      limit = 3,
    )
    assertEquals(listOf("new", "old"), ranked.map { it.candidate.uid })
    assertTrue(ranked.first().score > ranked.last().score)
  }

  @Test
  fun `大总结层级先验高于微总结`() {
    val ranked = MemoryRanking.rank(
      listOf(
        candidate("micro", similarity = 0.9, tier = 1),
        candidate("node", similarity = 0.9, tier = 2),
      ),
      query = "问问",
      limit = 3,
    )
    assertEquals(listOf("node", "micro"), ranked.map { it.candidate.uid })
  }

  @Test
  fun `micro_score 与权重是两个独立信号`() {
    val base = candidate("x", similarity = 0.9)
    val scored = candidate("x", similarity = 0.9, microScore = 90)
    val weighted = candidate("x", similarity = 0.9, weight = 0.75)
    val both = candidate("x", similarity = 0.9, microScore = 90, weight = 0.75)
    val s0 = MemoryRanking.score(base, 1.0)
    val s1 = MemoryRanking.score(scored, 1.0)
    val s2 = MemoryRanking.score(weighted, 1.0)
    val s3 = MemoryRanking.score(both, 1.0)
    assertTrue(s1 > s0)
    assertTrue(s2 > s0)
    // 两个信号各自加分、互不顶替
    assertEquals(s3, s0 + (s1 - s0) + (s2 - s0), 1e-9)
  }

  @Test
  fun `命中两个以上不同锚点升到锚定层并排在前面`() {
    val ranked = MemoryRanking.rank(
      listOf(
        // 普通命中:相似度高但不共享锚点
        candidate("plain", text = "咖啡馆的雨夜很安静", similarity = 0.95),
        // 锚定命中:共享 明天 / 去看 / 看海 三个锚点
        candidate("anchored", text = "两人约好明天一起去看海", similarity = 0.70),
      ),
      query = "约定明天去看海",
      limit = 3,
    )
    assertEquals(listOf("anchored", "plain"), ranked.map { it.candidate.uid })
    val anchored = ranked.first()
    assertTrue(anchored.promoted)
    assertEquals(3, anchored.anchorHits)
    assertFalse(ranked.last().promoted)
  }

  @Test
  fun `普通层保留保底配额 锚定命中再多也挤不光`() {
    val ranked = MemoryRanking.rank(
      listOf(
        candidate("p1", text = "约好明天去看海", similarity = 0.70),
        candidate("p2", text = "说明天去看海的事", similarity = 0.68),
        candidate("plain", text = "咖啡馆的雨夜很安静", similarity = 0.95),
      ),
      query = "约定明天去看海",
      limit = 2,
    )
    assertEquals(2, ranked.size)
    // 一条锚定 + 一条普通(保底配额)
    assertEquals(1, ranked.count { it.promoted })
    assertEquals(1, ranked.count { !it.promoted })
    assertEquals("plain", ranked.last().candidate.uid)
  }

  @Test
  fun `只命中一个锚点不算升层`() {
    val ranked = MemoryRanking.rank(
      listOf(candidate("one", text = "明天一早就出发", similarity = 0.8)),
      query = "约定明天去看海",
      limit = 3,
    )
    assertEquals(1, ranked.single().anchorHits) // 只有「明天」
    assertFalse(ranked.single().promoted)
  }

  @Test
  fun `领域标签置信度低不偏置也不排除`() {
    val low = candidate("low", similarity = 0.9, domain = "咖啡", domainConfidence = 0.2)
    val none = candidate("none", similarity = 0.9)
    assertEquals(
      MemoryRanking.score(none, 1.0, queryDomain = "咖啡"),
      MemoryRanking.score(low, 1.0, queryDomain = "咖啡"),
      1e-12,
    )
    // 置信度低也照样能进结果(不排除普通记忆)
    val ranked = MemoryRanking.rank(listOf(low), query = "问问", limit = 3, queryDomain = "咖啡")
    assertEquals(listOf("low"), ranked.map { it.candidate.uid })
  }

  @Test
  fun `高置信度且领域一致才加一点分`() {
    val high = candidate("high", similarity = 0.9, domain = "咖啡", domainConfidence = 0.9)
    val none = candidate("none", similarity = 0.9)
    val boosted = MemoryRanking.score(high, 1.0, queryDomain = "咖啡")
    assertEquals(boosted, MemoryRanking.score(none, 1.0, queryDomain = "咖啡") + MemoryRanking.DOMAIN_BOOST, 1e-12)
    // 领域不一致不加分
    assertEquals(
      MemoryRanking.score(none, 1.0, queryDomain = "咖啡"),
      MemoryRanking.score(high, 1.0, queryDomain = "看海"),
      1e-12,
    )
    // 不传 queryDomain = 完全不偏置
    assertEquals(MemoryRanking.score(none, 1.0), MemoryRanking.score(high, 1.0), 1e-12)
  }

  @Test
  fun `同分时按 uid 定序 结果可复现`() {
    val a = candidate("a", similarity = 0.9)
    val b = candidate("b", similarity = 0.9)
    assertEquals(listOf("a", "b"), MemoryRanking.rank(listOf(b, a), "问问", 3).map { it.candidate.uid })
  }

  @Test
  fun `limit 为零或候选为空时返回空`() {
    assertTrue(MemoryRanking.rank(listOf(candidate("a")), "问问", 0).isEmpty())
    assertTrue(MemoryRanking.rank(emptyList(), "问问", 3).isEmpty())
  }

  @Test
  fun `RRF 满格折算成 1 命中次数折算权重单调递增`() {
    assertEquals(1.0, MemoryRanking.similarityOfRrf(MemoryRanking.RRF_FULL), 1e-12)
    assertEquals(0.0, MemoryRanking.similarityOfRrf(0.0), 1e-12)
    assertEquals(0.5, MemoryRanking.weightOf(3), 1e-12)
    assertTrue(MemoryRanking.weightOf(5) > MemoryRanking.weightOf(1))
    assertEquals(1.0, MemoryRanking.recencyOf(0), 1e-12)
    assertEquals(0.5, MemoryRanking.recencyOf(10), 1e-12)
    assertEquals(1.0, MemoryRanking.tierPriorOf(2), 1e-12)
    assertEquals(0.5, MemoryRanking.tierPriorOf(1), 1e-12)
    assertEquals(0.0, MemoryRanking.microScoreOf(null), 1e-12)
    assertEquals(0.9, MemoryRanking.microScoreOf(90), 1e-12)
  }

  @Test
  fun `规范化不同写法得到的锚点相同`() {
    assertNotEquals(
      MemoryAnchors.tokens("约定明天去看海"),
      MemoryAnchors.tokens("咖啡馆的雨夜很安静"),
    )
    assertEquals(
      MemoryAnchors.tokens("约好 2006-12-18 看海"),
      MemoryAnchors.tokens("约好2006年12月18日看海"),
    )
  }
}
