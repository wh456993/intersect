package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.jarr
import com.reimei.intersect.data.time.jnum
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.longField
import com.reimei.intersect.data.time.objField
import com.reimei.intersect.data.time.strField

/**
 * 一次历史重算的执行记录(阶段 4-B「保留重算前后数据及对应价格规则信息」)。
 *
 * 行级信息(`recomputed_amount` / `_currency` / `_at` / `_rule_id`)已经在流水表里,
 * 这里补的是**这一批**的信息:什么时候跑的、跑的是哪个范围、扫了多少条、算不出来的是
 * 因为什么、用到哪些规则。为什么放 SharedPreferences 而不是建表:它是一份「最近几次操作」
 * 的流水账,不是需要按时间查询的业务数据 —— 为它加一次数据库迁移,风险远大于收益。
 *
 * 上限 [MAX_ENTRIES] 条,新的在前;读坏了一律当空(重算日志丢了不影响任何金额)。
 */
data class RecomputeRun(
  val at: Long,
  val rangeLabel: String,
  val scanned: Int,
  val estimated: Int,
  val unknown: Int,
  val written: Int,
  /** 这一批里各价格规则各命中多少条(规则 id → 条数)。 */
  val ruleCounts: Map<String, Int> = emptyMap(),
  /** 未估算的状态分布(无规则 / 冲突 / 时区非法 / 计算异常)。 */
  val unknownByStatus: Map<String, Int> = emptyMap(),
)

object UsageRecomputeLog {
  private const val PREFS = "usage_recompute_log"
  private const val KEY_ENTRIES = "entries"
  const val SCHEMA = "intersect.usage.recompute"
  const val MAX_ENTRIES = 20

  fun record(
    context: Context,
    summary: RecomputeSummary,
    plan: List<RecomputeResult>,
    range: UsageRange,
    at: Long = summary.at,
  ): List<RecomputeRun> {
    val ruleCounts = plan.filter { it.estimated && it.ruleId.isNotBlank() }
      .groupingBy { it.ruleId }
      .eachCount()
      .toList()
      .sortedByDescending { it.second }
      .toMap()
    val run = RecomputeRun(
      at = at,
      rangeLabel = range.label,
      scanned = summary.scanned,
      estimated = summary.estimated,
      unknown = summary.unknown,
      written = summary.written,
      ruleCounts = ruleCounts,
      unknownByStatus = summary.unknownByStatus,
    )
    val prefs = prefsOf(context)
    val next = (listOf(run) + decode(prefs.getString(KEY_ENTRIES, null))).take(MAX_ENTRIES)
    check(prefs.edit().putString(KEY_ENTRIES, encode(next)).commit()) { "重算审计日志写入失败" }
    return next
  }

  fun entries(context: Context): List<RecomputeRun> = runCatching {
    decode(prefsOf(context).getString(KEY_ENTRIES, null))
  }.getOrDefault(emptyList())

  fun clear(context: Context) {
    runCatching { prefsOf(context).edit().remove(KEY_ENTRIES).apply() }
  }

  fun encode(runs: List<RecomputeRun>): String = jobj(
    "schema" to jstr(SCHEMA),
    "runs" to jarr(runs.map { encodeRun(it) }),
  ).encode()

  fun decode(text: String?): List<RecomputeRun> {
    val raw = text?.trim().orEmpty()
    if (raw.isEmpty()) return emptyList()
    val root = runCatching { Json.parse(raw) }.getOrNull() ?: return emptyList()
    return root.objField("runs").arrItems().mapNotNull { decodeRun(it) }
  }

  private fun encodeRun(run: RecomputeRun): JsonValue = jobj(
    "at" to jnum(run.at),
    "range" to jstr(run.rangeLabel),
    "scanned" to jnum(run.scanned),
    "estimated" to jnum(run.estimated),
    "unknown" to jnum(run.unknown),
    "written" to jnum(run.written),
    "rules" to encodeCounts(run.ruleCounts),
    "unknown_status" to encodeCounts(run.unknownByStatus),
  )

  private fun decodeRun(value: JsonValue): RecomputeRun? {
    val at = value.longField("at") ?: return null
    return RecomputeRun(
      at = at,
      rangeLabel = value.strField("range").orEmpty(),
      scanned = value.intField("scanned") ?: 0,
      estimated = value.intField("estimated") ?: 0,
      unknown = value.intField("unknown") ?: 0,
      written = value.intField("written") ?: 0,
      ruleCounts = decodeCounts(value.objField("rules")),
      unknownByStatus = decodeCounts(value.objField("unknown_status")),
    )
  }

  private fun encodeCounts(counts: Map<String, Int>): JsonValue =
    jobj(*counts.toSortedMap().map { (key, count) -> key to jnum(count) as JsonValue? }.toTypedArray())

  private fun decodeCounts(value: JsonValue?): Map<String, Int> {
    val obj = value as? JsonValue.Obj ?: return emptyMap()
    val map = linkedMapOf<String, Int>()
    obj.keys().forEach { name ->
      val count = (obj[name] as? JsonValue.Num)?.asInt() ?: return@forEach
      map[name] = count
    }
    // 编码时按 key 排序是为了输出确定(便于比对),读回时恢复「条数多的在前」:
    // 否则记录里「用得最多的规则」会被字母序打乱,界面上的 Top-N 就没有意义了。
    return map.entries
      .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
      .associateTo(linkedMapOf()) { it.key to it.value }
  }

  private fun prefsOf(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
