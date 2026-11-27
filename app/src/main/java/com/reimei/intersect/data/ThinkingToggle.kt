package com.reimei.intersect.data

import org.json.JSONObject

/**
 * 主聊天的「深度思考」开关:把 [DevParamSpec] 那套写法落到一轮真实请求上。
 *
 * 为什么需要这一层:开发者控制台里那份开关写法是跟着**配置**走的(它自己存着 provider 名字),
 * 而聊天页只有一条 API KEY 的模型名与接口地址,得先认出这是哪家,才知道该写哪个参数 ——
 * 千问写 `enable_thinking`,DeepSeek / MiMo 写 `thinking.type`(见 [ApiModels])。
 *
 * 认法:**地址与模型必须都对得上内置三家**才算认得。
 * 1. 接口地址要是内置三家的地址(允许少的 / 多的路径段,如漏写 `/v1`、写成 `/v1/chat/completions`)。
 *    中转站或自建网关不算:这些参数是各家私有的,中转不一定认,而「关」这条路径在
 *    DeepSeek / MiMo 上也会写参数(显式的 `disabled`)—— 塞错了等于把这个会话发死。
 * 2. 模型名要能认出属于同一家。手填的别名(如 `deepseek-chat` 这种表里没有的名字)不猜:
 *    不知道它默认思不思考,写了反而可能被回 400。
 *
 * 认不出时**不发任何参数**:宁可不给这个能力,也不能把一个注定 400 的请求发出去。
 */
object ThinkingToggle {
  /** 这个模型 / 地址对应的开关写法;认不出是哪家时 null。 */
  fun specFor(model: String, url: String): DevParamSpec? {
    val provider = providerOf(url) ?: return null
    val byModel = providerOfModel(model)
    // 模型名认不出 / 属于另一家:URL 与模型对不上(多半是配错了或手填了别名),一个字都不写
    if (byModel !== provider) return null
    return provider.thinking
  }

  /** 这条 KEY 对应的服务商有没有内置这个开关(没有的话聊天页的入口只说「不支持」)。 */
  fun supported(model: String, url: String): Boolean =
    specFor(model, url)?.supported == true

  /**
   * 把开关落到请求体上,返回实际生效的模型名。
   *
   * [body] 里已经有 model 时由写法自己决定要不要换(见 [applyTo]);认不出服务商就原样返回。
   * 现在三家内置服务商都只用参数开关,所以返回值等于 [model];保留它是给「靠换模型」的写法留位置。
   */
  fun apply(body: JSONObject, model: String, url: String, on: Boolean): String {
    val spec = specFor(model, url) ?: return model
    return spec.applyTo(body, model, on)
  }

  /**
   * 这一轮实际会把什么写进请求体,只给日志用(黑匣子里那行「发了什么规格的请求」)。
   *
   * 不写这一层的话,日志里只有「深度思考=开/关」,排查 400 时分不清「发了参数」还是
   * 「服务商认不出来、什么都没发」,那一行会指错方向。所以这里按**真正会写进去的东西**记:
   * 关态且 `off = null` 的服务商(千问)记成「不发送」,其余记成「参数名=值」。
   */
  fun describe(model: String, url: String, on: Boolean): String {
    val spec = specFor(model, url) ?: return "未发送(地址或模型不是内置三家)"
    if (!spec.supported) return "未发送(这家没有内置开关)"
    val patch = spec.patchFor(on)
    val paramKey = patch.key
    return when {
      paramKey != null && patch.value == null -> "$paramKey 不发送(删掉这个参数)"
      paramKey != null -> "$paramKey=${patch.value}"
      patch.model != null -> "model=${patch.model}"
      else -> "未发送"
    }
  }

  /** 按接口地址找回内置服务商;允许少的 / 多的路径段(如不带 `/v1`、写成 `/v1/chat/completions`)。 */
  private fun providerOf(url: String): ApiProvider? {
    val target = url.trim()
    if (target.isEmpty()) return null
    return ApiModels.PROVIDERS.firstOrNull { provider ->
      sameProviderUrl(target, provider.url)
    }
  }

  /** 按模型名找回内置服务商;手填的模型名(别名)找不到时返回 null。 */
  private fun providerOfModel(model: String): ApiProvider? {
    val name = model.trim()
    if (name.isEmpty()) return null
    return ApiModels.PROVIDERS.firstOrNull { provider ->
      provider.models.any { it.equals(name, ignoreCase = true) }
    }
  }
}

/**
 * [target] 这个接口地址是不是内置的 [preset] 那一家。
 *
 * 只放宽路径,不放宽主机:`https://api.deepseek.com`(漏写 `/v1`)、
 * `https://api.deepseek.com/v1/`(末尾斜杠)、`https://api.deepseek.com/v1/chat/completions`
 * (写全了)都算同一家;`relay.example.com/v1`、`api.deepseek.com.evil.com` 都不算。
 *
 * 单独抽成纯函数是为了能被单测直接钉住(见 ThinkingToggleUrlTest):它决定「要不要往请求体里
 * 塞服务商私有参数」,判错了就是一条稳定的 400。
 */
internal fun sameProviderUrl(target: String, preset: String): Boolean {
  val a = target.trim().trimEnd('/').lowercase()
  val b = preset.trim().trimEnd('/').lowercase()
  // 连主机都没有的退化地址(如只写了 "https:")不算
  if (!hasHost(a) || !hasHost(b)) return false
  return a == b || a.startsWith("$b/") || b.startsWith("$a/")
}

/** 地址里有没有一个像样的主机名(`.com` 那种,至少要带一个点和一段域名)。 */
private fun hasHost(url: String): Boolean {
  val host = url.substringAfter("://", "").substringBefore('/')
  return host.contains('.') && !host.startsWith('.') && !host.endsWith('.')
}
