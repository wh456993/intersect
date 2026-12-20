package com.reimei.intersect.data

import android.content.ContentValues
import android.content.Context
import com.reimei.intersect.data.pricing.MeteringStatus

/**
 * 一条「这次请求没算出 token / 费用」的事实记录。
 *
 * 它不是流水:没有 token 数、没有金额。存在的唯一理由是让统计页面能回答
 * 「为什么这段时间的统计不完整」——服务商没回 usage?请求失败了?被取消了?
 * 阶段 2 的选择是「干脆不记」,代价是这个比例永远查不出来。
 *
 * [status] 用 [MeteringStatus] 的取值;[reason] 是给人看的补充说明(错误信息摘要之类)。
 */
data class UnmeteredEvent(
  val timestamp: Long,
  val status: String,
  val reason: String = "",
  val keyGroupId: String = "",
  val providerId: String = "",
  val model: String = "",
  val modelRole: String = UsageModelRole.UNKNOWN,
  val characterId: String = "",
  val conversationId: String = "",
  val chatWindowId: String = "",
  val requestStatus: String = UsageStatus.UNKNOWN,
)

/**
 * 未计量事件的写入与查询。
 *
 * 写入**永远吞异常**(统计是旁路);查询只读。
 *
 * 与流水表分开的好处:这里的行不会参与任何 `SUM(cost)` / `COUNT(*)` 聚合,
 * 老的统计页数字一个都不会变。
 */
object UsageUnmetered {
  /** 保留天数:未计量事件只在排障与完整率统计时有用,太久远的没必要一直堆着。 */
  const val KEEP_DAYS = 90

  /** 由一次调用派生事件(纯函数,便于单测)。 */
  fun eventOf(call: UsageCall, status: String, reason: String = ""): UnmeteredEvent = UnmeteredEvent(
    timestamp = call.timestamp,
    status = status,
    reason = reason.take(200),
    keyGroupId = call.keyGroupId,
    providerId = call.providerId.orEmpty(),
    model = call.model,
    modelRole = call.modelRole,
    characterId = call.characterId.orEmpty(),
    conversationId = call.conversationId.orEmpty(),
    chatWindowId = call.chatWindowId,
    requestStatus = call.status,
  )

  /** 记一条;**返回是否真的写进去了**(供测试与排障)。 */
  fun record(context: Context, event: UnmeteredEvent): Boolean = runCatching {
    UsageDb.of(context).writableDatabase.insert(
      UsageSchema.TABLE_UNMETERED,
      null,
      ContentValues().apply {
        put(UsageSchema.Columns.TIMESTAMP, event.timestamp)
        put(UsageSchema.Columns.UNMETERED_STATUS, event.status)
        put(UsageSchema.Columns.UNMETERED_REASON, event.reason)
        put(UsageSchema.Columns.KEY_GROUP_ID, event.keyGroupId)
        put(UsageSchema.Columns.PROVIDER_ID, event.providerId)
        put(UsageSchema.Columns.MODEL_NAME, event.model)
        put(UsageSchema.Columns.MODEL_ROLE, event.modelRole)
        put(UsageSchema.Columns.CHARACTER_ID, event.characterId)
        put(UsageSchema.Columns.CONVERSATION_ID, event.conversationId)
        put(UsageSchema.Columns.CHAT_WINDOW_ID, event.chatWindowId)
        put(UsageSchema.Columns.STATUS, event.requestStatus)
      }
    ) >= 0L
  }.getOrDefault(false)

  fun record(context: Context, call: UsageCall, status: String, reason: String = ""): Boolean =
    record(context, eventOf(call, status, reason))

  /** 请求失败 / 取消时的快捷入口(调用点只需要交一个 [UsageCall])。 */
  fun recordFailure(context: Context, call: UsageCall, reason: String): Boolean =
    record(context, call, MeteringStatus.REQUEST_FAILED, reason)

  /** 最近的未计量事件(新的在前)。 */
  fun recent(context: Context, limit: Int = 100): List<UnmeteredEvent> {
    val result = mutableListOf<UnmeteredEvent>()
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT timestamp, metering_status, reason, key_group_id, provider_id, model_name, " +
          "model_role, character_id, conversation_id, chat_window_id, status " +
          "FROM ${UsageSchema.TABLE_UNMETERED} ORDER BY timestamp DESC LIMIT ?",
        arrayOf(limit.coerceAtLeast(1).toString())
      ).use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            UnmeteredEvent(
              timestamp = cursor.getLong(0),
              status = cursor.getString(1).orEmpty(),
              reason = cursor.getString(2).orEmpty(),
              keyGroupId = cursor.getString(3).orEmpty(),
              providerId = cursor.getString(4).orEmpty(),
              model = cursor.getString(5).orEmpty(),
              modelRole = cursor.getString(6).orEmpty(),
              characterId = cursor.getString(7).orEmpty(),
              conversationId = cursor.getString(8).orEmpty(),
              chatWindowId = cursor.getString(9).orEmpty(),
              requestStatus = cursor.getString(10).orEmpty(),
            )
          )
        }
      }
    }
    return result
  }

  /**
   * 按区间分页读未计量事件(阶段 4 明细页的「未计量」分段)。
   *
   * 与 [recent] 并存:[recent] 是「最近 N 条、不看区间」的排障入口,
   * 这里带区间与 offset,只为滚到底加载下一页。
   */
  fun page(
    context: Context,
    range: UsageRange = UsageRange.All,
    limit: Int = 100,
    offset: Int = 0,
  ): List<UnmeteredEvent> {
    val result = mutableListOf<UnmeteredEvent>()
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT timestamp, metering_status, reason, key_group_id, provider_id, model_name, " +
          "model_role, character_id, conversation_id, chat_window_id, status " +
          "FROM ${UsageSchema.TABLE_UNMETERED}" +
          UsageFilter(range = range).rangeWhere() +
          " ORDER BY timestamp DESC, id DESC LIMIT ? OFFSET ?",
        arrayOf(limit.coerceIn(1, 1000).toString(), offset.coerceAtLeast(0).toString())
      ).use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            UnmeteredEvent(
              timestamp = cursor.getLong(0),
              status = cursor.getString(1).orEmpty(),
              reason = cursor.getString(2).orEmpty(),
              keyGroupId = cursor.getString(3).orEmpty(),
              providerId = cursor.getString(4).orEmpty(),
              model = cursor.getString(5).orEmpty(),
              modelRole = cursor.getString(6).orEmpty(),
              characterId = cursor.getString(7).orEmpty(),
              conversationId = cursor.getString(8).orEmpty(),
              chatWindowId = cursor.getString(9).orEmpty(),
              requestStatus = cursor.getString(10).orEmpty(),
            )
          )
        }
      }
    }
    return result
  }

  /** 各状态的条数(缺省状态不出现 —— 0 与「没有」不是一回事)。 */  fun counts(context: Context, range: UsageRange = UsageRange.All): Map<String, Long> {
    val result = linkedMapOf<String, Long>()
    runCatching {
      UsageDb.of(context).readableDatabase.rawQuery(
        "SELECT metering_status, COUNT(*) FROM ${UsageSchema.TABLE_UNMETERED}" +
          UsageFilter(range = range).rangeWhere() + " GROUP BY metering_status",
        null
      ).use { cursor ->
        while (cursor.moveToNext()) result[cursor.getString(0).orEmpty()] = cursor.getLong(1)
      }
    }
    return result
  }

  fun total(context: Context, range: UsageRange = UsageRange.All): Long = counts(context, range).values.sum()

  /** 清掉过期事件;返回删掉的行数。默认保留 [KEEP_DAYS] 天。 */
  fun prune(context: Context, keepDays: Int = KEEP_DAYS, now: Long = System.currentTimeMillis()): Int {
    val cutoff = now - keepDays.coerceAtLeast(1) * 86_400_000L
    return runCatching {
      UsageDb.of(context).writableDatabase.delete(
        UsageSchema.TABLE_UNMETERED,
        "${UsageSchema.Columns.TIMESTAMP} < ?",
        arrayOf(cutoff.toString())
      )
    }.getOrDefault(0)
  }
}
