package com.reimei.intersect.data

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * 控制台一次请求的凭据绑定结果。
 *
 * 凭据**只按端点绑定**:端点归一化后与保存的配置逐字相等才算命中。宁可拒绝,
 * 也不退回「按域名」「按模型」或「第一条保存的 KEY」—— 那会把请求发到别的账上。
 */
sealed class DevCredential {
  /** 绑定成功:[endpoint] 是归一化后的完整地址,请求必须发到它;只有这一条凭据可用。 */
  data class Bound(val endpoint: String, val apiKey: String, val keyId: String) : DevCredential()

  /** 请求地址不是可用的 HTTPS 端点(带查询串 / 片段 / 用户信息 / 点段 / 非 ASCII 路径等)。 */
  object EndpointInvalid : DevCredential()

  /** 没有任何一条保存的配置匹配这个端点(或匹配到的凭据是空的)。 */
  object KeyMissing : DevCredential()

  /** 多条保存的配置匹配同一端点:无法判断该用哪一把,拒绝发送,请用户先整理配置。 */
  object KeyAmbiguous : DevCredential()
}

/** HTTPS-only address rules for the developer console. Does not resolve hosts or access keys. */
object DevConsoleEndpoint {
  /**
   * Canonical chat endpoint for matching a console URL against a saved API-key URL.
   * Normalize both sides, require both results to be non-null and compare the full strings.
   * Send to the resulting canonical endpoint. Do not fall back to a host, model, or the first saved key.
   */
  fun normalize(raw: String): String? {
    val address = httpsEndpoint(raw) ?: return null
    return httpsEndpoint(OpenAiProtocol.chatEndpoint(address))
  }

  /**
   * 把控制台请求绑定到唯一一条凭据上(见 [DevCredential])。
   *
   * [rawEndpoint] 由控制台配置拼出(可能是 base_url,也可能已经写全了 chat/completions),
   * [keys] 是保存的 KEY 列表。两边的地址都过 [normalize],再比对完整字符串:
   * - 归一化失败 → [DevCredential.EndpointInvalid];
   * - 一条都没命中 / 命中的那条 key 是空串 → [DevCredential.KeyMissing];
   * - 命中多条 → [DevCredential.KeyAmbiguous](不猜哪条是对的)。
   */
  fun bind(rawEndpoint: String, keys: List<ApiKey>): DevCredential {
    val canonical = normalize(rawEndpoint) ?: return DevCredential.EndpointInvalid
    val matched = keys.filter { key -> key.key.isNotBlank() && normalize(key.url) == canonical }
    return when {
      matched.isEmpty() -> DevCredential.KeyMissing
      matched.size > 1 -> DevCredential.KeyAmbiguous
      else -> DevCredential.Bound(canonical, matched[0].key, matched[0].id)
    }
  }

  /** Transport takes a complete endpoint; it validates it without appending or trimming its path. */
  internal fun forTransport(endpoint: String): String? = httpsEndpoint(endpoint)

  private val ambiguousEscape = Regex("%(?:2e|2f|5c|25)", RegexOption.IGNORE_CASE)
  private val dotSegment = Regex("(?:^|/)\\.{1,2}(?:/|$)")

  private fun httpsEndpoint(raw: String): String? {
    // Reject control characters even at the ends; allow ordinary form padding with spaces.
    if (raw.any { it.isISOControl() || it == '\\' }) return null
    val uri = try { URI(raw.trim(' ')).parseServerAuthority() } catch (_: URISyntaxException) { return null }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.isOpaque ||
      uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if ('%' in host || uri.rawAuthority.endsWith(':')) return null // no scoped IPv6 or empty port
    val port = uri.port
    if (port != -1 && port !in 1..65535) return null
    val path = uri.rawPath ?: return null
    // Do not bind URLs whose route might be reinterpreted by a URL parser or gateway.
    if (dotSegment.containsMatchIn(path) || ambiguousEscape.containsMatchIn(path)) return null
    // Require explicit percent encoding rather than folding distinct Unicode paths together.
    if (path.any { it.code > 127 }) return null
    val authority = if (port == -1 || port == 443) host else "$host:$port"
    return "https://$authority$path"
  }
}
