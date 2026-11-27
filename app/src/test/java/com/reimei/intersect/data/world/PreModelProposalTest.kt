package com.reimei.intersect.data.world

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1 —— 运行中的状态提案:prompt 内容与「失败一律降级」。
 *
 * 前置模型跑在主聊天**之后**,所以它的死活绝不能传导到聊天上:网络没回、JSON 坏掉、
 * 抛异常,都必须只是返回 null,让调用方什么都不做。[PreModelEngine.propose] 就是这条纪律的实现。
 */
class PreModelProposalTest {

  @Test
  fun `提案 prompt 带上已登记地点与增量上限`() {
    val prompt = PreModelEngine.proposalPrompt("我:推开门\n她:里面很暗", listOf("废弃医院", "屋顶"))
    assertTrue(prompt.contains(PreModelEngine.PROPOSAL_HEADER))
    // 地名清单要原样写进去:模型自己编的地名程序侧一律不认,先划范围能少一次无效提案
    assertTrue(prompt.contains("废弃医院"))
    assertTrue(prompt.contains("屋顶"))
    // 上限同样写进 prompt,免得模型每轮都超限被夹
    assertTrue(prompt.contains(WorldProposalRules.MAX_DELTA.toString()))
    // 只要 JSON,不要解释
    assertTrue(prompt.contains("只输出"))
  }

  @Test
  fun `没有已登记地点时 prompt 明说暂无`() {
    val prompt = PreModelEngine.proposalPrompt("随便聊两句", emptyList())
    assertTrue(prompt.contains("(暂无)"))
  }

  @Test
  fun `对话再长也只带尾部一段`() {
    val long = "废".repeat(PreModelEngine.MAX_PROPOSAL_CONTEXT_CHARS) + "尾巴标记"
    val prompt = PreModelEngine.proposalPrompt(long, emptyList())
    // 取尾部:最近的内容留下来,开头那截被切掉(取开头等于让模型看着很久以前的旧场景做判断)
    assertTrue(prompt.contains("尾巴标记"))
    assertEquals(
      PreModelEngine.MAX_PROPOSAL_CONTEXT_CHARS - "尾巴标记".length,
      prompt.count { it == '废' },
    )
  }

  @Test
  fun `没有返回内容时降级为 null`() = runBlocking {
    assertNull(PreModelEngine.propose("对话", emptyList()) { null })
    assertNull(PreModelEngine.propose("对话", emptyList()) { "   " })
  }

  @Test
  fun `请求抛异常时降级为 null 而不是把异常抛给聊天`() = runBlocking {
    val proposal = PreModelEngine.propose("对话", emptyList()) {
      throw IllegalStateException("网络断了")
    }
    assertNull(proposal)
  }

  @Test
  fun `输出无法解析时降级为 null`() = runBlocking {
    assertNull(PreModelEngine.propose("对话", emptyList()) { "我觉得应该换个地方" })
  }

  @Test
  fun `正常输出能拿到提案`() = runBlocking {
    val proposal = PreModelEngine.propose("对话", listOf("屋顶")) {
      """{"location":"屋顶","hpDelta":-3,"hungerDelta":0}"""
    }
    assertNotNull(proposal)
    assertEquals("屋顶", proposal!!.location)
    assertEquals(-3, proposal.hpDelta)
  }

  @Test
  fun `提案只有在校验通过后才有可用字段`() = runBlocking {
    // 模型编了个没登记的地名:解析成功,但校验后地点必须消失 —— 这中间那一步就是程序校验
    val proposal = PreModelEngine.propose("对话", listOf("屋顶")) {
      """{"location":"凭空出现的城","hpDelta":-1,"hungerDelta":0}"""
    }
    assertNotNull(proposal)
    val checked = WorldProposalRules.validate(proposal!!, setOf("屋顶"))
    val ok = checked as ProposalResult.Ok
    assertNull(ok.proposal.location)
    assertEquals(-1, ok.proposal.hpDelta)
  }
}
