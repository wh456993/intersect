package com.reimei.intersect.data.pricing

import android.content.Context
import com.reimei.intersect.data.appPrefs
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.jarr
import com.reimei.intersect.data.time.jnum
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.longField
import com.reimei.intersect.data.time.strField

/**
 * P0 —— 一条**价格调整记录**(调价审计)。
 *
 * 记的是「谁在哪一刻把哪条规则改成了什么、新价从什么时候开始生效」:
 * - [at] 保存时刻(epoch ms);
 * - [changes] 这次改动的可读描述(来自 [PriceRuleDiff.describe],与确认弹窗同一套文案);
 * - [effectiveFrom] / [effectiveTo] 新价的生效区间(左闭右开,epoch ms);
 * - [timeZoneId] 规则时区(生效时刻按它解释)。
 *
 * 只增不改:历史流水里的金额不受影响(每笔流水自带价格快照),这份记录只用于
 * 「调价历史」展示、Token 统计页的生效倒计时与 JSON 账单。
 */
data class PriceChangeRecord(
  val at: Long,
  val ruleId: String,
  val scope: String,
  val changes: List<String>,
  val effectiveFrom: Long?,
  val effectiveTo: Long?,
  val timeZoneId: String,
) {
  /** 这条调价是不是「还没到生效时刻」(倒计时看它)。 */
  fun pendingAt(nowMs: Long): Boolean = effectiveFrom != null && effectiveFrom > nowMs

  fun toJson(): JsonValue = jobj(
    "at" to jnum(at),
    "rule_id" to jstr(ruleId),
    "scope" to jstr(scope),
    "changes" to jarr(changes.map { jstr(it) }),
    "effective_from" to effectiveFrom?.let { jnum(it) },
    "effective_to" to effectiveTo?.let { jnum(it) },
    "timezone" to jstr(timeZoneId),
  )

  companion object {
    fun fromJson(value: JsonValue): PriceChangeRecord? {
      val at = value.longField("at") ?: return null
      val ruleId = value.strField("rule_id")?.trim().orEmpty()
      if (ruleId.isEmpty()) return null
      return PriceChangeRecord(
        at = at,
        ruleId = ruleId,
        scope = value.strField("scope").orEmpty(),
        changes = value.objFieldChanges(),
        effectiveFrom = value.longField("effective_from"),
        effectiveTo = value.longField("effective_to"),
        timeZoneId = value.strField("timezone")?.takeIf { it.isNotBlank() } ?: DEFAULT_ZONE_ID,
      )
    }

    private fun JsonValue.objFieldChanges(): List<String> =
      (this as? JsonValue.Obj)?.get("changes")?.arrItems()
        ?.mapNotNull { (it as? JsonValue.Str)?.value }
        .orEmpty()
  }
}

/**
 * 调价记录的持久化(prefs `price_change_log`,纯 Kotlin JSON)。
 *
 * 为什么不用 `org.json`:与 [PriceRuleJson] 同一套理由 —— 价格子系统要在 JVM 单测里能跑。
 * 坏条目整条跳过,不因为一条写坏的记录把整份历史变成空。
 */
object PriceChangeLog {
  private const val PREFS = "price_change_log"
  private const val KEY_RECORDS = "records"

  /** 只留最近这么多条:调价是低频操作,留够看就行。 */
  const val MAX_RECORDS = 200

  fun load(context: Context): List<PriceChangeRecord> {
    val raw = runCatching { context.appPrefs(PREFS).getString(KEY_RECORDS, null) }.getOrNull()
    return decode(raw)
  }

  /** 纯函数解码:坏文本 / 坏条目一律跳过。 */
  fun decode(raw: String?): List<PriceChangeRecord> {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return emptyList()
    val parsed = runCatching { Json.parse(text) }.getOrNull() ?: return emptyList()
    return parsed.arrItems().mapNotNull { PriceChangeRecord.fromJson(it) }
  }

  fun encode(records: List<PriceChangeRecord>): String =
    jarr(records.map { it.toJson() }).encode()

  fun replaceAll(context: Context, records: List<PriceChangeRecord>) {
    runCatching {
      context.appPrefs(PREFS).edit()
        .putString(KEY_RECORDS, encode(records.takeLast(MAX_RECORDS)))
        .apply()
    }
  }

  /** 追加一条(超过上限时丢最旧的)。 */
  fun append(context: Context, record: PriceChangeRecord) {
    replaceAll(context, (load(context) + record).takeLast(MAX_RECORDS))
  }

  fun clear(context: Context) {
    runCatching { context.appPrefs(PREFS).edit().remove(KEY_RECORDS).apply() }
  }

  /**
   * 记录一次保存带来的变化([before] → [after]):新增 / 修改 / 删除各记一条。
   *
   * 差异文案直接复用 [PriceRuleDiff.describe] —— 与用户确认弹窗看到的是同一套描述,
   * 不会出现「确认时说输入价变了、记录里却写没事」这种两套口径。
   */
  fun recordSave(
    context: Context,
    before: PriceRuleConfig?,
    after: PriceRuleConfig,
    at: Long = System.currentTimeMillis(),
  ) {
    val previous = before?.rules?.associateBy { it.id }.orEmpty()
    val current = after.rules.associateBy { it.id }
    val records = mutableListOf<PriceChangeRecord>()
    after.rules.forEach { rule ->
      val old = previous[rule.id]
      val changes = PriceRuleDiff.describe(old, rule)
      if (changes.isNotEmpty()) {
        records += PriceChangeRecord(
          at = at,
          ruleId = rule.id,
          scope = rule.scopeText,
          changes = changes,
          effectiveFrom = rule.effectiveFrom,
          effectiveTo = rule.effectiveTo,
          timeZoneId = rule.timeZoneId,
        )
      }
    }
    previous.keys.filterNot { it in current }.forEach { id ->
      val old = previous[id] ?: return@forEach
      records += PriceChangeRecord(
        at = at,
        ruleId = id,
        scope = old.scopeText,
        changes = listOf("删除规则:${old.scopeText}"),
        effectiveFrom = null,
        effectiveTo = null,
        timeZoneId = old.timeZoneId,
      )
    }
    if (records.isEmpty()) return
    replaceAll(context, (load(context) + records).takeLast(MAX_RECORDS))
  }
}

/**
 * P0 —— 一条「即将生效」的价格倒计时。
 *
 * [effectiveFrom] 是新价的生效时刻(规则按它的时区落成当天 00:00);[millisLeft] 是距现在还剩多久,
 * [hoursLeft] 向上取整到小时(还剩 1 分 10 秒也算 1 小时)—— 界面上的倒计时精确到小时。
 */
data class PriceCountdown(
  val ruleId: String,
  val scope: String,
  val effectiveFrom: Long,
  val millisLeft: Long,
  val timeZoneId: String,
) {
  /** 距生效还剩多少小时(向上取整)。 */
  val hoursLeft: Int
    get() = ((millisLeft + HOUR_MILLIS - 1) / HOUR_MILLIS).toInt().coerceAtLeast(0)

  /** 生效时刻的本地人读文本(`yyyy-MM-dd HH:mm`);时区非法时返回「未知时间」,不假装算出来了。 */
  fun effectiveLabel(): String {
    val local = PricingClockAt.of(effectiveFrom, timeZoneId)?.localTime ?: return "未知时间"
    return local.take(16).replace('T', ' ')
  }

  companion object {
    const val HOUR_MILLIS = 60L * 60L * 1000L
  }
}

/**
 * P0 —— 即将生效的价格:只挑**已经启用、还没到生效时刻、且距现在不超过两天**的规则。
 *
 * 提前两天是为了让用户有时间核对单价与用量;超过两天的不提前打扰。
 */
object PriceCountdowns {
  /** 提前提醒窗口:2 天。 */
  const val LEAD_MILLIS = 2L * 24L * 60L * 60L * 1000L

  fun upcoming(
    config: PriceRuleConfig,
    nowMs: Long,
    leadMillis: Long = LEAD_MILLIS,
  ): List<PriceCountdown> =
    config.rules
      .filter { rule ->
        val from = rule.effectiveFrom
        rule.enabled && from != null && from > nowMs && from - nowMs <= leadMillis
      }
      .sortedBy { it.effectiveFrom }
      .map { rule ->
        val from = rule.effectiveFrom ?: 0L
        PriceCountdown(
          ruleId = rule.id,
          scope = rule.scopeText,
          effectiveFrom = from,
          millisLeft = from - nowMs,
          timeZoneId = rule.timeZoneId,
        )
      }

  /** 最近的一条;没有就是 null(界面据此决定要不要显示横幅)。 */
  fun soonest(
    config: PriceRuleConfig,
    nowMs: Long,
    leadMillis: Long = LEAD_MILLIS,
  ): PriceCountdown? = upcoming(config, nowMs, leadMillis).firstOrNull()
}
