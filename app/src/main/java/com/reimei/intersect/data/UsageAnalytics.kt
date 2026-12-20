package com.reimei.intersect.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.reimei.intersect.data.pricing.Decimal
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PricingStatus
import java.math.BigDecimal
import java.util.Locale

/**
 * 阶段 3 的聚合维度。
 *
 * 全部落在**既有列**上,没有为统计新增任何维度字段(见任务书「复用现有字段」):
 * 角色卡 / 服务商 / API 配置 / 模型 / 模型角色 / 日期 / 计价币种。
 *
 * 日期维度不是列,而是 `strftime` 出来的本地日历日(与阶段 1 的按天曲线同一口径)。
 */
enum class UsageDimensionV3(val key: String, val label: String, val column: String?) {
  Character("character_id", "角色卡", UsageSchema.Columns.CHARACTER_ID),
  Provider("provider_id", "服务商", UsageSchema.Columns.PROVIDER_ID),
  ApiConfig("key_group_id", "API 配置", UsageSchema.Columns.KEY_GROUP_ID),
  Model("model_name", "模型", UsageSchema.Columns.MODEL_NAME),
  ModelRole("model_role", "模型角色", UsageSchema.Columns.MODEL_ROLE),
  Day("day", "日期", null),
  Currency("currency", "计价币种", UsageSchema.Columns.ESTIMATED_CURRENCY);

  /** 分组表达式;日期维度走本地日历日。 */
  val expression: String
    get() = column ?: "strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime')"

  /** 这一维的空值算「未记录」还是直接排除?币种为空的行在币种维度里没有意义,排除。 */
  val skipEmpty: Boolean get() = this != Day

  companion object {
    fun ofKey(key: String?): UsageDimensionV3? = entries.firstOrNull { it.key == key?.trim() }
  }
}

/**
 * 一个维度切片。
 *
 * 金额按**币种**分开:`estimatedByCurrency` 里可能同时有 CNY 与 USD。
 * 把不同币种加到一起是错的(除非先换算),所以类型上就不给「一个总数」,
 * 想汇总必须先选币种或显式换汇。
 */
data class UsageSlice(
  val key: String,
  val requests: Long,
  val promptTokens: Long,
  val cachedTokens: Long,
  val completionTokens: Long,
  /** 估算币种 → 金额。未估算的流水**不在**这里面(它们没有金额,不是 0 元)。 */
  val estimatedByCurrency: Map<String, BigDecimal>,
  val unestimatedRequests: Long,
  /** 这些请求里费用状态是「未知」的条数(历史数据)。 */
  val unknownPricingRequests: Long,
) {
  val totalTokens: Long get() = promptTokens + completionTokens

  fun amountOf(currency: String): BigDecimal =
    estimatedByCurrency.entries.firstOrNull { it.key.equals(currency, ignoreCase = true) }?.value ?: Decimal.ZERO
}

/** 区间合计(同样按币种分开)。 */
data class UsageTotals(
  val requests: Long,
  val estimatedRequests: Long,
  val unestimatedRequests: Long,
  val unknownPricingRequests: Long,
  val promptTokens: Long,
  val cachedTokens: Long,
  val completionTokens: Long,
  val byCurrency: Map<String, BigDecimal>,
  /** 未计量事件(没有 token 的那些请求)按状态计数。 */
  val unmeteredEvents: Map<String, Long>,
) {
  val totalTokens: Long get() = promptTokens + completionTokens

  val unmeteredCount: Long get() = unmeteredEvents.values.sum()
}

/**
 * 统计完整率快照:回答「这段时间为什么不是每笔都有钱」。
 *
 * 两件事要分开看(阶段 3 的口径):
 * - [unmeteredByStatus]:Token 都没记下来的请求(服务商没回 usage / 失败 / 取消);
 * - [unestimatedByStatus]:Token 记下来了,但没有价格规则能算钱。
 */
data class UsageCoverage(
  val requests: Long,
  val estimatedRequests: Long,
  val unestimatedByStatus: Map<String, Long>,
  val unmeteredByStatus: Map<String, Long>,
) {
  /** 已有费用的比例;没有请求时返回 0(不是 100%,避免「空数据看起来完美」)。 */
  val estimatedRatio: Double get() = if (requests <= 0L) 0.0 else estimatedRequests.toDouble() / requests

  val unmeteredTotal: Long get() = unmeteredByStatus.values.sum()
}

/** 一条请求明细(P2 的「请求明细页面」数据源)。 */
data class UsageRecord(
  val id: Long,
  val timestamp: Long,
  val characterId: String,
  val providerId: String,
  val apiConfigId: String,
  val model: String,
  val modelRole: String,
  val promptTokens: Int,
  val cachedTokens: Int,
  val completionTokens: Int,
  val totalTokens: Int,
  val amountText: String,
  val currency: String,
  val pricingStatus: String,
  val meteringStatus: String,
  val priceRuleId: String,
  val pricePeriodLabel: String,
  val pricingLocalTime: String,
  /**
   * 用户主动重算后的结果(阶段 3)。四个字段一起看:
   * [recomputedAt] 为 0 表示「没重算过」;[recomputedAmountText] 为空但重算过 = 「按现价也算不出来」。
   * **原始结算结果仍然在上面那几个字段里**,两者并存,互不覆盖。
   */
  val recomputedAmountText: String = "",
  val recomputedCurrency: String = "",
  val recomputedAt: Long = 0L,
  val recomputedRuleId: String = "",
  /** 这条流水的价格快照来自哪份官方预设(空 = 不是预设来的)。 */
  val pricePresetId: String = "",
  /* ---- 阶段 4 补上的事实列(全部带默认值,旧构造点不受影响)---- */
  /** 请求耗时(毫秒);null = 当时没记。 */
  val latencyMs: Long? = null,
  /** 请求结果(success / error / cancelled ...),见 [UsageStatus]。 */
  val status: String = "",
  /** 是否流式请求。 */
  val isStream: Boolean = false,
  /** 缓存写入 token(部分服务商单独计费的写缓存)。 */
  val cacheWriteTokens: Int = 0,
  /** 推理 token(思考模型单独统计的那部分)。 */
  val reasoningTokens: Int = 0,
)

/** 聚合用的中间行:一条 SQL 结果 = 一个「维度值 × 币种 × 计价状态」桶。 */
data class UsageAggregateRow(
  val key: String,
  val currency: String,
  val pricingStatus: String,
  val requests: Long,
  val promptTokens: Long,
  val cachedTokens: Long,
  val completionTokens: Long,
  /** 该桶内的金额合计(`estimated_amount` 是 REAL,这里按它的十进制文本转回来)。 */
  val amount: BigDecimal,
)

/**
 * 纯聚合逻辑:输入是已经从 SQL 取回的桶,输出是切片 / 合计。
 *
 * 特意做成纯函数:SQL 只能在真机 / instrumented 测试里跑,而「币种要分开、
 * 未估算不能混进金额」这类规则必须能在 JVM 单测里钉住。
 */
object UsageAggregator {

  fun slices(rows: List<UsageAggregateRow>): List<UsageSlice> =
    rows.groupBy { it.key }.map { (key, bucket) ->
      UsageSlice(
        key = key,
        requests = bucket.sumOf { it.requests },
        promptTokens = bucket.sumOf { it.promptTokens },
        cachedTokens = bucket.sumOf { it.cachedTokens },
        completionTokens = bucket.sumOf { it.completionTokens },
        estimatedByCurrency = amounts(bucket),
        unestimatedRequests = bucket.filter { PricingStatus.isUnestimated(it.pricingStatus) }.sumOf { it.requests },
        unknownPricingRequests = bucket.filter { it.pricingStatus == PricingStatus.UNKNOWN || it.pricingStatus.isBlank() }
          .sumOf { it.requests },
      )
    }.sortedWith(compareByDescending<UsageSlice> { it.totalTokens }.thenBy { it.key })

  fun totals(rows: List<UsageAggregateRow>, unmeteredEvents: Map<String, Long> = emptyMap()): UsageTotals =
    UsageTotals(
      requests = rows.sumOf { it.requests },
      estimatedRequests = rows.filter { PricingStatus.isEstimated(it.pricingStatus) }.sumOf { it.requests },
      unestimatedRequests = rows.filter { PricingStatus.isUnestimated(it.pricingStatus) }.sumOf { it.requests },
      unknownPricingRequests = rows.filter { it.pricingStatus == PricingStatus.UNKNOWN || it.pricingStatus.isBlank() }
        .sumOf { it.requests },
      promptTokens = rows.sumOf { it.promptTokens },
      cachedTokens = rows.sumOf { it.cachedTokens },
      completionTokens = rows.sumOf { it.completionTokens },
      byCurrency = amounts(rows),
      unmeteredEvents = unmeteredEvents,
    )

  /** 只累加**已估算**的行,并按币种分开 —— 未估算的行没有金额,不是 0 元。 */
  private fun amounts(rows: List<UsageAggregateRow>): Map<String, BigDecimal> {
    val result = LinkedHashMap<String, BigDecimal>()
    rows.filter { PricingStatus.isEstimated(it.pricingStatus) }.forEach { row ->
      val currency = row.currency.ifBlank { "unknown" }.uppercase(Locale.US)
      result[currency] = Decimal.add(result[currency] ?: Decimal.ZERO, row.amount)
    }
    return result
  }
}

/**
 * 明细排序。
 *
 * 全部在 SQL 里排序,不把整表捞进内存再排:分页要靠 SQL 的 LIMIT/OFFSET,
 * 内存排序会和分页打架(而且列表可能只有一百行的印象是错的)。
 *
 * Token / 费用排序只作用于**已计量流水表**:未计量事件单独一张表、单独一个分段,
 * 它们没有 token 也没有金额,不参与这里的任何排序。
 */
enum class UsageRecordSort(val label: String, val orderBy: String) {
  Time("时间", "timestamp DESC, id DESC"),
  Tokens("Token", "total_tokens DESC, id DESC"),
  Cost("费用", "estimated_amount DESC, id DESC"),
}

/**
 * 切片与明细的等值过滤(阶段 4 的「点排行进详情」用)。
 *
 * 每个字段都可空,**默认全空 ⇒ 不加任何条件**,SQL 与阶段 3 完全一致。
 * 值来自库里的 key,统一用参数绑定,不拼字符串。
 */
data class UsageSliceFilter(
  val characterId: String? = null,
  val providerId: String? = null,
  val apiConfigId: String? = null,
  val model: String? = null,
  val modelRole: String? = null,
) {
  /** 列名 → 值,顺序固定(WHERE 占位符与参数一一对应)。 */
  fun pairs(): List<Pair<String, String>> = listOfNotNull(
    characterId?.let { UsageSchema.Columns.CHARACTER_ID to it },
    providerId?.let { UsageSchema.Columns.PROVIDER_ID to it },
    apiConfigId?.let { UsageSchema.Columns.KEY_GROUP_ID to it },
    model?.let { UsageSchema.Columns.MODEL_NAME to it },
    modelRole?.let { UsageSchema.Columns.MODEL_ROLE to it },
  )

  fun isEmpty(): Boolean = pairs().isEmpty()

  /** 附加到 WHERE 里的条件(不带 WHERE 关键字,由调用方拼)。 */
  fun conditions(): List<String> = pairs().map { "${it.first} = ?" }

  fun args(): Array<String> = pairs().map { it.second }.toTypedArray()
}

/**
 * 多维聚合查询接口(数据层,P1)。
 *
 * 本阶段只交付查询能力,不动统计页面:页面重构是后续的事,先把「按什么维度都能查」
 * 和「币种不许混加」这两条定死。
 *
 * 所有查询都只读;多数查询在数据库不可用时返回空结果,让界面显示「暂无数据」
 * 而不是崩掉(统计库在迁移失败时本来就可能不可用)。
 */
object UsageAnalytics {

  /** 按维度切片。 */
  fun slices(
    context: Context,
    dimension: UsageDimensionV3,
    range: UsageRange = UsageRange.All,
    filter: UsageSliceFilter? = null,
  ): List<UsageSlice> = UsageAggregator.slices(aggregate(context, dimension, range, filter = filter))

  /** 一次按模型和本地日期聚合已计量流水;空白模型统一归入空 key。读取失败时抛出异常,不返回部分数据。 */
  fun modelDays(context: Context, range: UsageRange = UsageRange.All): Map<String, List<UsageDayPoint>> {
    val rows = mutableListOf<Pair<String, UsageDayPoint>>()
    run {
      val model = "CASE WHEN TRIM(COALESCE(model_name, '')) = '' THEN '' ELSE model_name END"
      val day = UsageDimensionV3.Day.expression
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT $model AS model, $day AS day, SUM(prompt_tokens), SUM(cached_tokens), " +
          "SUM(completion_tokens), COUNT(*) FROM ${UsageSchema.TABLE_CALL_LOGS}" +
          UsageFilter(range = range).rangeWhere() + " GROUP BY model, day", null
      ).use { cursor ->
        while (cursor.moveToNext()) {
          val date = cursor.getString(1).orEmpty()
          val index = UsageDays.civilDayIndex(date) ?: continue
          rows.add(cursor.getString(0).orEmpty() to UsageDayPoint(date, index, cursor.getLong(2), cursor.getLong(3), cursor.getLong(4), cursor.getLong(5)))
        }
      }
    }
    return groupModelDays(rows)
  }

  /** 区间合计(含未计量事件计数)。 */
  fun totals(context: Context, range: UsageRange = UsageRange.All): UsageTotals =
    UsageAggregator.totals(
      aggregate(context, UsageDimensionV3.Currency, range, mergeKey = true),
      unmeteredByStatus(context, range),
    )

  /** 未计量事件按维度计数(粒度与 [slices] 对齐,方便并列展示)。 */
  fun unmeteredByDimension(
    context: Context,
    dimension: UsageDimensionV3,
    range: UsageRange = UsageRange.All,
  ): Map<String, Long> {
    val result = linkedMapOf<String, Long>()
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT ${dimension.expression} AS k, COUNT(*) FROM ${UsageSchema.TABLE_UNMETERED}" +
          UsageFilter(range = range).rangeWhere() + " GROUP BY k",
        null
      ).use { cursor ->
        while (cursor.moveToNext()) {
          val key = cursor.getString(0).orEmpty()
          if (dimension.skipEmpty && key.isEmpty()) continue
          result[key] = cursor.getLong(1)
        }
      }
    }
    return result
  }

  fun unmeteredByStatus(context: Context, range: UsageRange = UsageRange.All): Map<String, Long> =
    UsageUnmetered.counts(context, range)

  /** 计价状态分布(estimated / unestimated_no_rule / conflict / unknown ...)。 */
  fun pricingStatusCounts(context: Context, range: UsageRange = UsageRange.All): Map<String, Long> =
    countBy(context, UsageSchema.TABLE_CALL_LOGS, UsageSchema.Columns.PRICING_STATUS, range)

  /** 计量状态分布(recorded / missing_usage ...)。 */
  fun meteringStatusCounts(context: Context, range: UsageRange = UsageRange.All): Map<String, Long> =
    countBy(context, UsageSchema.TABLE_CALL_LOGS, UsageSchema.Columns.METERING_STATUS, range)

  /** 完整率快照:给统计页顶部那行「覆盖情况」用。 */
  fun coverage(context: Context, range: UsageRange = UsageRange.All): UsageCoverage {
    val pricing = pricingStatusCounts(context, range)
    return UsageCoverage(
      requests = pricing.values.sum(),
      estimatedRequests = pricing[PricingStatus.ESTIMATED] ?: 0L,
      unestimatedByStatus = pricing.filterKeys { PricingStatus.isUnestimated(it) },
      unmeteredByStatus = unmeteredByStatus(context, range),
    )
  }

  /**
   * 已落库的历史重算结果概览。
   *
   * 与 [totals] / [slices] 并列而不是混进去:**原始结算永远是统计口径**,重算结果只作为
   * 对照信息(「按现在的价格会是多少」)。两者混加会得到既不原始也不新的数字。
   */
  fun recomputed(context: Context, range: UsageRange = UsageRange.All): StoredRecompute =
    UsageRecompute.stored(context, range)

  /** 请求明细(倒序,分页)。 */
  fun records(
    context: Context,
    range: UsageRange = UsageRange.All,
    limit: Int = 100,
    offset: Int = 0,
    filter: UsageSliceFilter? = null,
    sort: UsageRecordSort = UsageRecordSort.Time,
  ): List<UsageRecord> {
    val result = mutableListOf<UsageRecord>()
    val columns = listOf(
      UsageSchema.Columns.ID,
      UsageSchema.Columns.TIMESTAMP,
      UsageSchema.Columns.CHARACTER_ID,
      UsageSchema.Columns.PROVIDER_ID,
      UsageSchema.Columns.KEY_GROUP_ID,
      UsageSchema.Columns.MODEL_NAME,
      UsageSchema.Columns.MODEL_ROLE,
      UsageSchema.Columns.PROMPT_TOKENS,
      UsageSchema.Columns.CACHED_TOKENS,
      UsageSchema.Columns.COMPLETION_TOKENS,
      UsageSchema.Columns.TOTAL_TOKENS,
      UsageSchema.Columns.PRICE_AMOUNT_TEXT,
      UsageSchema.Columns.ORIGINAL_CURRENCY,
      UsageSchema.Columns.ESTIMATED_CURRENCY,
      UsageSchema.Columns.PRICING_STATUS,
      UsageSchema.Columns.METERING_STATUS,
      UsageSchema.Columns.PRICE_RULE_ID,
      UsageSchema.Columns.PRICE_PERIOD_LABEL,
      UsageSchema.Columns.PRICING_LOCAL_TIME,
      // 原始结算与新重算结果并存:两套数字都要能查出来
      UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT,
      UsageSchema.Columns.RECOMPUTED_CURRENCY,
      UsageSchema.Columns.RECOMPUTED_AT,
      UsageSchema.Columns.RECOMPUTED_RULE_ID,
      UsageSchema.Columns.PRICE_PRESET_ID,
      // 阶段 4:明细页要显示的事实列(只追加在末尾,老列下标一个都没动)
      UsageSchema.Columns.LATENCY_MS,
      UsageSchema.Columns.STATUS,
      UsageSchema.Columns.IS_STREAM,
      UsageSchema.Columns.CACHE_WRITE_TOKENS,
      UsageSchema.Columns.REASONING_TOKENS,
    )
    val extra = filter?.conditions().orEmpty()
    val filterArgs: Array<String> = filter?.args() ?: emptyArray()
    val args = filterArgs + arrayOf(
      limit.coerceIn(1, 1000).toString(),
      offset.coerceAtLeast(0).toString()
    )
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT ${columns.joinToString(", ")} FROM ${UsageSchema.TABLE_CALL_LOGS}" +
          UsageFilter(range = range).rangeWhere(extra) +
          " ORDER BY ${sort.orderBy} LIMIT ? OFFSET ?",
        args
      ).use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            UsageRecord(
              id = cursor.getLong(0),
              timestamp = cursor.getLong(1),
              characterId = cursor.getString(2).orEmpty(),
              providerId = cursor.getString(3).orEmpty(),
              apiConfigId = cursor.getString(4).orEmpty(),
              model = cursor.getString(5).orEmpty(),
              modelRole = cursor.getString(6).orEmpty(),
              promptTokens = cursor.getInt(7),
              cachedTokens = cursor.getInt(8),
              completionTokens = cursor.getInt(9),
              totalTokens = cursor.getInt(10),
              amountText = cursor.getString(11).orEmpty(),
              currency = cursor.getString(12).orEmpty().ifBlank { cursor.getString(13).orEmpty() },
              pricingStatus = cursor.getString(14).orEmpty(),
              meteringStatus = cursor.getString(15).orEmpty(),
              priceRuleId = cursor.getString(16).orEmpty(),
              pricePeriodLabel = cursor.getString(17).orEmpty(),
              pricingLocalTime = cursor.getString(18).orEmpty(),
              recomputedAmountText = cursor.getString(19).orEmpty(),
              recomputedCurrency = cursor.getString(20).orEmpty(),
              recomputedAt = if (cursor.isNull(21)) 0L else cursor.getLong(21),
              recomputedRuleId = cursor.getString(22).orEmpty(),
              pricePresetId = cursor.getString(23).orEmpty(),
              latencyMs = if (cursor.isNull(24)) null else cursor.getLong(24),
              status = cursor.getString(25).orEmpty(),
              isStream = !cursor.isNull(26) && cursor.getInt(26) != 0,
              cacheWriteTokens = if (cursor.isNull(27)) 0 else cursor.getInt(27),
              reasoningTokens = if (cursor.isNull(28)) 0 else cursor.getInt(28),
            )
          )
        }
      }
    }
    return result
  }

  /**
   * 把一张表按「维度 × 币种 × 计价状态」聚合成桶。
   *
   * [mergeKey] 为 true 时把所有维度值合并成一个桶(给 [totals] 用)。
   */
  internal fun aggregate(
    context: Context,
    dimension: UsageDimensionV3,
    range: UsageRange,
    mergeKey: Boolean = false,
    filter: UsageSliceFilter? = null,
  ): List<UsageAggregateRow> {
    val keyExpr = if (mergeKey) "''" else dimension.expression
    val rows = mutableListOf<UsageAggregateRow>()
    val extra = filter?.conditions().orEmpty()
    val args = filter?.args().takeUnless { it.isNullOrEmpty() }
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT $keyExpr AS k, ${UsageSchema.Columns.ESTIMATED_CURRENCY} AS cur, " +
          "${UsageSchema.Columns.PRICING_STATUS} AS st, COUNT(*) AS req, " +
          "SUM(${UsageSchema.Columns.PROMPT_TOKENS}) AS prompt, " +
          "SUM(${UsageSchema.Columns.CACHED_TOKENS}) AS cached, " +
          "SUM(${UsageSchema.Columns.COMPLETION_TOKENS}) AS completion, " +
          "SUM(${UsageSchema.Columns.ESTIMATED_AMOUNT}) AS amount " +
          "FROM ${UsageSchema.TABLE_CALL_LOGS}" +
          UsageFilter(range = range).rangeWhere(extra) +
          " GROUP BY k, cur, st",
        args
      ).use { cursor ->
        while (cursor.moveToNext()) {
          val key = cursor.getString(0).orEmpty()
          if (!mergeKey && dimension.skipEmpty && key.isEmpty()) continue
          rows.add(
            UsageAggregateRow(
              key = key,
              currency = cursor.getString(1).orEmpty(),
              pricingStatus = cursor.getString(2).orEmpty(),
              requests = cursor.getLong(3),
              promptTokens = cursor.getLong(4),
              cachedTokens = cursor.getLong(5),
              completionTokens = cursor.getLong(6),
              // REAL → 十进制:走它的十进制文本,不做二进制浮点加法
              amount = Decimal.parse(cursor.getString(7)) ?: Decimal.ZERO,
            )
          )
        }
      }
    }
    return rows
  }

  private fun countBy(
    context: Context,
    table: String,
    column: String,
    range: UsageRange,
  ): Map<String, Long> {
    val result = linkedMapOf<String, Long>()
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT $column AS st, COUNT(*) FROM $table" + UsageFilter(range = range).rangeWhere() + " GROUP BY st",
        null
      ).use { cursor ->
        while (cursor.moveToNext()) result[cursor.getString(0).orEmpty()] = cursor.getLong(1)
      }
    }
    return result
  }

  /** 只为可读性保留:未计量状态常量从这里能顺手看到(避免调用方手写字符串)。 */
  val missingUsageStatus: String get() = MeteringStatus.MISSING_USAGE

  private fun SQLiteDatabase.noop() = Unit
}
