package com.reimei.intersect.data.inspect

import android.content.Context
import com.reimei.intersect.data.DevMode
import java.io.File

/**
 * 调试记录(Inspector)的对外门面。
 *
 * 门禁只有一个:[DevMode] 的「调试模式」总开关。
 * - **入口可见**:[visible] —— 附件面板与角色信息页都问它,关着就完全不渲染「调试记录」;
 * - **落盘开关**:[enabled] —— 关着时这一层直接返回 null,连字符串都不拼,盘上不会有任何新增。
 *
 * 两个函数现在返回值一样(同一个总闸),保留两个名字只是为了调用点读得懂自己问的是什么。
 *
 * 目录放在**应用私有目录**(`files/inspect`):这里的记录可能含聊天原文,
 * 不给文件管理器,也不给别的应用。
 */
object Inspector {

  private const val DIR_NAME = "inspect"

  @Volatile
  private var repository: InspectorRepository? = null

  /** 在主界面组合之前调用一次;重复调用无副作用。 */
  fun init(context: Context) {
    if (repository != null) return
    val root = File(context.applicationContext.filesDir, DIR_NAME)
    repository = InspectorRepository(FileInspectDao(root))
  }

  /** 底层仓库;没 init 时为 null(调用方按「没有记录」处理)。 */
  fun repository(): InspectorRepository? = repository

  /** 现在允不允许落盘(调试模式总闸)。 */
  fun enabled(): Boolean = DevMode.enabled

  /** 界面入口可不可见:同一个总闸。 */
  fun visible(): Boolean = DevMode.enabled

  /**
   * 记一条请求;**调用方应在 IO 线程调用**(方法是同步写文件的)。
   *
   * 返回写下的记录(带 requestId);调试模式关着、或还没 init 时返回 null。
   */
  fun recordRequest(
    friendId: String,
    model: String,
    requestPayload: String,
    responseText: String = "",
    thinkingText: String = "",
    errorText: String = "",
    elapsedMs: Long = 0L,
    source: String = InspectSource.NORMAL,
    roundIndex: Int = 0,
  ): InspectRequest? {
    if (!enabled()) return null
    val repo = repository ?: return null
    return runCatching {
      repo.recordRequest(
        friendId = friendId,
        model = model,
        requestPayload = requestPayload,
        responseText = responseText,
        thinkingText = thinkingText,
        errorText = errorText,
        elapsedMs = elapsedMs,
        source = source,
        roundIndex = roundIndex,
      )
    }.getOrNull()
  }

  /** 记一条记忆写入(挂在某一轮请求上);同样在 IO 线程调用。 */
  fun recordMemoryWrite(
    friendId: String,
    requestId: String,
    text: String,
    characterUid: Long,
    userUid: Long,
  ): InspectMemoryWrite? {
    if (!enabled()) return null
    val repo = repository ?: return null
    return runCatching {
      repo.recordMemoryWrite(friendId, requestId, text, characterUid, userUid)
    }.getOrNull()
  }

  /**
   * 删除某个角色的全部调试记录。
   *
   * **不受调试模式影响**:删除角色是清理动作,总闸关着也得把盘上的数据清掉,
   * 否则删掉的角色会在 Inspector 里留下再也打不开的孤儿记录。
   */
  fun clearFriend(friendId: String): Int {
    if (friendId.isBlank()) return 0
    val repo = repository ?: return 0
    return runCatching { repo.clearFriend(friendId) }.getOrDefault(0)
  }
}
