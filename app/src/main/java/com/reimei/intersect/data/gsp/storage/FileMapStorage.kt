package com.reimei.intersect.data.gsp.storage

import com.reimei.intersect.data.gsp.GspException
import com.reimei.intersect.data.gsp.model.MapId
import java.io.File

/**
 * 文件系统实现:一份地图一个 `.json` 文件,放在应用私有目录下
 * (`files/gsp/maps/`,由 [GspStorage.of] 拼出来)。
 *
 * 为什么不是数据库字段:地图文档会随地点数量线性增长(一张大地图几十上百 KB),
 * 塞进 SQLite 的单个 BLOB/TEXT 字段既撑大整库、又没法单独备份/移交,
 * 规范里也明确禁止「大文件直接存入数据库字段」。文件天性适合「整份读、整份写」的文档。
 *
 * **原子写**是这里唯一的难点:先写 `<id>.json.tmp`、`fsync`、再 `rename` 覆盖目标。
 * `rename` 在同一个文件系统里是原子的,所以进程被杀 / 磁盘写满 / 数据校验失败时,
 * 磁盘上要么是完整的旧文档,要么是完整的新文档,不会出现被截断一半的地图文件(T19)。
 */
class FileMapStorage(private val root: File) : MapStorage {

  override fun listMapIds(): List<MapId> {
    val files = root.listFiles() ?: return emptyList()
    return files
      .filter { it.isFile && it.name.endsWith(SUFFIX) }
      .mapNotNull { mapIdOfFileName(it.name) }
      .distinct()
  }

  override fun read(mapId: MapId): String? {
    val file = fileFor(mapId)
    if (!file.isFile) return null
    return try {
      file.readText(Charsets.UTF_8)
    } catch (e: Exception) {
      throw GspException.Storage("读取地图文件失败:${file.name}", e)
    }
  }

  override fun write(mapId: MapId, json: String) {
    val target = fileFor(mapId)
    val dir = target.parentFile ?: throw GspException.Storage("地图目录不可用:${target.path}")
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
      throw GspException.Storage("无法创建地图目录:${dir.path}")
    }
    // 每次写都用**独立**的临时文件:`createTempFile` 保证名字唯一,
    // 所以两个仓储实例同时写同一张地图时,最坏是「后写覆盖先写」,
    // 绝不会把对方写了一半的临时文件 rename 成正式文件。
    val temp = try {
      File.createTempFile(target.name + ".", TEMP_SUFFIX, dir)
    } catch (e: Exception) {
      throw GspException.Storage("无法创建临时文件:${dir.path}", e)
    }
    try {
      java.io.FileOutputStream(temp).use { out ->
        out.write(json.toByteArray(Charsets.UTF_8))
        out.flush()
        // fsync:重命名之前把内容真正刷到存储介质,断电也不会留下空文件
        out.fd.sync()
      }
    } catch (e: Exception) {
      // 临时文件还没成为正式文件,删掉是安全的
      temp.delete()
      throw GspException.Storage("写入地图文件失败:${target.name}", e)
    }
    if (!temp.renameTo(target)) {
      // 关键:这里**不删**临时文件 —— 它是本次内容唯一的完整副本。
      // 也绝不「先删目标再改名」:那一瞬目标不存在,断电就等于把地图弄丢了。
      throw GspException.Storage(
        "无法原子替换地图文件:${target.name}(完整内容保留在 ${temp.absolutePath})"
      )
    }
  }

  override fun delete(mapId: MapId): Boolean {
    val file = fileFor(mapId)
    return file.isFile && file.delete()
  }

  override fun exists(mapId: MapId): Boolean = fileFor(mapId).isFile

  fun fileFor(mapId: MapId): File = File(root, fileNameOf(mapId))

  companion object {
    const val SUFFIX = ".json"
    private const val TEMP_SUFFIX = ".tmp"

    /**
     * 地图 id → 文件名。id 是用户/导入器给的自由字符串,可能带 `/`、空格、中文甚至 `..`,
     * 直接拼进路径就是目录穿越漏洞。所以除 `[A-Za-z0-9-_]` 之外**全部转义**成 `#XXXX`
     * (四位十六进制 UTF-16 码元),既不丢信息也能反解回原 id。
     */
    fun fileNameOf(mapId: MapId): String = encodeName(mapId.value) + SUFFIX

    /** 文件名 → 地图 id(不认识的直接返回 null,调用方跳过)。 */
    fun mapIdOfFileName(fileName: String): MapId? {
      if (!fileName.endsWith(SUFFIX)) return null
      val encoded = fileName.removeSuffix(SUFFIX)
      if (encoded.isEmpty()) return null
      val decoded = decodeName(encoded) ?: return null
      return MapId(decoded)
    }

    fun encodeName(value: String): String {
      val out = StringBuilder()
      value.forEach { c ->
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_') {
          out.append(c)
        } else {
          out.append('#').append(c.code.toString(16).uppercase().padStart(4, '0'))
        }
      }
      return out.toString()
    }

    fun decodeName(encoded: String): String? {
      val out = StringBuilder()
      var index = 0
      while (index < encoded.length) {
        val c = encoded[index]
        if (c == '#') {
          if (index + 5 > encoded.length) return null
          val code = encoded.substring(index + 1, index + 5).toIntOrNull(16) ?: return null
          out.append(code.toChar())
          index += 5
        } else {
          out.append(c)
          index++
        }
      }
      return out.toString()
    }
  }
}

/**
 * 内存实现:单测、二期「导入预览」这类「先在内存里拼好再决定落不落盘」的场景用。
 * 语义与 [FileMapStorage] 完全一致(含「不存在返回 null」「删除返回是否命中」)。
 */
class InMemoryMapStorage(initial: Map<String, String> = emptyMap()) : MapStorage {

  private val documents = LinkedHashMap<String, String>(initial)

  override fun listMapIds(): List<MapId> = documents.keys.map(::MapId)

  override fun read(mapId: MapId): String? = documents[mapId.value]

  override fun write(mapId: MapId, json: String) {
    documents[mapId.value] = json
  }

  override fun delete(mapId: MapId): Boolean = documents.remove(mapId.value) != null

  override fun exists(mapId: MapId): Boolean = documents.containsKey(mapId.value)

  /** 当前所有文档(断言「失败时一个字节都没写」用)。 */
  fun snapshot(): Map<String, String> = LinkedHashMap(documents)
}
