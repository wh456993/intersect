package com.reimei.intersect.data.world

import com.reimei.intersect.data.time.SceneConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1 —— 前置模型给出的**状态提案**的解析与程序校验。
 *
 * 这一层就是「AI 不直接成为事实」的落点:[WorldProposalRules.validate] 说不行,
 * `MainViewModel.commitWorldProposal` 就一个字都不写。所以这里的断言全部围绕
 * 「模型编出来的东西不会被当真」:没登记的地点不认、带数字的地名不认、超长的不认、数值要夹紧。
 */
class WorldProposalRulesTest {

  private val known = setOf("废弃医院", "屋顶", "地下车库")

  // ── 解析 ──

  @Test
  fun `解析能容忍 Markdown 围栏与前后废话`() {
    val raw = """
      好的,这是我的判断:
      ```json
      {"location":"屋顶","hpDelta":-5,"hungerDelta":3}
      ```
      希望有帮助。
    """.trimIndent()
    val proposal = WorldProposalRules.parse(raw)
    assertNotNull(proposal)
    assertEquals("屋顶", proposal!!.location)
    assertEquals(-5, proposal.hpDelta)
    assertEquals(3, proposal.hungerDelta)
  }

  @Test
  fun `解析兼容下划线写法的字段名`() {
    val proposal = WorldProposalRules.parse("""{"location":"屋顶","hp_delta":-2,"hunger_delta":4}""")
    assertNotNull(proposal)
    assertEquals(-2, proposal!!.hpDelta)
    assertEquals(4, proposal.hungerDelta)
  }

  @Test
  fun `解析时缺项按零处理`() {
    val proposal = WorldProposalRules.parse("""{"location":"屋顶"}""")
    assertNotNull(proposal)
    assertEquals(0, proposal!!.hpDelta)
    assertEquals(0, proposal.hungerDelta)
  }

  @Test
  fun `解析不出结构时返回 null`() {
    listOf(null, "", "   ", "没有 JSON", "{", "[]", "{\"location\":}").forEach { raw ->
      assertNull("「$raw」不该被解析出提案", WorldProposalRules.parse(raw))
    }
  }

  @Test
  fun `空字符串的地点等于没提`() {
    val proposal = WorldProposalRules.parse("""{"location":"  ","hpDelta":0,"hungerDelta":0}""")
    assertNotNull(proposal)
    assertNull(proposal!!.location)
    assertTrue(proposal.isEmpty)
  }

  // ── 校验:地点 ──

  @Test
  fun `已登记的地点可以采纳`() {
    val result = WorldProposalRules.validate(WorldProposal(location = "屋顶"), known)
    assertTrue(result is ProposalResult.Ok)
    val ok = result as ProposalResult.Ok
    assertEquals("屋顶", ok.proposal.location)
    assertTrue(ok.warnings.isEmpty())
  }

  @Test
  fun `没登记的地名一律丢掉`() {
    // 空间管理器里没有「不存在的城」这张图,模型说是它就是它?不算 —— 地图事实不由 AI 生成。
    // 这里带一点数值增量,好让整份提案还有可写字段,从而能观察到「地点被单独丢掉」。
    val result = WorldProposalRules.validate(WorldProposal(location = "不存在的城", hpDelta = 5), known)
    assertTrue(result is ProposalResult.Ok)
    val ok = result as ProposalResult.Ok
    assertNull(ok.proposal.location)
    assertEquals(5, ok.proposal.hpDelta)
    assertTrue(ok.warnings.any { it.contains("没有登记过") })
  }

  @Test
  fun `一个地点都没登记时任何地点提案都不写`() {
    val result = WorldProposalRules.validate(WorldProposal(location = "屋顶", hpDelta = 1), emptySet())
    val ok = result as ProposalResult.Ok
    assertNull(ok.proposal.location)
  }

  @Test
  fun `带阿拉伯数字的地名丢掉`() {
    // 注入给模型的文本本来就不许带阿拉伯数字(见 ContextInjector),名字里带数字就不认
    val result = WorldProposalRules.validate(
      WorldProposal(location = "3 号仓库", hpDelta = 1),
      setOf("3 号仓库"),
    )
    val ok = result as ProposalResult.Ok
    assertNull(ok.proposal.location)
    assertTrue(ok.warnings.any { it.contains("阿拉伯数字") })
  }

  @Test
  fun `超长地名丢掉`() {
    val long = "很".repeat(SceneConfig.FIELD_MAX_CHARS + 1)
    val result = WorldProposalRules.validate(WorldProposal(location = long, hpDelta = 1), setOf(long))
    val ok = result as ProposalResult.Ok
    assertNull(ok.proposal.location)
    assertTrue(ok.warnings.any { it.contains("超过") })
  }

  @Test
  fun `刚好等于上限的地名可以采纳`() {
    val atLimit = "很".repeat(SceneConfig.FIELD_MAX_CHARS)
    val result = WorldProposalRules.validate(WorldProposal(location = atLimit), setOf(atLimit))
    val ok = result as ProposalResult.Ok
    assertEquals(atLimit, ok.proposal.location)
  }

  // ── 校验:数值 ──

  @Test
  fun `数值增量被夹到单轮上限`() {
    val result = WorldProposalRules.validate(WorldProposal(hpDelta = 999, hungerDelta = -999), known)
    val ok = result as ProposalResult.Ok
    assertEquals(WorldProposalRules.MAX_DELTA, ok.proposal.hpDelta)
    assertEquals(-WorldProposalRules.MAX_DELTA, ok.proposal.hungerDelta)
    assertEquals(2, ok.warnings.size)
  }

  @Test
  fun `正好等于上限的增量不产生告警`() {
    val result = WorldProposalRules.validate(
      WorldProposal(hpDelta = WorldProposalRules.MAX_DELTA),
      known,
    )
    val ok = result as ProposalResult.Ok
    assertEquals(WorldProposalRules.MAX_DELTA, ok.proposal.hpDelta)
    assertTrue(ok.warnings.isEmpty())
  }

  // ── 校验:整份拒绝 ──

  @Test
  fun `什么都没提的提案整份拒绝`() {
    val result = WorldProposalRules.validate(WorldProposal(), known)
    assertTrue(result is ProposalResult.Reject)
  }

  @Test
  fun `地点被丢掉且没有数值时整份拒绝`() {
    val result = WorldProposalRules.validate(WorldProposal(location = "不存在"), known)
    // 清洗完什么都不剩:整份拒掉,调用方据此一个字都不写
    assertTrue(result is ProposalResult.Reject)
  }

  @Test
  fun `提案本身没有写状态的能力`() {
    // 结构上的纪律:WorldProposal 只有三个不可变字段,没有任何 apply / write / commit 成员。
    // 这条断言挡的是「以后有人给提案加一个会写盘的便捷方法」——
    // 正式状态只能由 MainViewModel.commitWorldProposal 在校验之后写。
    val members = WorldProposal::class.java.declaredMethods.map { it.name }
    listOf("apply", "write", "commit", "save", "persist").forEach { forbidden ->
      assertTrue(
        "WorldProposal 上出现了会写状态的方法:$forbidden",
        members.none { it.equals(forbidden, ignoreCase = true) }
      )
    }
  }
}
