package com.reimei.intersect.data

import android.content.ContentValues
import android.content.Context
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.FxPolicy
import com.reimei.intersect.data.pricing.PriceResolver
import com.reimei.intersect.data.pricing.PriceRuleConfig
import com.reimei.intersect.data.pricing.PriceRuleStore
import com.reimei.intersect.data.pricing.PricingOutcome
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * 一条待重算的流水 —— **只取重算需要的事实,不读原结算金额**。
 *
 * 刻意不带 `cost` / `estimated_amount` / `price_amount_text`:重算的职责是「用现在的价格
 * 重新算一遍」,原结算结果是另一组列,读进来只会诱使人去覆盖它。
 */
data class UsageRecomputeRow(
  val id: Long,
  val timestamp: Long,
  val keyGroupId: String,
  val providerId: String,
  val model: String,
  val modelRole: String,
  val promptTokens: Int,
  val cachedTokens: Int,
  val completionTokens: Int,
) {
  /** 拼成计价入口要的事实集合(与生产链路同一个 [UsageCall],不另造一套口径)。 */
  fun toCall(): UsageCall = UsageCall(
    timestamp = timestamp,
    keyGroupId = keyGroupId,
    model = model,
    chatWindowId = "",
    usage = ApiUsage(
      promptTokens = promptTokens,
      completionTokens = completionTokens,
      cachedTokens = cachedTokens,
      totalTokens = promptTokens + completionTokens,
    ),
    providerId = providerId,
    modelRole = modelRole,
  )
}

/** 单条重算结果。[estimated] 为 false 时 [amountText] / [currency] 一律为空 —— 不知道就是不知道。 */
data class RecomputeResult(
  val rowId: Long,
  val estimated: Boolean,
  /** 原币种金额的定点文本;未估算时为空串(**不是 "0"**)。 */
  val amountText: String,
  /** 写进 `recomputed_amount` 的 REAL(兼容列);未估算时为 null。 */
  val amount: Double?,
  val currency: String,
  val ruleId: String,
  val status: String,
) {
  companion object {
    /** 未估算:留空,不用 0 冒充「算出来是 0 元」。 */
    fun unknown(rowId: Long, status: String): RecomputeResult =
      RecomputeResult(rowId, estimated = false, amountText = "", amount = null, currency = "", ruleId = "", status = status)
  }
}

/**
 * 历史重算的**纯计算部分**(可单测,不碰数据库)。
 *
 * 三条规矩,对应任务书「历史数据」一节:
 * 1. 重算走的是**与生产完全相同的** [PriceResolver] / [PriceEngine],不另写一套公式;
 * 2. 算不出来就是**未知**:`recomputed_*` 留空,绝不写 0;
 * 3. 重算结果只落在 `recomputed_*` 列,`cost` / `estimated_amount` / `original_*` /
 *    `price_*` 快照一个字节都不动 —— 原始结算结果永远留得住,两套数字可以并排看。
 */
object UsageRecomputeEngine {

  /**
   * 一条重算结果 → 待写入的五列(纯函数)。
   *
   * 未估算时 `recomputed_amount` 写 null、文本与币种写空:界面上就是「算不出来」,
   * 而不是「算出来是 0 元」。原始结算列在这里根本没有出现的机会。
   */
  fun writeOf(result: RecomputeResult, at: Long): RecomputeWrite = RecomputeWrite(
    linkedMapOf(
      UsageSchema.Columns.RECOMPUTED_AMOUNT to result.amount,
      UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT to result.amountText,
      UsageSchema.Columns.RECOMPUTED_CURRENCY to result.currency,
      UsageSchema.Columns.RECOMPUTED_AT to at,
      UsageSchema.Columns.RECOMPUTED_RULE_ID to result.ruleId,
    )
  )

  fun plan(
    rows: List<UsageRecomputeRow>,
    config: PriceRuleConfig,
    fallbackOf: (String) -> ModelPrice? = { null },
    fx: FxPolicy = config.fxPolicy(),
  ): List<RecomputeResult> = rows.map { row -> evaluate(row, config, fallbackOf, fx) }

  fun evaluate(
    row: UsageRecomputeRow,
    config: PriceRuleConfig,
    fallbackOf: (String) -> ModelPrice?,
    fx: FxPolicy,
  ): RecomputeResult {
    val outcome: PricingOutcome = PriceResolver.price(config, row.toCall(), fallbackOf(row.model), fx)
    // 生产计价引擎会把内部异常转换成 ERROR 状态;重算不能把它当正常的未估算写回。
    // plan 在事务开始前完整计算,这里失败即整批不写入。
    check(outcome.snapshot.status != com.reimei.intersect.data.pricing.PricingStatus.UNESTIMATED_ERROR) {
      "重算计价异常: ${outcome.snapshot.note}"
    }
    val amount = outcome.originalAmount
    if (!outcome.estimated || amount == null) {
      return RecomputeResult.unknown(row.id, outcome.snapshot.status)
    }
    return RecomputeResult(
      rowId = row.id,
      estimated = true,
      amountText = Decimal.plain(amount),
      amount = Decimal.toDouble(amount),
      currency = outcome.originalCurrency.ifBlank { outcome.snapshot.unitCurrency },
      ruleId = outcome.snapshot.ruleId,
      status = outcome.snapshot.status,
    )
  }
}

/**
 * 重算只允许写这五列 —— 「历史数据保护」的全部内容就是这份清单。
 *
 * 它是常量而不是散在 SQL 里,是为了让单测能钉住「写操作碰到的列集合恰好等于它」:
 * `cost` / `estimated_*` / `original_*` / `price_*` 一个都不许出现。
 */
val RECOMPUTED_COLUMNS: List<String> = listOf(
  UsageSchema.Columns.RECOMPUTED_AMOUNT,
  UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
  UsageSchema.Columns.RECOMPUTED_CURRENCY,
  UsageSchema.Columns.RECOMPUTED_AT,
  UsageSchema.Columns.RECOMPUTED_RULE_ID,
)

/** 一次重算的待写入数据(换成 [ContentValues] 之前的纯数据,方便单测)。 */
data class RecomputeWrite(val values: Map<String, Any?>) {
  val columns: Set<String> get() = values.keys

  fun asContentValues(): ContentValues = ContentValues().apply {
    values.forEach { (key, value) ->
      when (value) {
        null -> putNull(key)
        is Long -> put(key, value)
        is Double -> put(key, value)
        is Int -> put(key, value)
        is String -> put(key, value)
        else -> put(key, value.toString())
      }
    }
  }
}

/** 一次重算的汇总(界面与验收报告都用它)。 */
data class RecomputeSummary(
  val scanned: Int,
  val estimated: Int,
  val unknown: Int,
  /** 真正写进库的行数(只 update 了 `recomputed_*` 五列)。 */
  val written: Int,
  val at: Long,
  /** 未估算行的状态分布(没有价格规则的、冲突的、算错的......分开列)。 */
  val unknownByStatus: Map<String, Int> = emptyMap(),
  /** null: 未尝试(预览或空批次); true/false: 日志持久化结果。 */
  val auditRecorded: Boolean? = null,
) {
  val ran: Boolean get() = scanned > 0
}

/** 提交后单独报告审计失败,不能把已提交的重算说成失败。 */
internal fun recordAudit(summary: RecomputeSummary, record: () -> Unit): RecomputeSummary {
  return try {
    record()
    summary.copy(auditRecorded = true)
  } catch (error: CancellationException) {
    throw error
  } catch (error: Exception) {
    summary.copy(auditRecorded = false)
  }
}

/**
 * 历史重算的**存储层**(只在用户主动触发时调用)。
 *
 * 为什么不跟 [com.reimei.intersect.data.PriceConfigStore.recompute] 共用:那个是阶段 1 的旧口径
 * (直接改 `cost`,让历史账按新单价变),阶段 3 起不再允许那样做 —— 历史费用必须稳定。
 * 这里的重算只写 `recomputed_*`,旧列保持原样。
 */
object UsageRecompute {
  private val writeLock = Any()

  /** 读出待重算的行(只读事实列,不读金额列)。 */
  fun rows(context: Context, range: UsageRange = UsageRange.All): List<UsageRecomputeRow> {
    val result = mutableListOf<UsageRecomputeRow>()
    UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT id, timestamp, key_group_id, provider_id, model_name, model_role, " +
          "prompt_tokens, cached_tokens, completion_tokens " +
          "FROM ${UsageSchema.TABLE_CALL_LOGS}" +
          UsageFilter(range = range).rangeWhere() +
          " ORDER BY timestamp ASC",
        null
      ).use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            UsageRecomputeRow(
              id = cursor.getLong(0),
              timestamp = cursor.getLong(1),
              keyGroupId = cursor.getString(2).orEmpty(),
              providerId = cursor.getString(3).orEmpty(),
              model = cursor.getString(4).orEmpty(),
              modelRole = cursor.getString(5).orEmpty(),
              promptTokens = cursor.getInt(6),
              cachedTokens = cursor.getInt(7),
              completionTokens = cursor.getInt(8),
            )
          )
        }
      }
    return result
  }

  /** 只算不写:让用户可以看一眼「重算会长成什么样」再决定要不要落库。 */
  fun preview(
    context: Context,
    range: UsageRange = UsageRange.All,
    at: Long = System.currentTimeMillis(),
  ): RecomputeSummary {
    val config = PriceRuleStore.load(context)
    val legacy = PriceConfigStore.load(context)
    return summarize(UsageRecomputeEngine.plan(rows(context, range), config, fallback(legacy), fxOf(config, legacy)), at)
  }

  /**
   * 执行重算:**只 update `recomputed_*`**,原始结算列一个都不碰。
   *
   * 重算异常返回 null;协程取消继续向上传播。提交后的日志失败在摘要中单独报告。
   */
  fun run(
    context: Context,
    range: UsageRange = UsageRange.All,
    at: Long = System.currentTimeMillis(),
  ): RecomputeSummary? = synchronized(writeLock) { runCatching {
    val config = PriceRuleStore.load(context)
    val legacy = PriceConfigStore.load(context)
    val plan = UsageRecomputeEngine.plan(rows(context, range), config, fallback(legacy), fxOf(config, legacy))
    if (plan.isEmpty()) return@synchronized RecomputeSummary(0, 0, 0, 0, at)
    val db = UsageDb.of(context).writableDatabase
    var written = 0
    db.beginTransaction()
    try {
      plan.forEach { item ->
        // 写入列由 RECOMPUTED_COLUMNS 说了算:这里只把纯数据换成 ContentValues
        val values = UsageRecomputeEngine.writeOf(item, at).asContentValues()
        written += db.update(
          UsageSchema.TABLE_CALL_LOGS,
          values,
          "${UsageSchema.Columns.ID} = ?",
          arrayOf(item.rowId.toString())
        )
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    val summary = summarize(plan, at, written)
    // 执行记录(时间/范围/条数/规则分布):重算前后都能对上,不改 DB、不加迁移
    recordAudit(summary) { UsageRecomputeLog.record(context, summary, plan, range) }
  }.getOrElse {
    if (it is CancellationException) throw it
    null
  } }

  /**
   * 清掉重算结果(回到「只看原始结算」的状态);返回清掉的行数。
   *
   * [range] 必须和界面上「已重算 N 条」的统计区间一致 —— 只按当前区间统计却清全表,
   * 会让用户以为"只是清了这一段"。无匹配行返回 0;数据库失败向调用方抛出。
   */
  fun clear(context: Context, range: UsageRange = UsageRange.All): Int = synchronized(writeLock) {
    UsageDb.of(context).writableDatabase.update(
      UsageSchema.TABLE_CALL_LOGS,
      ContentValues().apply {
        putNull(UsageSchema.Columns.RECOMPUTED_AMOUNT)
        put(UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT, "")
        put(UsageSchema.Columns.RECOMPUTED_CURRENCY, "")
        putNull(UsageSchema.Columns.RECOMPUTED_AT)
        put(UsageSchema.Columns.RECOMPUTED_RULE_ID, "")
      },
      "${UsageSchema.Columns.RECOMPUTED_AT} IS NOT NULL" + rangeSql(range),
      null
    )
  }

  /** 时间区间 → `AND timestamp >= ?` 形式(与 [UsageFilter.rangeWhere] 同口径,这里不用拼 WHERE)。 */
  private fun rangeSql(range: UsageRange): String = buildString {
    range.fromMs?.let { append(" AND ${UsageSchema.Columns.TIMESTAMP} >= ").append(it) }
    range.toMs?.let { append(" AND ${UsageSchema.Columns.TIMESTAMP} <= ").append(it) }
  }

  /**
   * 已落库的重算结果概览:统计行数及各币种的重算金额。
   * 不推测原金额币种,也不计算无法可靠比较的差额。查询或遍历失败时抛出异常,不返回部分统计。
   */
  fun stored(context: Context, range: UsageRange = UsageRange.All): StoredRecompute {
    var recomputed = 0
    val byCurrency = LinkedHashMap<String, java.math.BigDecimal>()
    val timeFilter = buildString {
      range.fromMs?.let { append(" AND timestamp >= ").append(it) }
      range.toMs?.let { append(" AND timestamp <= ").append(it) }
    }
    UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT ${UsageSchema.Columns.RECOMPUTED_CURRENCY}, ${UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT} " +
          "FROM ${UsageSchema.TABLE_CALL_LOGS} WHERE ${UsageSchema.Columns.RECOMPUTED_AT} IS NOT NULL" + timeFilter,
        null
      ).use { cursor ->
        while (cursor.moveToNext()) {
          recomputed++
          val currency = cursor.getString(0).orEmpty().uppercase(Locale.US)
          val newText = cursor.getString(1).orEmpty()
          if (currency.isEmpty() || newText.isEmpty()) continue
          val newAmount = Decimal.parse(newText) ?: continue
          byCurrency[currency] = Decimal.add(byCurrency[currency] ?: Decimal.ZERO, newAmount)
        }
      }
    return StoredRecompute(
      recomputedRows = recomputed,
      byCurrency = byCurrency,
    )
  }

  private fun summarize(plan: List<RecomputeResult>, at: Long, written: Int = 0): RecomputeSummary {
    val estimated = plan.count { it.estimated }
    val unknownRows = plan.filterNot { it.estimated }
    return RecomputeSummary(
      scanned = plan.size,
      estimated = estimated,
      unknown = unknownRows.size,
      written = written,
      at = at,
      unknownByStatus = unknownRows.groupingBy { it.status }.eachCount(),
    )
  }

  /** 兜底价:与生产链路一致 —— 阶段 1/2 的内置参考价(用户改过的优先)。 */
  private fun fallback(legacy: PriceConfig): (String) -> ModelPrice? {
    return { model -> legacy.priceOf(model).takeIf { it != Pricing.UNKNOWN_PRICE } }
  }

  private fun fxOf(config: PriceRuleConfig, legacy: PriceConfig): FxPolicy {
    return FxPolicy(
      targetCurrency = config.targetCurrency,
      // 汇率一律来自用户配置:没有配置就不换算,绝不自己猜一个
      rates = mapOf("USD" to Decimal.of(legacy.usdToCny)) + config.fxRates,
      source = "user",
    )
  }
}

/** 已落库的重算结果概览。 */
data class StoredRecompute(
  val recomputedRows: Int,
  val byCurrency: Map<String, java.math.BigDecimal>,
) {
  val hasResult: Boolean get() = recomputedRows > 0

}
