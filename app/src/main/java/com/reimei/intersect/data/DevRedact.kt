package com.reimei.intersect.data

/**
 * 控制台唯一的脱敏规则。
 *
 * 两条通道都要过它:
 * - **已知凭据**:保存的 API KEY 原文(按长度倒序、去重后整体匹配)—— 换成一串 `[已脱敏]`;
 * - **形状像凭据的东西**:`Authorization: ...`、`Bearer ...`、`sk-` 开头的 token —— 服务商
 *   在错误体里回显请求头、或模型把密钥复述出来时,即便那把 key 已经不在本地配置里也能挡住。
 *
 * 只做纯字符串替换:不读存储、不碰 Context,所以 JVM 单测能直接盯住。
 * 界面上的星号遮蔽([com.reimei.intersect.ui.DevSecretMask])与日志/错误文案脱敏都复用这一处规则。
 */
internal object DevRedact {
  const val PLACEHOLDER = "[已脱敏]"

  private const val MIN_TOKEN = 4

  /** `Authorization: xxx` / `authorization=xxx`(带不带 `Bearer ` 都认)。 */
  private val authHeader = Regex("(?i)(authorization\\s*[:=]\\s*)(?:bearer\\s+)?([A-Za-z0-9._~+/=-]{$MIN_TOKEN,})")

  /** 裸的 `Bearer xxx`。 */
  private val bearer = Regex("(?i)(bearer\\s+)([A-Za-z0-9._~+/=-]{$MIN_TOKEN,})")

  /** OpenAI 系 / 国内服务商常见的 `sk-` 前缀令牌。 */
  private val skToken = Regex("\\bsk-[A-Za-z0-9_-]{8,}")

  /** 已知凭据的匹配式;没有可用的凭据时返回 null(只走形状规则)。 */
  fun patternFor(secrets: Collection<String>): Regex? = secrets
    .filter { it.isNotBlank() }
    .distinct()
    .sortedByDescending { it.length }
    .takeIf { it.isNotEmpty() }
    ?.joinToString("|") { Regex.escape(it) }
    ?.toRegex()

  /** 文本脱敏:[pattern] 由 [patternFor] 给出,可为 null。 */
  fun mask(text: String, pattern: Regex?): String {
    var out = text
    if (pattern != null) out = pattern.replace(out) { PLACEHOLDER }
    out = authHeader.replace(out) { match -> match.groupValues[1] + PLACEHOLDER }
    out = bearer.replace(out) { match -> match.groupValues[1] + PLACEHOLDER }
    out = skToken.replace(out, PLACEHOLDER)
    return out
  }

  /** 掩掉整段文本里的凭据(界面上用的星号遮蔽只需要 [patternFor])。 */
  fun starText(text: String, pattern: Regex?): String =
    pattern?.replace(text) { "•".repeat(it.value.length) } ?: text
}
