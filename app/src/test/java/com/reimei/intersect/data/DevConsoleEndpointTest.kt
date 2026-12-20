package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 控制台凭据与端点的绑定规则([DevConsoleEndpoint])。
 *
 * 这里钉的是**宁可拒绝也不发错账**的那条线:
 * - 两边都归一化成同一个完整 chat 端点再逐字比较(base_url 与写全的地址算同一个端点);
 * - 只接受 https,带查询串 / 片段 / 账号密码 / 点段 / 非 ASCII 路径的一律不收;
 * - 命中 0 条或多条都拒绝 —— 不按域名、不按模型、更不退回「第一条保存的 KEY」。
 */
class DevConsoleEndpointTest {

  private val full = "https://api.example.com/v1/chat/completions"

  private fun key(id: String, url: String, secret: String = "sk-$id-000000") = ApiKey(
    id = id,
    name = "配置 $id",
    model = "deepseek-chat",
    url = url,
    key = secret,
  )

  // ---------------------------------------------------------------- normalize

  @Test
  fun `base 地址与写全的地址归一化成同一个 chat 端点`() {
    assertEquals(full, DevConsoleEndpoint.normalize("https://api.example.com/v1"))
    assertEquals(full, DevConsoleEndpoint.normalize(full))
    // 尾斜杠、首尾空格、大小写主机名、显式 443 都该归到同一串
    assertEquals(full, DevConsoleEndpoint.normalize("  https://API.Example.COM:443/v1/  "))
  }

  @Test
  fun `非默认端口保留在归一化结果里`() {
    assertEquals(
      "https://api.example.com:8443/v1/chat/completions",
      DevConsoleEndpoint.normalize("https://api.example.com:8443/v1"),
    )
  }

  @Test
  fun `明文 http 一律不接受`() {
    assertNull(DevConsoleEndpoint.normalize("http://api.example.com/v1"))
    assertNull(DevConsoleEndpoint.normalize("http://api.example.com/v1/chat/completions"))
  }

  @Test
  fun `带查询串片段或账号密码的地址不接受`() {
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1?key=1"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1#x"))
    assertNull(DevConsoleEndpoint.normalize("https://user:pass@api.example.com/v1"))
  }

  @Test
  fun `路径里的点段与编码歧义不接受`() {
    // 网关或 URL 解析器可能把它折到别的路由上
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1/../v2"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1/./x"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1/%2e%2e/x"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1%2fx"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1\\x"))
  }

  @Test
  fun `非 ASCII 路径与控制字符不接受`() {
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/控制台"))
    assertNull(DevConsoleEndpoint.normalize("https://api.example.com/v1\n"))
    assertNull(DevConsoleEndpoint.normalize(""))
    assertNull(DevConsoleEndpoint.normalize("   "))
    assertNull(DevConsoleEndpoint.normalize("api.example.com/v1"))
  }

  @Test
  fun `传输层只认完整 https 地址且不补路径`() {
    // 归一化会补 /chat/completions;传输层不补,它只校验「这个地址能不能发」
    assertEquals("https://api.example.com/v1", DevConsoleEndpoint.forTransport("https://api.example.com/v1"))
    assertEquals(full, DevConsoleEndpoint.forTransport(full))
    assertNull(DevConsoleEndpoint.forTransport("http://api.example.com/v1"))
    assertNull(DevConsoleEndpoint.forTransport("$full?x=1"))
    assertNull(DevConsoleEndpoint.forTransport(""))
  }

  // --------------------------------------------------------------------- bind

  @Test
  fun `唯一命中时绑定归一化端点与那条凭据`() {
    val bound = DevConsoleEndpoint.bind(
      "https://api.example.com/v1",
      listOf(key("k1", "https://api.example.com/v1/")),
    )
    assertEquals(
      DevCredential.Bound(full, "sk-k1-000000", "k1"),
      bound,
    )
  }

  @Test
  fun `保存的 KEY 写成完整地址也能命中同一个端点`() {
    val bound = DevConsoleEndpoint.bind(full, listOf(key("k1", "https://api.example.com/v1")))
    assertEquals(full, (bound as DevCredential.Bound).endpoint)
    assertEquals("k1", bound.keyId)
  }

  @Test
  fun `同一主机但路径不同不算命中`() {
    val bound = DevConsoleEndpoint.bind(
      "https://api.example.com/v1",
      listOf(key("k1", "https://api.example.com/v2")),
    )
    assertEquals(DevCredential.KeyMissing, bound)
  }

  @Test
  fun `没有任何凭据匹配时拒绝而不是退回第一条 KEY`() {
    val bound = DevConsoleEndpoint.bind(
      "https://api.example.com/v1",
      listOf(key("k1", "https://other.example.com/v1"), key("k2", "https://api.example.com/v2")),
    )
    assertEquals(DevCredential.KeyMissing, bound)
  }

  @Test
  fun `多条凭据命中同一端点时拒绝发送`() {
    val bound = DevConsoleEndpoint.bind(
      "https://api.example.com/v1",
      listOf(key("k1", "https://api.example.com/v1"), key("k2", full)),
    )
    assertEquals(DevCredential.KeyAmbiguous, bound)
  }

  @Test
  fun `key 为空串的那条不算命中`() {
    val bound = DevConsoleEndpoint.bind(
      "https://api.example.com/v1",
      listOf(key("k1", "https://api.example.com/v1", secret = "   ")),
    )
    assertEquals(DevCredential.KeyMissing, bound)
  }

  @Test
  fun `端点本身不合法时先报端点无效`() {
    val bound = DevConsoleEndpoint.bind(
      "http://api.example.com/v1",
      listOf(key("k1", "https://api.example.com/v1")),
    )
    assertEquals(DevCredential.EndpointInvalid, bound)
  }
}
