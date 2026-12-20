package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.data.pricing.PriceChangeLog
import com.reimei.intersect.data.pricing.PriceRuleJson
import com.reimei.intersect.data.pricing.PriceRuleStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * P0 —— JSON 账单:把「用量 + 生成时间 + 计费信息」打进一份可读的 JSON。
 *
 * 账单结构(版本 1):
 * ```
 * {
 *   "schema": "intersect.billing.bill",
 *   "version": 1,
 *   "generated_at": "2026-12-19 10:00:00",
 *   "generated_at_epoch_ms": 1797...,
 *   "app": { "version_name": "1.2.1" },
 *   "price_rules": { ... PriceRuleJson 的整份配置(规则 / 汇率 / 预设采用记录) ... },
 *   "price_changes": [ ... 调价记录(时间 / 规则 / 改了什么 / 生效期) ... ],
 *   "usage": { ... UsageCenterBackup 的用量快照(流水 / 前台采样 / 未计量事件) ... }
 * }
 * ```
 *
 * 三条口径:
 * - 金额按**原币种**保留,不做换汇、不做跨币种合计(与统计页一致);
 * - `price_rules` 与 `price_changes` 是计费信息,`usage` 是原始用量,两者分开恢复;
 * - 账单随「软件备份」的 `billing` 段一起导出,恢复时价格配置与调价记录回到导出当时。
 */
object BillingBill {
  const val SCHEMA = "intersect.billing.bill"
  const val VERSION = 1

  /**
   * 生成一份账单。[usage] 传 [UsageCenterBackup.snapshot] 的结果(读不出来时传 null)。
   */
  fun build(
    context: Context,
    usage: JSONObject?,
    nowMs: Long = System.currentTimeMillis(),
  ): JSONObject {
    val appContext = context.applicationContext
    val bill = JSONObject()
      .put("schema", SCHEMA)
      .put("version", VERSION)
      .put("generated_at", BackupFormat.timestamp(nowMs))
      .put("generated_at_epoch_ms", nowMs)
      .put("app", JSONObject().put("version_name", appVersion(appContext)))
      .put("price_rules", JSONObject(PriceRuleJson.encode(PriceRuleStore.load(appContext))))
      .put("price_changes", JSONArray(PriceChangeLog.encode(PriceChangeLog.load(appContext))))
    usage?.let { bill.put("usage", it) }
    return bill
  }

  /** 账单里的用量快照(给用量恢复做兜底;没有就是 null)。 */
  fun usageOf(bill: JSONObject?): JSONObject? = bill?.optJSONObject("usage")

  /**
   * 恢复账单里的**计费信息**:价格规则配置与调价记录(用量由 [UsageCenterBackup] 单独恢复)。
   *
   * 返回给用户看的一句话;[bill] 为 null(老备份没有账单段)返回 null,什么都不动。
   * 结构对不上抛 [IllegalArgumentException],调用方把原因显示出来并保留本机配置。
   */
  fun restoreConfig(context: Context, bill: JSONObject?): String? {
    if (bill == null) return null
    val appContext = context.applicationContext
    require(bill.optString("schema") == SCHEMA) { "这不是账单文件" }
    require(bill.optInt("version", 0) in 1..VERSION) { "账单版本不兼容" }
    val rules = bill.optJSONObject("price_rules")?.toString()
      ?: throw IllegalArgumentException("账单缺少价格规则")
    val config = PriceRuleJson.decode(rules)
    // 恢复不算一次调价:只写配置,不追加调价记录
    PriceRuleStore.save(appContext, config, logChanges = false)
    // 保存时缓存已是新配置;再失效一次让后续读取走盘上那一份(与恢复备份同一套纪律)
    PriceRuleStore.invalidate()
    bill.optJSONArray("price_changes")?.let { changes ->
      PriceChangeLog.replaceAll(appContext, PriceChangeLog.decode(changes.toString()))
    }
    return "账单已恢复:价格规则 ${config.rules.size} 条"
  }

  private fun appVersion(context: Context): String = runCatching {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
  }.getOrDefault("")
}
