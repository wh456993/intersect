package com.reimei.intersect.data

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * 开发者日志落盘。
 *
 * 优先写到用户指定的保存目录(「设置 → 文件默认路径」),没设过就是共享存储下的
 * Download;两者都不可写时退回本应用的外部目录,那里不需要任何权限。
 * 返回值就是真正写成功的那个文件。
 *
 * 两条硬要求:
 * - **不覆盖**:文件名撞了(同一秒内连点两次保存)就换一个带序号的名字,不覆盖已有文件;
 * - **不半截**:先写同目录下的临时文件并 fsync,再整体改名成正式文件 —— 中途失败只会留下
 *   可丢弃的临时文件,不会产出一个内容不全的「日志」。
 */
object DevLogFiles {
  const val DIR_NAME = "intersect日志"

  /** 同名文件最多试多少个序号;正常用不到,只是给个上限免得死循环。 */
  private const val MAX_NAME_ATTEMPTS = 512

  fun save(context: Context, lines: List<String>): File {
    val content = lines.joinToString("\n") + "\n"
    for (dir in candidateDirs(context)) {
      val file = runCatching { writeNew(dir, content) }.getOrNull()
      if (file != null && file.length() > 0) return file
    }
    // 两处都写不进去:抛出给调用方,界面上会显示失败
    error("没有可写的外部目录")
  }

  /**
   * 在 [dir] 里写一个**新**文件:名字与已有文件不重复,内容是整体落盘后才可见。
   *
   * 纯文件操作(不碰 Context / SharedPreferences),所以 JVM 单测可以直接盯住。
   */
  internal fun writeNew(dir: File, content: String, base: String = baseName()): File {
    check(dir.isDirectory || dir.mkdirs() || dir.isDirectory) { "无法创建目录:${dir.path}" }
    val bytes = content.toByteArray(Charsets.UTF_8)
    for (index in 0 until MAX_NAME_ATTEMPTS) {
      val name = if (index == 0) base else numbered(base, index + 1)
      val target = File(dir, name)
      // createNewFile 是原子的:谁建出这个空文件谁就占住了这个名字
      if (!target.createNewFile()) continue
      var temp: File? = null
      try {
        temp = File.createTempFile(".$name-", ".tmp", dir)
        FileOutputStream(temp).use { out ->
          out.write(bytes); out.flush(); out.fd.sync()
        }
        // 占位的那个文件是空的:改名覆盖它,正式名字上不会出现未写完的内容
        if (!temp.renameTo(target)) throw IOException("改名失败:${target.path}")
        // 临时文件是 0600 建的:改名后给同目录的其它读取者留个读权限(改不了就算了)
        runCatching { target.setReadable(true, false) }
        return target
      } catch (e: Throwable) {
        // 没写成就把占位的空文件也撤掉:不给用户留一个 0 字节的「日志」
        runCatching { target.delete() }
        throw e
      } finally {
        runCatching { if (temp != null && temp.exists()) temp.delete() }
      }
    }
    error("文件名冲突过多:$base")
  }

  /** 文件名:时间戳到秒 + 同名时补 `-2` / `-3`...(序号插在扩展名前面)。 */
  internal fun numbered(base: String, index: Int): String {
    val dot = base.lastIndexOf('.')
    return if (dot <= 0) "$base-$index" else base.substring(0, dot) + "-" + index + base.substring(dot)
  }

  internal fun candidateDirs(context: Context): List<File> {
    val dirs = mutableListOf<File>()
    // 用户指定的目录(没设过就是 Download)优先于默认的共享存储根
    OutputPathSetting.current(context)?.let { dirs.add(File(it, DIR_NAME)) }
    @Suppress("DEPRECATION")
    val shared = Environment.getExternalStorageDirectory()
    if (shared != null && OutputPath.canWrite(shared)) dirs.add(File(shared, DIR_NAME))
    context.getExternalFilesDir(null)?.let { dirs.add(File(it, DIR_NAME)) }
    dirs.add(File(File(context.filesDir, "logs"), DIR_NAME))
    return dirs
  }

  /** 文件夹本身就叫 intersect日志,里面的文件同名加时间戳,方便区分哪一次。 */
  internal fun baseName(nowMs: Long = System.currentTimeMillis()): String =
    FileNaming.stamped(DIR_NAME, "yyyyMMdd_HHmmss", "log", nowMs)
}
