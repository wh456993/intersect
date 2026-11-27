package com.reimei.intersect.data.inspect

/**
 * Inspector 的数据模型:三张表各对应一个类。
 *
 * 三张表都以 **friend_id 为第一过滤维度** —— 角色卡之间的数据不能串
 * (见 [InspectorRepository]:所有查询方法都必须带 friendId,
 * 拿到记录之后还要再校验一次它的 friendId 与查询方一致)。
 */

/** 请求的来源:正常对话,或者开发者压测时手动注入的假轮次。 */
object InspectSource {
  const val NORMAL = "normal"
  const val MANUAL_INJECT = "manual_inject"

  fun label(source: String): String = if (source == MANUAL_INJECT) "注入" else "正常"
}

/** 状态:成功 / 失败。 */
object InspectStatus {
  const val OK = "ok"
  const val FAIL = "fail"
}

/**
 * 一次请求的完整记录(表 inspect_request)。
 *
 * [requestPayload] 是最终发出去的请求体原文,[responseText] 是服务商回来的原文。
 * 这两段可能含聊天正文,所以只在调试模式(总闸)打开时才写盘,且只写在私有目录。
 */
data class InspectRequest(
  val requestId: String,
  val friendId: String,
  val createdAt: Long,
  val model: String = "",
  val source: String = InspectSource.NORMAL,
  val status: String = InspectStatus.OK,
  val requestPayload: String = "",
  val responseText: String = "",
  /**
   * 这一轮的思考链(响应里的 `reasoning_content`),与正文分开存。
   *
   * 以前只存 [responseText],推理模型想的什么在调试记录里完全看不到 —— 只能翻原始响应 JSON。
   * 空串表示这一轮没开思考 / 服务商不给这个字段;老记录也没这个字段,读回来同样是空串。
   */
  val thinkingText: String = "",
  val errorText: String = "",
  val elapsedMs: Long = 0L,
  /** 这一轮在会话里的序号(从 1 开始);注入的假轮次也按它排序。 */
  val roundIndex: Int = 0,
)

/**
 * 管理侧事件(表 inspect_manager_event):注入 / 清空 / 导出这类**管理动作**的流水。
 *
 * 不带聊天正文,只记「谁在什么时候对这个角色做了什么」,[detail] 是一句人读的说明。
 */
data class InspectManagerEvent(
  val eventId: String,
  val friendId: String,
  val requestId: String,
  val kind: String,
  val detail: String,
  val createdAt: Long,
)

/**
 * 记忆写入(表 inspect_memory_write):某一轮回复带上的记忆索引(角色 UID / 用户 UID)。
 *
 * 与 [InspectRequest] 一对一挂靠,用来回答「这条记忆是第几轮请求写进去的」。
 */
data class InspectMemoryWrite(
  val writeId: String,
  val friendId: String,
  val requestId: String,
  val text: String,
  val characterUid: Long,
  val userUid: Long,
  val createdAt: Long,
)

/** 某个角色的三张表各有多少条。 */
data class InspectCounts(
  val requests: Int = 0,
  val events: Int = 0,
  val memoryWrites: Int = 0,
) {
  val total: Int get() = requests + events + memoryWrites
}

/** 详情页一次取齐的数据:请求本体 + 它的事件 + 它的记忆写入。 */
data class InspectDetail(
  val request: InspectRequest,
  val events: List<InspectManagerEvent> = emptyList(),
  val memoryWrites: List<InspectMemoryWrite> = emptyList(),
)

/** 清空操作的三个级别。 */
enum class InspectClearScope {
  /** 单轮:只删这一条请求(连同它的事件与记忆写入)。 */
  ROUND,

  /** 单角色:这个 friend_id 的全部数据。 */
  FRIEND,

  /** 全量:所有角色的数据(界面必须二次确认并提示影响所有角色)。 */
  ALL,
}
