package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.PricingStatus
import java.math.BigDecimal
import java.util.Locale

/**
 * 一条历史结算记录 + 它当时的**价格快照** + 现价重算结果(阶段 4-B 的「历史结算管理」用)。
 *
 * 为什么要有这个类:[UsageAnalytics.records] 是给「明细」页看的(时间、token、金额、状态),
 * 而结算管理要看的是**当时那一笔是按哪条规则、哪个时段、哪几档单价算出来的** ——
 * 这些列在 v3 schema 里全都有(`price_unit_*` / `price_rule_*` / `pricing_timezone` / `price_preset_*`),
 * 只是之前没有任何读取点。这里只读,不改任何既有查询。
 *
 * 两组金额**永远并存、互不覆盖**:
 * - 原始结算:[amountText] / [currency] / [pricingStatus](历史账,改价格不会动它);
 * - 现价重算:[recomputedAmountText] / [recomputedCurrency] / [recomputedAt] / [recomputedRuleId]。
 */
data class SettlementRow(
  val id: Long,
  val timestamp: Long,
  val providerId: String,
  val apiConfigId: String,
  val model: String,
  val modelRole: String,
  val promptTokens: Int,
  val cachedTokens: Int,
  val completionTokens: Int,
  /* ---- 原始结算 ---- */
  val amountText: String,
  val currency: String,
  val pricingStatus: String,
  val meteringStatus: String,
  /* ---- 价格快照(结算当时用的那条规则与那一档价)---- */
  val ruleId: String,
  val ruleVersion: Int,
  val ruleType: String,
  val ruleSource: String,
  val periodLabel: String,
  val unitTokens: Long,
  val unitCurrency: String,
  val unitInput: String,
  val unitCacheHit: String,
  val unitCacheMiss: String,
  val unitOutput: String,
  val timeZoneId: String,
  val localTime: String,
  val presetId: String,
  val presetVersion: Int,
  /* ---- 现价重算(用户主动触发过才有)---- */
  val recomputedAmountText: String = "",
  val recomputedCurrency: String = "",
  val recomputedAt: Long = 0L,
  val recomputedRuleId: String = "",
) {
  /** 有没有重算过。重算从没跑过的行,界面上整块不渲染。 */
  val hasRecompute: Boolean get() = recomputedAt > 0L

  /** 重算过但**算不出来**(没有规则 / 冲突 / 时区非法):金额留空,不显示 0。 */
  val recomputeUnknown: Boolean get() = hasRecompute && recomputedAmountText.isBlank()

  val estimated: Boolean get() = PricingStatus.isEstimated(pricingStatus)

  /** 有没有价格快照。历史行(阶段 1/2)可能整块为空 —— 那就显示「无价格快照」,不去猜。 */
  val hasSnapshot: Boolean get() = ruleId.isNotBlank() || unitCurrency.isNotBlank() || periodLabel.isNotBlank()

  /** 重算差额(仅同币种可比);跨币种相减没有意义,返回 null 表示「不比较」。 */
  fun delta(): BigDecimal? = SettlementMath.delta(this)
}

/** 结算列表的分段筛选。 */
enum class SettlementFilter(val label: String) {
  All("全部"),
  Recomputed("已重算"),
  Pending("未重算"),
  Unestimated("未估算"),
}

/** 按币种分开的历史结算合计(界面顶部那几行,不同币种不相加)。 */
data class SettlementTotals(
  val rows: Int = 0,
  val estimatedRows: Int = 0,
  /** 「该有金额但算不出来」(无规则 / 冲突 / 时区非法 / 计算异常);**不含**历史未知。 */
  val unestimatedRows: Int = 0,
  /** 历史数据没有价格信息(阶段 1/2 的流水,`pricing_status` 为空或 `unknown`)。 */
  val unknownRows: Int = 0,
  val recomputedRows: Int = 0,
  /** 币种(大写;未知币种用空串)→ 原始结算合计。 */
  val originalByCurrency: Map<String, java.math.BigDecimal> = emptyMap(),
  /** 币种 → 现价重算合计。 */
  val recomputedByCurrency: Map<String, java.math.BigDecimal> = emptyMap(),
) {
  val hasAny: Boolean get() = rows > 0

  /**
   * 需要展示的币种:原始与重算的**并集**。
   *
   * 必须取并集 —— 重算可能用另一条不同币种的规则(例如原来是 USD、现在配了 CNY 规则),
   * 只遍历原始币种会把这类重算金额整块丢掉。
   */
  val currencies: List<String>
    get() = (originalByCurrency.keys + recomputedByCurrency.keys).filter { it.isNotBlank() }.distinct().sorted()

  /** 是否还有未知币种的记录(空 key 桶),界面要提示「未参与合计」。 */
  val hasUnknownCurrency: Boolean
    get() = originalByCurrency.containsKey("") || recomputedByCurrency.containsKey("")
}

/** 金额比较的纯函数部分(可 JVM 单测)。 */
object SettlementMath {

  /**
   * 把若干「币种 + 金额文本」按币种分组合计。
   *
   * 三条规矩:空文本 / 解析不出来的金额**不参与**合计(它们代表「未估算」,不是 0);
   * 币种统一大写后分组,避免 `cny` 与 `CNY` 被拆成两行;未知币种归到一个空 key 桶里,
   * 既不丢掉这几笔,也不把它们悄悄并进人民币。
   */
  fun sumByCurrency(items: List<Pair<String, String>>): Map<String, java.math.BigDecimal> {
    val sums = LinkedHashMap<String, java.math.BigDecimal>()
    items.forEach { (currency, text) ->
      val value = Decimal.parse(text.trim()) ?: return@forEach
      val key = currency.trim().uppercase(Locale.US)
      sums[key] = Decimal.add(sums[key] ?: Decimal.ZERO, value)
    }
    return sums
  }

  /**
   * 重算前后差额:**只在币种相同且两个金额都解析得出来时**才给数。
   *
   * 跨币种相减没有意义(决策 2),所以宁可返回 null 让界面写「币种不同,不比较」,
   * 也不换算一个看起来合理的数字出来。
   */
  fun delta(row: SettlementRow): BigDecimal? {
    if (!row.hasRecompute || row.recomputeUnknown) return null
    val currency = row.currency.trim().uppercase(Locale.US)
    val recomputedCurrency = row.recomputedCurrency.trim().uppercase(Locale.US)
    if (currency.isEmpty() || currency != recomputedCurrency) return null
    val original = Decimal.parse(row.amountText) ?: return null
    val recomputed = Decimal.parse(row.recomputedAmountText) ?: return null
    return recomputed.subtract(original)
  }
}

/**
 * 历史结算的**只读**查询。
 *
 * 只做两件事:按分段条件分页读行、数行数。写操作一律在 [UsageRecompute] 里
 * (它只 update `recomputed_*` 五列),这里不提供任何 UPDATE。
 */
object UsageSettlement {

  /** 快照/结算列清单(顺序即游标下标;测试会钉住「快照列都在里面」)。 */
  val COLUMNS: List<String> = listOf(
    UsageSchema.Columns.ID,
    UsageSchema.Columns.TIMESTAMP,
    UsageSchema.Columns.PROVIDER_ID,
    UsageSchema.Columns.KEY_GROUP_ID,
    UsageSchema.Columns.MODEL_NAME,
    UsageSchema.Columns.MODEL_ROLE,
    UsageSchema.Columns.PROMPT_TOKENS,
    UsageSchema.Columns.CACHED_TOKENS,
    UsageSchema.Columns.COMPLETION_TOKENS,
    UsageSchema.Columns.PRICE_AMOUNT_TEXT,
    UsageSchema.Columns.ORIGINAL_CURRENCY,
    UsageSchema.Columns.PRICING_STATUS,
    UsageSchema.Columns.METERING_STATUS,
    // 价格快照:结算当时用的规则与档位
    UsageSchema.Columns.PRICE_RULE_ID,
    UsageSchema.Columns.PRICE_RULE_VERSION,
    UsageSchema.Columns.PRICE_RULE_TYPE,
    UsageSchema.Columns.PRICE_RULE_SOURCE,
    UsageSchema.Columns.PRICE_PERIOD_LABEL,
    UsageSchema.Columns.PRICE_UNIT_TOKENS,
    UsageSchema.Columns.PRICE_UNIT_CURRENCY,
    UsageSchema.Columns.PRICE_UNIT_INPUT,
    UsageSchema.Columns.PRICE_UNIT_CACHE_HIT,
    UsageSchema.Columns.PRICE_UNIT_CACHE_MISS,
    UsageSchema.Columns.PRICE_UNIT_OUTPUT,
    UsageSchema.Columns.PRICING_TIMEZONE,
    UsageSchema.Columns.PRICING_LOCAL_TIME,
    UsageSchema.Columns.PRICE_PRESET_ID,
    UsageSchema.Columns.PRICE_PRESET_VERSION,
    // 现价重算结果(与原始结算并存)
    UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
    UsageSchema.Columns.RECOMPUTED_CURRENCY,
    UsageSchema.Columns.RECOMPUTED_AT,
    UsageSchema.Columns.RECOMPUTED_RULE_ID,
  )

  /** 分段 → 附加 WHERE 条件(纯函数,可单测)。 */
  fun conditions(filter: SettlementFilter): List<String> = when (filter) {
    SettlementFilter.All -> emptyList()
    SettlementFilter.Recomputed -> listOf("${UsageSchema.Columns.RECOMPUTED_AT} IS NOT NULL")
    SettlementFilter.Pending -> listOf("${UsageSchema.Columns.RECOMPUTED_AT} IS NULL")
    // 「未估算」按阶段 3 的定义:既不是 estimated,也不是「历史数据未知」
    SettlementFilter.Unestimated -> listOf(
      "${UsageSchema.Columns.PRICING_STATUS} NOT IN ('${PricingStatus.ESTIMATED}', '${PricingStatus.UNKNOWN}')",
      "${UsageSchema.Columns.PRICING_STATUS} IS NOT NULL",
    )
  }

  fun orderBy(): String = "${UsageSchema.Columns.TIMESTAMP} DESC, ${UsageSchema.Columns.ID} DESC"

  fun page(
    context: Context,
    range: UsageRange = UsageRange.All,
    filter: SettlementFilter = SettlementFilter.All,
    limit: Int = 20,
    offset: Int = 0,
  ): List<SettlementRow> {
    val result = mutableListOf<SettlementRow>()
    UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT ${COLUMNS.joinToString(", ")} FROM ${UsageSchema.TABLE_CALL_LOGS}" +
          UsageFilter(range = range).rangeWhere(conditions(filter)) +
          " ORDER BY ${orderBy()} LIMIT ? OFFSET ?",
        arrayOf(limit.coerceIn(1, 500).toString(), offset.coerceAtLeast(0).toString())
      ).use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            SettlementRow(
              id = cursor.getLong(0),
              timestamp = cursor.getLong(1),
              providerId = cursor.getString(2).orEmpty(),
              apiConfigId = cursor.getString(3).orEmpty(),
              model = cursor.getString(4).orEmpty(),
              modelRole = cursor.getString(5).orEmpty(),
              promptTokens = cursor.getInt(6),
              cachedTokens = cursor.getInt(7),
              completionTokens = cursor.getInt(8),
              amountText = cursor.getString(9).orEmpty(),
              currency = cursor.getString(10).orEmpty(),
              pricingStatus = cursor.getString(11).orEmpty(),
              meteringStatus = cursor.getString(12).orEmpty(),
              ruleId = cursor.getString(13).orEmpty(),
              ruleVersion = cursor.getInt(14),
              ruleType = cursor.getString(15).orEmpty(),
              ruleSource = cursor.getString(16).orEmpty(),
              periodLabel = cursor.getString(17).orEmpty(),
              unitTokens = cursor.getLong(18),
              unitCurrency = cursor.getString(19).orEmpty(),
              unitInput = cursor.getString(20).orEmpty(),
              unitCacheHit = cursor.getString(21).orEmpty(),
              unitCacheMiss = cursor.getString(22).orEmpty(),
              unitOutput = cursor.getString(23).orEmpty(),
              timeZoneId = cursor.getString(24).orEmpty(),
              localTime = cursor.getString(25).orEmpty(),
              presetId = cursor.getString(26).orEmpty(),
              presetVersion = cursor.getInt(27),
              recomputedAmountText = cursor.getString(28).orEmpty(),
              recomputedCurrency = cursor.getString(29).orEmpty(),
              recomputedAt = if (cursor.isNull(30)) 0L else cursor.getLong(30),
              recomputedRuleId = cursor.getString(31).orEmpty(),
            )
          )
        }
      }
    return result
  }

  /**
   * 区间内的按币种合计 + 计数。
   *
   * 为什么在 Kotlin 里累加而不是 `SUM()`:金额的权威列是**定点文本**
   * (`price_amount_text` / `recomputed_amount_text`),`SUM(REAL)` 会经过浮点,
   * 几千条加起来能差出几分钱 —— 对账场景下这是不能被接受的。
   */
  fun totals(context: Context, range: UsageRange = UsageRange.All): SettlementTotals {
    val original = mutableListOf<Pair<String, String>>()
    val recomputed = mutableListOf<Pair<String, String>>()
    var rows = 0
    var estimated = 0
    var unestimated = 0
    var unknown = 0
    var recomputedRows = 0
    UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT ${UsageSchema.Columns.PRICING_STATUS}, ${UsageSchema.Columns.RECOMPUTED_AT}, " +
          "${UsageSchema.Columns.PRICE_AMOUNT_TEXT}, ${UsageSchema.Columns.ORIGINAL_CURRENCY}, " +
          "${UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT}, ${UsageSchema.Columns.RECOMPUTED_CURRENCY} " +
          "FROM ${UsageSchema.TABLE_CALL_LOGS}" + UsageFilter(range = range).rangeWhere(),
        null
      ).use { cursor ->
        while (cursor.moveToNext()) {
          rows++
          val status = cursor.getString(0).orEmpty()
          // 与 SettlementFilter.Unestimated 同一口径:历史未知既不算已估算,也不算未估算
          when {
            PricingStatus.isEstimated(status) -> estimated++
            PricingStatus.isUnestimated(status) -> unestimated++
            else -> unknown++
          }
          val currency = cursor.getString(3).orEmpty()
          original.add(currency to cursor.getString(2).orEmpty())
          if (!cursor.isNull(1)) {
            recomputedRows++
            recomputed.add(cursor.getString(5).orEmpty() to cursor.getString(4).orEmpty())
          }
        }
      }
    return SettlementTotals(
      rows = rows,
      estimatedRows = estimated,
      unestimatedRows = unestimated,
      unknownRows = unknown,
      recomputedRows = recomputedRows,
      originalByCurrency = SettlementMath.sumByCurrency(original),
      recomputedByCurrency = SettlementMath.sumByCurrency(recomputed),
    )
  }

  fun count(
    context: Context,
    range: UsageRange = UsageRange.All,
    filter: SettlementFilter = SettlementFilter.All,
  ): Int = UsageDb.of(context).readableDatabase.rawQuery(
      "SELECT COUNT(*) FROM ${UsageSchema.TABLE_CALL_LOGS}" +
        UsageFilter(range = range).rangeWhere(conditions(filter)),
      null
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
}
