package com.reimei.intersect.data.memory

import android.content.Context
import com.reimei.intersect.data.PrefKeys
import com.reimei.intersect.data.appPrefs

/**
 * 模块 4.2 —— 阻塞式记忆总结的状态机。
 *
 * 只有三态,没有第四态:
 * - [Idle]:空闲(可以发消息)
 * - [Loading]:正在固化记忆(**输入框与发送按钮都要禁用**)
 * - [Error]:失败(弹警示窗,给「重试」与「强制跳过」两个出口)
 *
 * 状态由 `MainViewModel` 持有(Compose 状态),`ConversationPage` 只读它。
 */
sealed class SummaryState {

  /** 空闲。 */
  data object Idle : SummaryState()

  /** 正在总结(阻塞发送)。 */
  data object Loading : SummaryState()

  /** 失败。[message] 是给用户看的原因(已经是中文,直接显示)。 */
  data class Error(val message: String) : SummaryState()

  /** 正在跑吗(界面据此禁用输入)。 */
  val isBlocking: Boolean get() = this is Loading
}

/**
 * 模块 4.3 —— 「强制跳过」记录的水位。
 *
 * 强跳的语义是「这一段就当我总结过了,别再拦我」:把当时的轮数记下来,
 * 阻塞判定与 [MemoryPipeline.executeBlockingSummary] 选段时取
 * `max(数据库里的微总结水位, 这里记的跳过水位)`。
 *
 * 为什么不写一条假的微总结到 memory.db:那条记录会被当成真实记忆注入请求体
 * (见 `ChatService.memoryBlock`),等于往角色脑子里塞一句假经历。跳过只是流程状态,
 * 不该进记忆库。
 */
object SummarySkipStore {
  private const val PREFS = "summary_skip_store"
  private const val KEY_PREFIX = "skip_"

  /** 记下「到第 [round] 轮为止都当已总结」。 */
  fun markSkipped(context: Context, friendId: String, round: Int) {
    if (round <= 0) return
    val current = skippedRound(context, friendId)
    if (round <= current) return
    prefsOf(context).edit().putInt(keyOf(friendId), round).apply()
  }

  /** 跳过水位(没记过就是 0)。 */
  fun skippedRound(context: Context, friendId: String): Int =
    prefsOf(context).getInt(keyOf(friendId), 0)

  /** 清掉跳过记录(删除角色 / 清空记忆时用)。 */
  fun clear(context: Context, friendId: String) {
    prefsOf(context).edit().remove(keyOf(friendId)).apply()
  }

  private fun keyOf(friendId: String) = PrefKeys.friendScoped(KEY_PREFIX, friendId)

  private fun prefsOf(context: Context) = context.appPrefs(PREFS)
}
