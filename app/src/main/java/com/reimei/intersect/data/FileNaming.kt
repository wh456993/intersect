package com.reimei.intersect.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「带时间戳的导出文件名」的拼法。
 *
 * 时间戳格式、前缀、后缀由调用方给 —— 它们各自是对外契约的一部分(用户按文件名找得到导出物,
 * 备份的命名规则还被单测钉着),所以只共用拼装方式,不共用格式。
 */
internal object FileNaming {
  /** `前缀-时间戳.后缀`;时间戳按 [pattern] 与系统时区格式化。 */
  fun stamped(prefix: String, pattern: String, extension: String, nowMs: Long = System.currentTimeMillis()): String {
    val stamp = SimpleDateFormat(pattern, Locale.US).format(Date(nowMs))
    return "$prefix-$stamp.$extension"
  }
}
