package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 控制台唯一的脱敏规则([DevRedact])。
 *
 * 两件事都要挡住:
 * - **已知凭据原文**:保存的 KEY 从日志 / 错误 / 报文 / 导出里整体消失(长的先换,免得只换掉半截);
 * - **形状像凭据的文本**:服务商回显的 `Authorization:` / `Bearer` / `sk-` 令牌,哪怕那把 key
 *   已经不在本地配置里也要挡住。
 *
 * 纯字符串替换,不读存储,所以能在 JVM 单测里直接盯住。
 */
class DevRedactTest {

  private val short = "sk-short-1234"
  private val long = "sk-short-1234-and-much-longer"

  @Test
  fun `已知凭据原文被整体替换`() {
    val out = DevRedact.mask("请求头带 $short 结束", DevRedact.patternFor(listOf(short)))
    assertFalse(out.contains(short))
    assertEquals("请求头带 ${DevRedact.PLACEHOLDER} 结束", out)
  }

  @Test
  fun `长的凭据先换 不会只换掉半截`() {
    val pattern = DevRedact.patternFor(listOf(short, long))
    val out = DevRedact.mask("token=$long", pattern)
    assertEquals("token=${DevRedact.PLACEHOLDER}", out)
    assertFalse(out.contains(short))
  }

  @Test
  fun `重复与空白的凭据不产生空匹配`() {
    assertNull(DevRedact.patternFor(listOf("  ", "")))
    assertNull(DevRedact.patternFor(emptyList()))
    val pattern = DevRedact.patternFor(listOf(short, short, " "))
    assertNotNull(pattern)
    assertEquals(
      "a ${DevRedact.PLACEHOLDER} b",
      DevRedact.mask("a $short b", pattern),
    )
  }

  @Test
  fun `没有已知凭据时形状规则照样挡住 Authorization`() {
    val out = DevRedact.mask("Authorization: Bearer abc12345", null)
    assertEquals("Authorization: ${DevRedact.PLACEHOLDER}", out)
  }

  @Test
  fun `小写与等号写法的 authorization 也挡住`() {
    assertEquals(
      "authorization=${DevRedact.PLACEHOLDER}",
      DevRedact.mask("authorization=abc12345", null),
    )
  }

  @Test
  fun `裸 Bearer 令牌被挡住`() {
    val out = DevRedact.mask("用 Bearer abc12345 调一下", null)
    assertEquals("用 Bearer ${DevRedact.PLACEHOLDER} 调一下", out)
  }

  @Test
  fun `sk 开头的令牌被挡住 哪怕它不是本地保存的那把`() {
    val out = DevRedact.mask("key: sk-abcdef123456", null)
    assertFalse(out.contains("sk-abcdef123456"))
    assertEquals("key: ${DevRedact.PLACEHOLDER}", out)
  }

  @Test
  fun `普通文本与短得像词的东西不动`() {
    val plain = "HTTP 401 未授权:请检查额度与模型名"
    assertEquals(plain, DevRedact.mask(plain, null))
    // 太短的不当成凭据(避免把正常单词打成脱敏)
    assertEquals("Bearer ab", DevRedact.mask("Bearer ab", null))
    assertEquals("sk-abc", DevRedact.mask("sk-abc", null))
  }

  @Test
  fun `错误体里同时有已知 key 与回显的 Bearer 也全部挡住`() {
    val body = "{\"error\":{\"message\":\"bad key $short\"},\"echo\":\"Authorization: Bearer abc12345\"}"
    val out = DevRedact.mask(body, DevRedact.patternFor(listOf(short)))
    assertFalse(out.contains(short))
    assertFalse(out.contains("abc12345"))
    assertTrue(out.contains(DevRedact.PLACEHOLDER))
  }

  @Test
  fun `输入框星号遮蔽保持长度不变`() {
    val pattern = DevRedact.patternFor(listOf(short))
    val text = "key $short tail"
    val starred = DevRedact.starText(text, pattern)
    assertEquals(text.length, starred.length)
    assertFalse(starred.contains(short))
    assertEquals("key ${"•".repeat(short.length)} tail", starred)
  }

  @Test
  fun `没有凭据时星号遮蔽原样返回`() {
    assertEquals("随便写写", DevRedact.starText("随便写写", null))
  }
}
