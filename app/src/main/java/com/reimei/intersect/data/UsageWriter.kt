package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.FxPolicy
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PriceEngine
import com.reimei.intersect.data.pricing.PriceRate
import com.reimei.intersect.data.pricing.PriceResolver
import com.reimei.intersect.data.pricing.PriceQuery
import com.reimei.intersect.data.pricing.PricingInput
import com.reimei.intersect.data.pricing.PricingOutcome
import com.reimei.intersect.data.pricing.PricingSnapshot
import com.reimei.intersect.data.pricing.PricingStatus
import java.util.Locale

/**
 * 模型在一次调用里扮演的角色(统计口径,不参与任何业务逻辑)。
 *
 * 历史流水没有这个信息,一律记为 [UNKNOWN];新流水由各调用点显式说明自己是谁 ——
 * 口径集中在 [UsagePlan],调用点只负责把「实际用了哪条配置、拿到多少 usage」交出去。
 *
 * 同一个 KEY 可以同时出现在多个角色下:前置模型与主模型共用一个 API 配置时,
 * 两条流水靠这个字段分开,谁也不并进谁。
 */
object UsageModelRole {
  const val CHAT = "chat"
  const val MEMORY = "memory"
  const val MEMORY_REPAIR = "repair"
  const val DEV_CONSOLE = "dev"
  const val PRE_MODEL = "pre_model"

  /** API KEY 管理页的「测试连接」:真发了一次 chat/completions,但**不是**任何角色的消费。 */
  const val DIAGNOSTIC = "diagnostic"
  const val UNKNOWN = "unknown"
}

/** 一次调用的结果状态。历史数据无从判断,记为 [UNKNOWN] 而不是假装成功。 */
object UsageStatus {
  const val SUCCESS = "success"
  const val ERROR = "error"
  const val UNKNOWN = "unknown"
}

/**
 * 服务商标识。
 *
 * 只从接口地址里取域名:那是**事实**(配置里写着什么就是什么),而不是猜出来的品牌名。
 * 手填的私有网关也照样能得到一个有意义的 id;实在解析不出来就留空 = 未记录。
 */
object UsageProviders {
  fun idOf(url: String?): String {
    val raw = url?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    val host = runCatching { java.net.URI(raw).host }.getOrNull()
      ?: runCatching { java.net.URL(raw).host }.getOrNull()
    return host?.trim()?.lowercase(Locale.US).orEmpty()
  }
}

/**
 * 一次调用要落库的原始输入:从网络层 / 业务层收集来的事实,还没折算成钱。
 *
 * [usage] 为 null 表示服务商没回 usage(tokens 与费用都无从得知),这时不落流水;
 * 阶段 3 起会往 [UsageSchema.TABLE_UNMETERED] 记一条「未计量事件」,把「为什么不完整」
 * 留下来给统计页面查(见 [UsageLog.record])。
 *
 * 记录策略(阶段 2 固定下来,不要再各写一套):
 * - **成功且有 usage** → 落一条,[status] = [UsageStatus.SUCCESS];
 * - **成功但没有 usage**(流式未给、网关不回、诊断接口的极简响应) → 不落流水,
 *   改落一条未计量事件([MeteringStatus.MISSING_USAGE]);
 * - **失败请求** → 同样落一条未计量事件([MeteringStatus.REQUEST_FAILED]):没有 usage,
 *   任何 token 数都只能靠猜,那样记出来的流水既是假数据,也会被误读成「这次确实花了多少钱」。
 */
data class UsageCall(
  val timestamp: Long,
  val keyGroupId: String,
  val model: String,
  /** 旧的聊天窗口列(保留不动);历史统计页仍按它分组。 */
  val chatWindowId: String,
  val usage: ApiUsage?,
  /** 角色卡 / 角色唯一 ID;开发者控制台不是角色卡,两者都留空。 */
  val characterId: String? = null,
  val characterUid: Long? = null,
  /** 会话 ID:阶段 1 没有这个信息就留空,不拿 chat_window_id 冒充。 */
  val conversationId: String? = null,
  val providerId: String? = null,
  val modelRole: String = UsageModelRole.UNKNOWN,
  val status: String = UsageStatus.SUCCESS,
  val latencyMs: Long? = null,
  val isStream: Boolean? = null,
)

/**
 * 一条待写入的流水:所有字段都已定型,只差落库。
 *
 * 金额有三组口径,别混:
 * - [cost]:v1 就有的列,**人民币**;保留它是为了让旧的统计页与导出不受影响;
 * - [estimatedAmount] / [estimatedCurrency]:统一换算后的估算金额;
 * - [originalAmount] / [originalCurrency] / [fxRate]:服务商计价币种下的金额、币种,以及换算汇率。
 *
 * 阶段 3 又加了第四组:**价格快照**(`priceRuleId` ... `pricingStatus`)。
 * 它记录「结算当时用的哪条规则、哪一档单价、哪个时区、算出来多少钱」,
 * 用户之后改配置、删规则、官方预设更新都不会动到它 —— 历史费用因此是稳定的。
 */
data class UsageEntry(
  val timestamp: Long,
  val keyGroupId: String,
  val model: String,
  val chatWindowId: String,
  val characterId: String,
  val characterUid: Long?,
  val conversationId: String,
  val providerId: String,
  val modelRole: String,
  val promptTokens: Int,
  val completionTokens: Int,
  val cachedTokens: Int,
  val cacheWriteTokens: Int,
  val reasoningTokens: Int,
  val totalTokens: Int,
  val cost: Double,
  val estimatedAmount: Double,
  val estimatedCurrency: String,
  val originalAmount: Double?,
  val originalCurrency: String,
  val fxRate: Double?,
  val status: String,
  val latencyMs: Long?,
  val isStream: Int?,
  // ---- 阶段 3:价格快照 ----
  val priceRuleId: String = "",
  val priceRuleVersion: Int = 0,
  val priceRuleType: String = "",
  val priceRuleSource: String = "",
  val pricePeriodId: String = "",
  val pricePeriodLabel: String = "",
  val priceUnitTokens: Long = 0L,
  val priceUnitCurrency: String = "",
  /** 四类单价的定点十进制文本(不存 Double,避免精度丢失)。 */
  val priceUnitInput: String = "",
  val priceUnitCacheHit: String = "",
  val priceUnitCacheMiss: String = "",
  val priceUnitOutput: String = "",
  val pricingTimeZone: String = "",
  val pricingLocalTime: String = "",
  val pricingStatus: String = PricingStatus.UNKNOWN,
  /** 原币种金额的定点文本;未估算时为空串。 */
  val priceAmountText: String = "",
  val meteringStatus: String = MeteringStatus.RECORDED,
  val pricePresetId: String = "",
  val pricePresetVersion: Int = 0,
)

/**
 * 统计写入的统一入口(纯计算部分,不碰数据库,所以能直接单元测试)。
 *
 * 分工很干脆:[build] 把 [UsageCall] 算成 [UsageEntry],[write] 负责「写进去,但绝不抛异常」。
 * 真正的落库动作由调用方以 [Sink] 的形式交进来,因此这里既不依赖 Context,也不依赖 SQLite。
 */
object UsageWriter {

  /**
   * **阶段 3 的生产口径**:拿 [PriceResolver] / [PriceEngine] 算出的结果定型一条流水。
   *
   * 与下面那个 `build(call, ModelPrice, usdToCny)` 的区别:
   * - 这里的单价来自规则引擎(可以有高峰 / 低峰 / 节假日 / 币种 / 计价单位);
   * - 未估算时金额写 0 但 [UsageEntry.pricingStatus] 明确不是 `estimated`,
   *   `original_amount` 保持 `null` —— **不把「不知道」写成「0 元」**。
   */
  fun build(call: UsageCall, outcome: PricingOutcome): UsageEntry? {
    val usage = call.usage ?: return null
    val prompt = usage.promptTokens.coerceAtLeast(0)
    val cached = usage.cachedTokens.coerceIn(0, prompt)
    val completion = usage.completionTokens.coerceAtLeast(0)
    val original = outcome.originalAmount
    val estimated = outcome.estimatedAmount
    val snapshot = outcome.snapshot
    return assemble(
      call = call,
      usage = usage,
      prompt = prompt,
      cached = cached,
      completion = completion,
      cost = estimated?.let { Decimal.toDouble(it) } ?: 0.0,
      estimatedAmount = estimated?.let { Decimal.toDouble(it) } ?: 0.0,
      estimatedCurrency = outcome.estimatedCurrency.ifBlank { snapshot.currency.ifBlank { Pricing.CURRENCY_CNY } },
      originalAmount = original?.let { Decimal.toDouble(it) },
      originalCurrency = outcome.originalCurrency.ifBlank { snapshot.unitCurrency },
      fxRate = outcome.fxRate?.let { Decimal.toDouble(it) },
      snapshot = snapshot,
      priceAmountText = original?.let { Decimal.plain(it) }.orEmpty(),
      meteringStatus = MeteringStatus.RECORDED,
    )
  }

  /**
   * **阶段 1/2 的旧口径**(保留):直接按 [ModelPrice] 的 Double 公式算,金额与 v1 逐位一致。
   *
   * 留着它有两个用处:老的单测继续钉住「cost 与旧公式完全相等」,以及将来万一需要
   * 复现旧账时不用去翻 Git 历史。生产链路已经改走 [build] + [PricingOutcome]。
   */
  fun build(
    call: UsageCall,
    price: ModelPrice,
    usdToCny: Double = Pricing.DEFAULT_USD_TO_CNY,
  ): UsageEntry? {
    val usage = call.usage ?: return null
    val prompt = usage.promptTokens.coerceAtLeast(0)
    val cached = usage.cachedTokens.coerceIn(0, prompt)
    val completion = usage.completionTokens.coerceAtLeast(0)
    // 模型自身计价币种下的原始金额
    val original = Pricing.rawCost(price, prompt, cached, completion)
    val inUsd = price.currency == Pricing.CURRENCY_USD
    val fx = if (inUsd) usdToCny.coerceAtLeast(0.0) else 1.0
    val amount = if (inUsd) original * fx else original
    val known = price != Pricing.UNKNOWN_PRICE
    val snapshot = PricingSnapshot(
      ruleId = if (known) "builtin:${call.model}" else "",
      ruleVersion = 0,
      ruleType = "flat",
      ruleSource = if (known) "builtin" else "unknown",
      periodId = if (known) "base" else "",
      periodLabel = if (known) "固定价格" else "",
      unitInput = if (known) Decimal.of(price.input) else null,
      unitCacheHit = if (known) Decimal.of(price.cacheRead) else null,
      unitCacheMiss = if (known) Decimal.of(price.input) else null,
      unitOutput = if (known) Decimal.of(price.output) else null,
      unitTokens = if (known) Pricing.TOKENS_PER_UNIT.toLong() else 0L,
      unitCurrency = if (known) price.currency else "",
      timeZoneId = com.reimei.intersect.data.pricing.PricingClockAt.systemZoneId(),
      localTime = com.reimei.intersect.data.pricing.PricingClockAt
        .of(call.timestamp, com.reimei.intersect.data.pricing.PricingClockAt.systemZoneId())?.localTime.orEmpty(),
      amount = if (known) Decimal.of(original) else null,
      currency = if (known) price.currency else "",
      status = if (known) PricingStatus.ESTIMATED else PricingStatus.UNESTIMATED_NO_RULE,
      note = if (known) "阶段 1/2 内置参考价" else "单价未知(内置参考价里没有这个模型)",
    )
    return assemble(
      call = call,
      usage = usage,
      prompt = prompt,
      cached = cached,
      completion = completion,
      cost = amount,
      estimatedAmount = amount,
      estimatedCurrency = Pricing.CURRENCY_CNY,
      originalAmount = original,
      originalCurrency = price.currency,
      fxRate = fx,
      snapshot = snapshot,
      priceAmountText = if (known) Decimal.plain(Decimal.of(original)) else "",
      meteringStatus = MeteringStatus.RECORDED,
    )
  }

  @Suppress("LongParameterList")
  private fun assemble(
    call: UsageCall,
    usage: ApiUsage,
    prompt: Int,
    cached: Int,
    completion: Int,
    cost: Double,
    estimatedAmount: Double,
    estimatedCurrency: String,
    originalAmount: Double?,
    originalCurrency: String,
    fxRate: Double?,
    snapshot: PricingSnapshot,
    priceAmountText: String,
    meteringStatus: String,
  ): UsageEntry = UsageEntry(
    timestamp = call.timestamp,
    keyGroupId = call.keyGroupId,
    model = call.model,
    chatWindowId = call.chatWindowId,
    characterId = call.characterId.orEmpty(),
    characterUid = call.characterUid,
    conversationId = call.conversationId.orEmpty(),
    providerId = call.providerId.orEmpty(),
    modelRole = call.modelRole,
    promptTokens = prompt,
    completionTokens = completion,
    cachedTokens = cached,
    // 缓存写入 / 推理 token 只从服务商回来的 usage 里取 —— 单一来源,不在调用点再抄一遍
    cacheWriteTokens = usage.cacheWriteTokens.coerceAtLeast(0),
    reasoningTokens = usage.reasoningTokens.coerceAtLeast(0),
    totalTokens = usage.totalTokens.coerceAtLeast(0),
    cost = cost,
    estimatedAmount = estimatedAmount,
    estimatedCurrency = estimatedCurrency,
    originalAmount = originalAmount,
    originalCurrency = originalCurrency,
    fxRate = fxRate,
    status = call.status,
    latencyMs = call.latencyMs?.takeIf { it >= 0 },
    isStream = call.isStream?.let { if (it) 1 else 0 },
    priceRuleId = snapshot.ruleId,
    priceRuleVersion = snapshot.ruleVersion,
    priceRuleType = snapshot.ruleType,
    priceRuleSource = snapshot.ruleSource,
    pricePeriodId = snapshot.periodId,
    pricePeriodLabel = snapshot.periodLabel,
    priceUnitTokens = snapshot.unitTokens,
    priceUnitCurrency = snapshot.unitCurrency,
    priceUnitInput = snapshot.unitInput?.let { Decimal.plain(it) }.orEmpty(),
    priceUnitCacheHit = snapshot.unitCacheHit?.let { Decimal.plain(it) }.orEmpty(),
    priceUnitCacheMiss = snapshot.unitCacheMiss?.let { Decimal.plain(it) }.orEmpty(),
    priceUnitOutput = snapshot.unitOutput?.let { Decimal.plain(it) }.orEmpty(),
    pricingTimeZone = snapshot.timeZoneId,
    pricingLocalTime = snapshot.localTime,
    pricingStatus = snapshot.status,
    priceAmountText = priceAmountText,
    meteringStatus = meteringStatus,
    pricePresetId = snapshot.presetId,
    pricePresetVersion = snapshot.presetVersion,
  )

  /** 落库动作:由调用方接到 SQLite 上;单元测试用一个会抛异常的假实现。 */
  fun interface Sink {
    fun insert(entry: UsageEntry)
  }

  /**
   * 写一条流水,**任何异常都只返回 false,绝不向外抛**。
   *
   * 统计是旁路:磁盘满、库损坏、迁移失败......都不能让一次正常对话崩掉。
   */
  fun write(entry: UsageEntry?, sink: Sink): Boolean {
    if (entry == null) return false
    return runCatching {
      sink.insert(entry)
      true
    }.getOrDefault(false)
  }

  /**
   * 只算钱、不落库的便捷入口(给「估算一下」这类场景与测试用)。
   *
   * 走的是与生产完全相同的引擎,只是不涉及存储。
   */
  fun estimate(
    call: UsageCall,
    price: ModelPrice,
    usdToCny: Double = Pricing.DEFAULT_USD_TO_CNY,
  ): PricingOutcome {
    val usage = call.usage ?: return PricingOutcome(PricingSnapshot(status = PricingStatus.UNESTIMATED_NO_RULE))
    return PriceEngine.price(
      input = PricingInput(
        query = PriceQuery(
          timestamp = call.timestamp,
          providerId = call.providerId.orEmpty(),
          apiConfigId = call.keyGroupId,
          model = call.model,
          modelRole = call.modelRole,
        ),
        promptTokens = usage.promptTokens,
        cachedTokens = usage.cachedTokens,
        completionTokens = usage.completionTokens,
      ),
      rules = emptyList(),
      fallback = if (price == Pricing.UNKNOWN_PRICE) null else PriceResolver.toRate(price),
      fx = FxPolicy(targetCurrency = Pricing.CURRENCY_CNY, rates = mapOf("USD" to Decimal.of(usdToCny))),
    )
  }

  /** 供调用点拼 [PriceRate] 时复用(避免各处自己记住「每百万」这个常数)。 */
  fun rateOf(price: ModelPrice): PriceRate = PriceResolver.toRate(price)
}
