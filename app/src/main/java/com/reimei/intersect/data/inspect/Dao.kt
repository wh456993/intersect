package com.reimei.intersect.data.inspect

import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.jnum
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.longField
import com.reimei.intersect.data.time.strField
import java.io.File
import java.security.MessageDigest

/**
 * Inspector 的存储访问层。
 *
 * **每条方法都必须带 friend_id** —— 这是 C6「按角色卡数据隔离」的第一道闸:
 * 接口上就不存在 `all()` 这种无参查询,写错调用点会直接编译不过。
 * 第二道闸在 [InspectorRepository]:记录读出来之后还要再校验一次 friendId。
 *
 * 实现是纯 Kotlin 的 JSONL 文件([FileInspectDao]):每个角色一个目录,三张表三个文件。
 * 不用 Room 的原因很实际 —— 本工程的单测跑在 JVM 上(没有 Robolectric),
 * Room 的 DAO 在单测里跑不起来,而「A 角色的 request_id 不能通过 B 角色的查询拿到」
 * 这条契约必须有单测钉住。纯文件实现让整条隔离逻辑可以被 JUnit 直接覆盖。
 */
interface InspectDao {

  /** 写入一条请求记录。[request] 的 friendId 必须与 [friendId] 一致。 */
  fun insertRequest(friendId: String, request: InspectRequest)

  fun insertEvent(friendId: String, event: InspectManagerEvent)

  fun insertMemoryWrite(friendId: String, write: InspectMemoryWrite)

  /** 这个角色最近的请求(新的在前)。 */
  fun requests(friendId: String, limit: Int = DEFAULT_LIMIT): List<InspectRequest>

  /** 这个角色名下的一条请求;不属于这个角色时返回 null。 */
  fun request(friendId: String, requestId: String): InspectRequest?

  fun events(friendId: String, requestId: String): List<InspectManagerEvent>

  fun memoryWrites(friendId: String, requestId: String): List<InspectMemoryWrite>

  fun counts(friendId: String): InspectCounts

  /** 删一条请求(连同它的事件与记忆写入);返回是否真的删掉了。 */
  fun deleteRequest(friendId: String, requestId: String): Boolean

  /** 删掉一个角色的全部数据(删除角色时的级联清理)。 */
  fun clearFriend(friendId: String)

  /** 删掉所有角色的数据;返回被清掉的 friend_id 个数。 */
  fun clearAll(): Int

  /** 现在有数据的 friend_id 列表(全量清空前给用户看影响面)。 */
  fun friends(): List<String>

  companion object {
    const val DEFAULT_LIMIT = 200
  }
}

/**
 * 文件实现:根目录下每个 friend_id 一个子目录,里面三个 JSONL 文件。
 *
 * 目录名不是 friend_id 原文,而是「可读前缀 + 哈希后缀」:
 * friend_id 里可能带路径分隔符或中文,直接拼路径会越出根目录或在不同设备上编码不一致;
 * 哈希后缀保证不同 id 不会撞到同一个目录(sanitize 之后可能变得一样)。
 */
class FileInspectDao(root: File) : InspectDao {

  private val root = root

  /** 每个角色最多留多少条请求:再老的滚动丢掉,免得盘上无限涨。 */
  private val maxRequests = InspectDao.DEFAULT_LIMIT

  /** 事件 / 记忆写入每个角色各留多少行。 */
  private val maxAuxLines = InspectDao.DEFAULT_LIMIT * 3

  override fun insertRequest(friendId: String, request: InspectRequest) {
    requireId(friendId)
    require(request.friendId == friendId) { "记录的 friendId(${request.friendId})与写入目标($friendId)不一致" }
    val file = requestsFileForWrite(friendId)
    append(file, InspectCodec.encodeRequest(request))
    trimToLast(file, maxRequests)
  }

  override fun insertEvent(friendId: String, event: InspectManagerEvent) {
    requireId(friendId)
    require(event.friendId == friendId) { "事件的 friendId(${event.friendId})与写入目标($friendId)不一致" }
    val file = eventsFileForWrite(friendId)
    append(file, InspectCodec.encodeEvent(event))
    trimToLast(file, maxAuxLines)
  }

  override fun insertMemoryWrite(friendId: String, write: InspectMemoryWrite) {
    requireId(friendId)
    require(write.friendId == friendId) { "记忆写入的 friendId(${write.friendId})与写入目标($friendId)不一致" }
    val file = memoryFileForWrite(friendId)
    append(file, InspectCodec.encodeMemoryWrite(write))
    trimToLast(file, maxAuxLines)
  }

  override fun requests(friendId: String, limit: Int): List<InspectRequest> {
    requireId(friendId)
    return lines(requestsFile(friendId))
      .mapNotNull { InspectCodec.decodeRequest(it) }
      // 文件里的行自带 friendId:与查询方不一致的一律过滤掉(坏数据 / 手工改过的文件)
      .filter { it.friendId == friendId }
      .sortedByDescending { it.createdAt }
      .take(limit)
  }

  override fun request(friendId: String, requestId: String): InspectRequest? {
    requireId(friendId)
    if (requestId.isBlank()) return null
    return lines(requestsFile(friendId))
      .mapNotNull { InspectCodec.decodeRequest(it) }
      .firstOrNull { it.requestId == requestId && it.friendId == friendId }
  }

  override fun events(friendId: String, requestId: String): List<InspectManagerEvent> {
    requireId(friendId)
    return lines(eventsFile(friendId))
      .mapNotNull { InspectCodec.decodeEvent(it) }
      .filter { it.friendId == friendId && it.requestId == requestId }
      .sortedBy { it.createdAt }
  }

  override fun memoryWrites(friendId: String, requestId: String): List<InspectMemoryWrite> {
    requireId(friendId)
    return lines(memoryFile(friendId))
      .mapNotNull { InspectCodec.decodeMemoryWrite(it) }
      .filter { it.friendId == friendId && it.requestId == requestId }
      .sortedBy { it.createdAt }
  }

  override fun counts(friendId: String): InspectCounts {
    requireId(friendId)
    return InspectCounts(
      requests = lines(requestsFile(friendId)).count { InspectCodec.decodeRequest(it)?.friendId == friendId },
      events = lines(eventsFile(friendId)).count { InspectCodec.decodeEvent(it)?.friendId == friendId },
      memoryWrites = lines(memoryFile(friendId)).count { InspectCodec.decodeMemoryWrite(it)?.friendId == friendId },
    )
  }

  override fun deleteRequest(friendId: String, requestId: String): Boolean {
    requireId(friendId)
    if (requestId.isBlank()) return false
    val removed = dropLines(requestsFile(friendId)) { line ->
      val record = InspectCodec.decodeRequest(line)
      record?.requestId == requestId && record.friendId == friendId
    }
    // 事件与记忆写入跟着请求一起走:留着就是孤儿,详情页也再也打不开
    dropLines(eventsFile(friendId)) { line ->
      val event = InspectCodec.decodeEvent(line)
      event?.requestId == requestId && event.friendId == friendId
    }
    dropLines(memoryFile(friendId)) { line ->
      val write = InspectCodec.decodeMemoryWrite(line)
      write?.requestId == requestId && write.friendId == friendId
    }
    return removed
  }

  override fun clearFriend(friendId: String) {
    requireId(friendId)
    runCatching { dirOf(friendId).deleteRecursively() }
  }

  override fun clearAll(): Int {
    val ids = friends()
    runCatching { root.listFiles()?.forEach { it.deleteRecursively() } }
    return ids.size
  }

  override fun friends(): List<String> {
    val out = mutableListOf<String>()
    runCatching {
      root.listFiles()?.forEach { dir ->
        if (!dir.isDirectory) return@forEach
        // 目录名带哈希后缀,原文另存一份 id.txt:清空前要能报出「影响哪几个角色」
        val id = File(dir, ID_FILE).takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()
        out.add(id?.takeIf { it.isNotEmpty() } ?: dir.name)
      }
    }
    return out.sorted()
  }

  // —— 内部实现 ——

  private fun requireId(friendId: String) {
    require(friendId.isNotBlank()) { "friendId 不能为空:Inspector 的所有读写都按角色隔离" }
  }

  private fun dirOf(friendId: String): File = File(root, folderName(friendId))

  /** 要写的时候才建目录:读操作不该在盘上凭空造出一个「这个角色有数据」的痕迹。 */
  private fun dirForWrite(friendId: String): File = dirOf(friendId).also { dir ->
    if (!dir.isDirectory) {
      dir.mkdirs()
      // 目录里留一份 id 原文,清空前能读回来(目录名带哈希后缀,原文不可逆)
      runCatching { File(dir, ID_FILE).writeText(friendId, Charsets.UTF_8) }
    }
  }

  private fun requestsFile(friendId: String): File = File(dirOf(friendId), REQUESTS_FILE)

  private fun requestsFileForWrite(friendId: String): File = File(dirForWrite(friendId), REQUESTS_FILE)

  private fun eventsFile(friendId: String): File = File(dirOf(friendId), EVENTS_FILE)

  private fun eventsFileForWrite(friendId: String): File = File(dirForWrite(friendId), EVENTS_FILE)

  private fun memoryFile(friendId: String): File = File(dirOf(friendId), MEMORY_FILE)

  private fun memoryFileForWrite(friendId: String): File = File(dirForWrite(friendId), MEMORY_FILE)

  private fun lines(file: File): List<String> {
    if (!file.isFile) return emptyList()
    return runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList()).filter { it.isNotBlank() }
  }

  private fun append(file: File, line: String) {
    runCatching {
      file.parentFile?.mkdirs()
      file.appendText(line + "\n", Charsets.UTF_8)
    }
  }

  /** 只留最后 [max] 行(新的在后面,与写入顺序一致)。 */
  private fun trimToLast(file: File, max: Int) {
    runCatching {
      val all = lines(file)
      if (all.size <= max) return
      file.writeText(all.takeLast(max).joinToString("\n") + "\n", Charsets.UTF_8)
    }
  }

  /** 删掉符合条件的行;返回是否删掉了至少一行。 */
  private fun dropLines(file: File, match: (String) -> Boolean): Boolean {
    if (!file.isFile) return false
    return runCatching {
      val all = lines(file)
      val kept = all.filterNot(match)
      if (kept.size == all.size) return false
      if (kept.isEmpty()) file.delete() else file.writeText(kept.joinToString("\n") + "\n", Charsets.UTF_8)
      true
    }.getOrDefault(false)
  }

  private fun folderName(friendId: String): String {
    val readable = friendId.map { c -> if (c.isLetterOrDigit() || c == '-' || c == '_') c else '_' }
      .joinToString("")
      .take(40)
      .ifEmpty { "friend" }
    return "${readable}_${sha1(friendId).take(8)}"
  }

  private fun sha1(text: String): String = runCatching {
    MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
      .joinToString("") { byte -> "%02x".format(byte) }
  }.getOrDefault("00000000")

  private companion object {
    const val REQUESTS_FILE = "requests.jsonl"
    const val EVENTS_FILE = "events.jsonl"
    const val MEMORY_FILE = "memory.jsonl"
    const val ID_FILE = "id.txt"
  }
}

/**
 * JSONL 编解码(纯 Kotlin,复用时间子系统那套 [Json])。
 *
 * 用 MiniJson 而不是 `org.json`:后者在 JVM 单测里是空实现,
 * 而这一层的往返与隔离必须有单测。
 */
internal object InspectCodec {

  fun encodeRequest(request: InspectRequest): String = jobj(
    "requestId" to jstr(request.requestId),
    "friendId" to jstr(request.friendId),
    "createdAt" to jnum(request.createdAt),
    "model" to jstr(request.model),
    "source" to jstr(request.source),
    "status" to jstr(request.status),
    "payload" to jstr(request.requestPayload),
    "response" to jstr(request.responseText),
    // 思考链:老记录里没有这个字段,读回来是空串(不影响已有数据)
    "thinking" to jstr(request.thinkingText),
    "error" to jstr(request.errorText),
    "elapsedMs" to jnum(request.elapsedMs),
    "roundIndex" to jnum(request.roundIndex),
  ).encode()

  fun decodeRequest(line: String): InspectRequest? = runCatching {
    val root = Json.parse(line)
    val requestId = root.strField("requestId")?.takeIf { it.isNotEmpty() } ?: return null
    val friendId = root.strField("friendId")?.takeIf { it.isNotEmpty() } ?: return null
    InspectRequest(
      requestId = requestId,
      friendId = friendId,
      createdAt = root.longField("createdAt") ?: 0L,
      model = root.strField("model").orEmpty(),
      source = root.strField("source").orEmpty().ifEmpty { InspectSource.NORMAL },
      status = root.strField("status").orEmpty().ifEmpty { InspectStatus.OK },
      requestPayload = root.strField("payload").orEmpty(),
      responseText = root.strField("response").orEmpty(),
      thinkingText = root.strField("thinking").orEmpty(),
      errorText = root.strField("error").orEmpty(),
      elapsedMs = root.longField("elapsedMs") ?: 0L,
      roundIndex = root.intField("roundIndex") ?: 0,
    )
  }.getOrNull()

  fun encodeEvent(event: InspectManagerEvent): String = jobj(
    "eventId" to jstr(event.eventId),
    "friendId" to jstr(event.friendId),
    "requestId" to jstr(event.requestId),
    "kind" to jstr(event.kind),
    "detail" to jstr(event.detail),
    "createdAt" to jnum(event.createdAt),
  ).encode()

  fun decodeEvent(line: String): InspectManagerEvent? = runCatching {
    val root = Json.parse(line)
    val eventId = root.strField("eventId")?.takeIf { it.isNotEmpty() } ?: return null
    val friendId = root.strField("friendId")?.takeIf { it.isNotEmpty() } ?: return null
    InspectManagerEvent(
      eventId = eventId,
      friendId = friendId,
      requestId = root.strField("requestId").orEmpty(),
      kind = root.strField("kind").orEmpty(),
      detail = root.strField("detail").orEmpty(),
      createdAt = root.longField("createdAt") ?: 0L,
    )
  }.getOrNull()

  fun encodeMemoryWrite(write: InspectMemoryWrite): String = jobj(
    "writeId" to jstr(write.writeId),
    "friendId" to jstr(write.friendId),
    "requestId" to jstr(write.requestId),
    "text" to jstr(write.text),
    "characterUid" to jnum(write.characterUid),
    "userUid" to jnum(write.userUid),
    "createdAt" to jnum(write.createdAt),
  ).encode()

  fun decodeMemoryWrite(line: String): InspectMemoryWrite? = runCatching {
    val root = Json.parse(line)
    val writeId = root.strField("writeId")?.takeIf { it.isNotEmpty() } ?: return null
    val friendId = root.strField("friendId")?.takeIf { it.isNotEmpty() } ?: return null
    InspectMemoryWrite(
      writeId = writeId,
      friendId = friendId,
      requestId = root.strField("requestId").orEmpty(),
      text = root.strField("text").orEmpty(),
      characterUid = root.longField("characterUid") ?: 0L,
      userUid = root.longField("userUid") ?: 0L,
      createdAt = root.longField("createdAt") ?: 0L,
    )
  }.getOrNull()

  /** 一条记录导出成 JSONL 的一行:导出与落盘用同一套字段,备份可读可直接回灌。 */
  fun exportLine(target: Any): String = when (target) {
    is InspectRequest -> encodeRequest(target)
    is InspectManagerEvent -> encodeEvent(target)
    is InspectMemoryWrite -> encodeMemoryWrite(target)
    else -> ""
  }
}
