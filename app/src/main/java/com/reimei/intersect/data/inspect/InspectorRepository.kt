package com.reimei.intersect.data.inspect

import java.util.concurrent.atomic.AtomicLong

/**
 * Inspector 的业务层:所有对外 API **强制传 friend_id**,并在内部再校验一次。
 *
 * 三层隔离:
 * 1. 接口层 —— 没有任何无参查询([InspectDao] 的方法都带 friendId);
 * 2. 业务层 —— 拿到的记录还要再比一次 `record.friendId == friendId`,不一致就当不存在;
 * 3. 导出层 —— 导出单轮 / 整会话时校验 request_id 确实属于这个角色,否则抛
 *    [IllegalArgumentException](界面据此提示「这条记录不属于当前角色」)。
 *
 * 纯 Kotlin,无 Android 依赖:JVM 单测可以直接跑(见 InspectIsolationTest / InspectCascadeTest)。
 */
class InspectorRepository(private val dao: InspectDao) {

  private val seq = AtomicLong(0)

  /** 这个角色最近的请求(新的在前)。 */
  fun requests(friendId: String, limit: Int = InspectDao.DEFAULT_LIMIT): List<InspectRequest> {
    requireId(friendId)
    return dao.requests(friendId, limit)
  }

  /** 详情:请求本体 + 事件 + 记忆写入。不属于这个角色时返回 null(界面按「记录不存在」处理)。 */
  fun detail(friendId: String, requestId: String): InspectDetail? {
    requireId(friendId)
    if (requestId.isBlank()) return null
    val request = dao.request(friendId, requestId) ?: return null
    if (request.friendId != friendId) return null
    return InspectDetail(
      request = request,
      events = dao.events(friendId, requestId),
      memoryWrites = dao.memoryWrites(friendId, requestId),
    )
  }

  /**
   * 记一条请求。
   *
   * [source] 用 [InspectSource];压测时注入的假轮次必须标 [InspectSource.MANUAL_INJECT],
   * 这样导出与列表里一眼能看出「这条不是真对话」。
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
    nowMillis: Long = System.currentTimeMillis(),
  ): InspectRequest {
    requireId(friendId)
    val record = InspectRequest(
      requestId = newId("req", nowMillis),
      friendId = friendId,
      createdAt = nowMillis,
      model = model,
      source = source,
      status = if (errorText.isBlank()) InspectStatus.OK else InspectStatus.FAIL,
      requestPayload = requestPayload,
      responseText = responseText,
      thinkingText = thinkingText,
      errorText = errorText,
      elapsedMs = elapsedMs,
      roundIndex = roundIndex,
    )
    dao.insertRequest(friendId, record)
    return record
  }

  /** 记一条记忆写入(挂在某一轮请求上)。 */
  fun recordMemoryWrite(
    friendId: String,
    requestId: String,
    text: String,
    characterUid: Long,
    userUid: Long,
    nowMillis: Long = System.currentTimeMillis(),
  ): InspectMemoryWrite? {
    requireId(friendId)
    if (requestId.isBlank()) return null
    // 挂在别人的请求上等于跨角色写数据:直接拒绝
    val owner = dao.request(friendId, requestId) ?: return null
    if (owner.friendId != friendId) return null
    val write = InspectMemoryWrite(
      writeId = newId("mem", nowMillis),
      friendId = friendId,
      requestId = requestId,
      text = text,
      characterUid = characterUid,
      userUid = userUid,
      createdAt = nowMillis,
    )
    dao.insertMemoryWrite(friendId, write)
    return write
  }

  /** 记一条管理侧事件(注入 / 清空 / 导出)。 */
  fun logEvent(
    friendId: String,
    kind: String,
    detail: String,
    requestId: String = "",
    nowMillis: Long = System.currentTimeMillis(),
  ): InspectManagerEvent {
    requireId(friendId)
    val event = InspectManagerEvent(
      eventId = newId("ev", nowMillis),
      friendId = friendId,
      requestId = requestId,
      kind = kind,
      detail = detail,
      createdAt = nowMillis,
    )
    dao.insertEvent(friendId, event)
    return event
  }

  /**
   * 导出单个角色的全部 Inspector 数据(JSONL)。
   *
   * 每行带一个 `type` 字段(request / event / memory_write),外部工具按它分流;
   * 注入的假轮次在 `source` 里是 `manual_inject`,导出里仍然可见。
   */
  fun exportFriend(friendId: String): String {
    requireId(friendId)
    val out = StringBuilder()
    val limit = Int.MAX_VALUE
    val requests = dao.requests(friendId, limit)
    requests.forEach { out.appendLine(typed("request", InspectCodec.encodeRequest(it))) }
    requests.forEach { request ->
      dao.events(friendId, request.requestId).forEach { event ->
        out.appendLine(typed("event", InspectCodec.encodeEvent(event)))
      }
      dao.memoryWrites(friendId, request.requestId).forEach { write ->
        out.appendLine(typed("memory_write", InspectCodec.encodeMemoryWrite(write)))
      }
    }
    return out.toString()
  }

  /**
   * 导出单轮。
   *
   * 跨角色导出会被拒绝:request_id 属于别的角色时抛 [IllegalArgumentException]
   * —— 界面必须把这件事说出来,而不是导出一个空文件让人以为成功了。
   */
  fun exportRequest(friendId: String, requestId: String): String {
    requireId(friendId)
    require(requestId.isNotBlank()) { "requestId 不能为空" }
    val request = dao.request(friendId, requestId)
      ?: throw IllegalArgumentException("这条记录不属于当前角色,不能导出")
    require(request.friendId == friendId) { "这条记录不属于当前角色,不能导出" }
    val out = StringBuilder()
    out.appendLine(typed("request", InspectCodec.encodeRequest(request)))
    dao.events(friendId, requestId).forEach { out.appendLine(typed("event", InspectCodec.encodeEvent(it))) }
    dao.memoryWrites(friendId, requestId).forEach { out.appendLine(typed("memory_write", InspectCodec.encodeMemoryWrite(it))) }
    return out.toString()
  }

  /**
   * 清空:三档。
   *
   * - [InspectClearScope.ROUND]:单轮,只删这一条请求;
   * - [InspectClearScope.FRIEND]:这个角色的全部数据;
   * - [InspectClearScope.ALL]:所有角色(界面必须二次确认并提示会清掉全部角色)。
   *
   * 返回实际清掉的记录条数(ALL 时是角色个数)。
   */
  fun clear(scope: InspectClearScope, friendId: String = "", requestId: String = ""): Int =
    when (scope) {
      InspectClearScope.ROUND -> {
        requireId(friendId)
        require(requestId.isNotBlank()) { "清空单轮需要 requestId" }
        if (dao.deleteRequest(friendId, requestId)) 1 else 0
      }

      InspectClearScope.FRIEND -> {
        requireId(friendId)
        val before = dao.counts(friendId).total
        dao.clearFriend(friendId)
        before
      }

      InspectClearScope.ALL -> dao.clearAll()
    }

  /** 删除角色时的级联清理:只清这个 friend_id 的三张表,别的角色不受影响。 */
  fun clearFriend(friendId: String): Int {
    requireId(friendId)
    val before = dao.counts(friendId).total
    dao.clearFriend(friendId)
    return before
  }

  fun counts(friendId: String): InspectCounts {
    requireId(friendId)
    return dao.counts(friendId)
  }

  /** 有数据的角色列表(全量清空前报影响面用)。 */
  fun friends(): List<String> = dao.friends()

  /**
   * 注入一条假轮次(压测用,只写 Inspector,不动真实聊天记录)。
   *
   * 必须标 [InspectSource.MANUAL_INJECT]:列表里显示「注入」,导出里也能看到这个标记。
   */
  fun injectRound(
    friendId: String,
    roundIndex: Int = 0,
    note: String = "压测注入的假轮次",
    nowMillis: Long = System.currentTimeMillis(),
  ): InspectRequest {
    requireId(friendId)
    val record = recordRequest(
      friendId = friendId,
      model = "manual_inject",
      requestPayload = "{\"messages\":[{\"role\":\"user\",\"content\":\"$note\"}]}",
      responseText = "($note)",
      source = InspectSource.MANUAL_INJECT,
      roundIndex = roundIndex,
      nowMillis = nowMillis,
    )
    logEvent(friendId, "inject", note, requestId = record.requestId, nowMillis = nowMillis)
    return record
  }

  private fun typed(type: String, line: String): String =
    if (line.startsWith("{")) "{\"type\":\"$type\",${line.substring(1)}" else line

  private fun newId(prefix: String, nowMillis: Long): String =
    "${prefix}_${nowMillis}_${seq.incrementAndGet()}"

  private fun requireId(friendId: String) {
    require(friendId.isNotBlank()) { "friendId 不能为空:Inspector 的所有操作都按角色隔离" }
  }
}
