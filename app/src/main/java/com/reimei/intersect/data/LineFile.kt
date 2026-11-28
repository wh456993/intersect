package com.reimei.intersect.data

import java.io.File

/** 单个日志文件写满上限之后的处理方式。 */
internal enum class Overflow {
  /** 保留后半段(按行边界切,不会留下半行)。 */
  TrimHalf,

  /** 滚动成历史副本:`copies` 份,最老的一份直接丢掉。 */
  RotateCopies,
}

/**
 * 按行追加的纯文本文件的公共操作:追加(带容量上限)、读尾部、滚动历史。
 *
 * 两个日志通道([AppLog] 常规 + 详细、[BugLog] 黑匣子)原本各写了一遍这套逻辑,
 * 差别只在「写满之后怎么办」:[AppLog] 截掉前半段留着后半段,[BugLog] 滚动成历史副本。
 * 文件位置、文件名与日志行格式仍由各自的调用方决定,这里只管字节。
 */
internal object LineFile {

  /**
   * 追加一行。写之前先看会不会超过 [maxBytes]:
   * 超了就按 [overflow] 先腾地方,再整行写进去(不会把一行拆成两半)。
   */
  fun append(file: File, line: String, maxBytes: Long, overflow: Overflow, copies: Int = 0) {
    file.parentFile?.mkdirs()
    val bytes = line.toByteArray(Charsets.UTF_8)
    if (file.length() + bytes.size > maxBytes) {
      when (overflow) {
        Overflow.TrimHalf -> trimHalf(file)
        Overflow.RotateCopies -> rotate(file, copies)
      }
    }
    file.appendBytes(bytes)
  }

  /**
   * 读文件尾部,最多 [maxBytes] 字节。
   *
   * 超预算时从某一行的开头开始截,免得读出来第一行是半句话;文件不存在时给空串。
   */
  fun readTail(file: File, maxBytes: Long): String {
    if (!file.isFile || maxBytes <= 0) return ""
    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return ""
    if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
    // 按字符近似回退(UTF-8 中文 3 字节,留点余量),再对齐到下一行的开头
    val keep = (maxBytes / 3).toInt().coerceIn(1, text.length)
    val tail = text.takeLast(keep)
    return tail.substringAfter('\n', tail)
  }

  /** 滚动:`.<copies>` 删掉,`.<n> → .<n+1>`,`当前文件 → .1`。 */
  fun rotate(file: File, copies: Int) {
    val base = file.parentFile ?: return
    val name = file.name
    File(base, "$name.$copies").delete()
    for (index in copies - 1 downTo 1) {
      val from = File(base, "$name.$index")
      if (from.isFile) from.renameTo(File(base, "$name.${index + 1}"))
    }
    file.renameTo(File(base, "$name.1"))
  }

  /** 写满上限:保留后半段(按行边界切,不会留下半行)。 */
  private fun trimHalf(file: File) {
    runCatching {
      val text = file.readText(Charsets.UTF_8)
      val keepChars = text.length / 2
      val cut = text.indexOf('\n', keepChars).let { if (it < 0) text.length else it + 1 }
      file.writeText(text.substring(cut), Charsets.UTF_8)
    }
  }
}
