package com.reimei.intersect.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「这个接口地址是不是内置的那一家」([sameProviderUrl])。
 *
 * 这段判断决定**要不要往请求体里塞服务商私有参数**:判宽了会往中转站 / 自建网关塞
 * `thinking` 这种它不一定认的字段(DeepSeek / MiMo 连关态也写 `disabled`,塞错就是一条稳定的 400);
 * 判窄了只是拿不到深度思考这个能力。所以宁可窄:**只放宽路径,不放宽主机**。
 *
 * 纯字符串逻辑,不碰 [ApiModels](那张表的默认请求体要构造 JSONObject,JVM 单测里是空实现)。
 */
class ThinkingToggleUrlTest {

  /** 千问的内置地址(与 ApiModels 里那行一致)。 */
  private val qwen = "https://dashscope.aliyuncs.com/compatible-mode/v1"

  /** DeepSeek 的内置地址。 */
  private val deepseek = "https://api.deepseek.com/v1"

  @Test
  fun `完全一致算同一家`() {
    assertTrue(sameProviderUrl(deepseek, deepseek))
    assertTrue(sameProviderUrl("  $deepseek  ", deepseek))
  }

  @Test
  fun `大小写与末尾斜杠不影响判断`() {
    assertTrue(sameProviderUrl("HTTPS://API.DEEPSEEK.COM/V1/", deepseek))
  }

  @Test
  fun `漏写版本路径或写全了接口路径都算同一家`() {
    assertTrue("漏写 /v1", sameProviderUrl("https://api.deepseek.com", deepseek))
    assertTrue("写全了", sameProviderUrl("https://api.deepseek.com/v1/chat/completions", deepseek))
    assertTrue(sameProviderUrl("$qwen/chat/completions", qwen))
  }

  @Test
  fun `中转站与自建网关不算内置三家`() {
    assertFalse(sameProviderUrl("https://relay.example.com/v1", deepseek))
    assertFalse(sameProviderUrl("https://api.deepseek.com.evil.com/v1", deepseek))
    // 同主机但换了协议也算另一处地址:不要替用户猜它的参数写法
    assertFalse(sameProviderUrl("http://api.deepseek.com/v1", deepseek))
  }

  @Test
  fun `退化地址不算`() {
    // ApiKey.isUrlOk 只要求协议头,用户可能只写了 "https://"
    assertFalse(sameProviderUrl("https://", deepseek))
    assertFalse(sameProviderUrl("https:", deepseek))
    assertFalse(sameProviderUrl("", deepseek))
  }
}
