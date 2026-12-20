package com.reimei.intersect.data.memory

import android.content.Context
import com.reimei.intersect.data.ApiKey
import com.reimei.intersect.data.DevApiClient
import com.reimei.intersect.data.DevApiResult
import com.reimei.intersect.data.UsageCharacters
import com.reimei.intersect.data.UsageLog
import com.reimei.intersect.data.UsageProviders
import com.reimei.intersect.data.UsageStatus
import com.reimei.intersect.data.UsageCall
import com.reimei.intersect.data.UsageUnmetered
import com.reimei.intersect.data.pricing.MeteringStatus

/** 只由网络终态回调调用;统计故障不能改变记忆业务结果。 */
internal class MemoryRequestUsage(
  private val context: Context,
  private val key: ApiKey,
  private val friendId: String,
  private val role: String,
) {
  fun result(result: DevApiResult) {
    runCatching {
      record(DevApiClient.usageOf(result), result is DevApiResult.Ok, false)
    }
  }

  fun cancelled() { runCatching { record(null, false, true) } }

  private fun record(usage: com.reimei.intersect.data.ApiUsage?, success: Boolean, cancelled: Boolean) {
    val call = UsageCall(timestamp = System.currentTimeMillis(), keyGroupId = key.id, model = key.model,
      chatWindowId = friendId, usage = usage, characterId = friendId,
      characterUid = UsageCharacters.uidOf(context.applicationContext, friendId),
      providerId = UsageProviders.idOf(key.url), modelRole = role,
      status = if (success) UsageStatus.SUCCESS else UsageStatus.ERROR, isStream = false)
    if (success || usage != null) UsageLog.record(context.applicationContext, call)
    else UsageUnmetered.record(context.applicationContext, call,
      if (cancelled) MeteringStatus.CANCELLED else MeteringStatus.REQUEST_FAILED)
  }
}
