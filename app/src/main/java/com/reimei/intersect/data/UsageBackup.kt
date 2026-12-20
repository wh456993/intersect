package com.reimei.intersect.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * 迁移前的数据库备份。
 *
 * 规矩就三条:
 * 1. 升级之前先备份,**备份不成功就不升级**(没有退路的升级不算安全);
 * 2. 只留最近 [KEEP] 份:统计库会随使用变大,旧备份堆着没意义;
 * 3. 备份就是一份普通的 SQLite 文件,用任何工具打开都能读 —— 恢复不依赖本应用的代码。
 *
 * 备份写在库文件同级的 [DIR_NAME] 目录(应用私有空间,不需要任何权限),
 * 文件名带上库名与版本,同一个目录里多个库互不干扰。
 *
 * 「复制文件」这一招要连同侧车文件一起做:
 * - `-wal` / `-shm`:现代 Android 默认开 WAL,已提交但还没 checkpoint 的流水还在 wal 里,
 *   只复制主文件会丢掉最近几条账;
 * - `-journal`:回滚日志模式下,迁移事务写下的脏页可能已经在主文件里,带着日志复制,
 *   打开备份时 SQLite 会把它们滚回迁移前的状态。
 *
 * 复制完再**验证**一遍(能不能打开、两张表能不能数),验证不过就删掉并拒绝升级。
 */
object UsageBackup {
  const val DIR_NAME = "usage-backups"

  /** 保留的备份份数(最近两份)。 */
  const val KEEP = 2

  /** 侧车文件后缀:都要跟着主文件走,否则备份不完整。 */
  private val SIDECARS = listOf("-wal", "-shm", "-journal")

  /** 备份目录:与库文件同级,方便一起清除 / 一起搬迁。 */
  fun dirOf(dbFile: File): File = File(dbFile.parentFile, DIR_NAME)

  /** 备份文件名:带上库名与版本,按文件名排序即按时间排序。 */
  fun name(dbFile: File, fromVersion: Int, at: Long): String =
    "${dbFile.nameWithoutExtension}-v$fromVersion-$at.db"

  /**
   * 备份 [dbFile],返回备份文件。
   *
   * @param fromVersion 备份时的库版本,写进文件名,恢复时一眼能看出这份是升级前还是升级后的。
   * @param checkpoint 复制前尝试把 WAL 刷回主文件(拿不到也无所谓,侧车文件会一起复制)。
   * @param verifyTables 复制后要能查通的表;任一张查不通就判定备份无效。
   * @throws UsageMigrationException 备份失败或备份不可用 —— 调用方必须据此放弃迁移。
   */
  fun create(
    dbFile: File,
    fromVersion: Int,
    at: Long = System.currentTimeMillis(),
    checkpoint: (() -> Unit)? = null,
    verifyTables: List<String> = DEFAULT_TABLES,
  ): File {
    val dir = dirOf(dbFile)
    if (!dir.exists() && !dir.mkdirs()) {
      throw UsageMigrationException("备份目录创建失败:${dir.absolutePath}")
    }
    if (!dbFile.exists() || dbFile.length() <= 0L) {
      throw UsageMigrationException("统计库文件不可用,无法备份:${dbFile.absolutePath}")
    }
    runCatching { checkpoint?.invoke() }
    val target = File(dir, name(dbFile, fromVersion, at))
    try {
      runCatching { target.delete() }
      dbFile.copyTo(target, overwrite = true)
      SIDECARS.forEach { suffix -> copySidecar(dbFile, target, suffix) }
    } catch (error: Throwable) {
      deleteWithSidecars(target)
      throw UsageMigrationException("备份写入失败:${error.message}", error)
    }
    if (target.length() <= 0L) {
      deleteWithSidecars(target)
      throw UsageMigrationException("备份文件为空,放弃升级:${target.name}")
    }
    if (!verify(target, verifyTables)) {
      deleteWithSidecars(target)
      throw UsageMigrationException("备份无法打开或数据读不通,放弃升级:${target.name}")
    }
    runCatching { prune(dbFile, KEEP) }
    return target
  }

  /** [dbFile] 现有的备份,新 → 旧。 */
  fun list(dbFile: File): List<File> {
    val prefix = "${dbFile.nameWithoutExtension}-v"
    return dirOf(dbFile).listFiles { file ->
      file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".db")
    }?.sortedByDescending { it.name } ?: emptyList()
  }

  /** 只留最近 [keep] 份,返回删掉的份数。`keep=0` 即清空(测试的收尾就是这么做的)。 */
  fun prune(dbFile: File, keep: Int = KEEP): Int {
    if (keep < 0) return 0
    var removed = 0
    val kept = list(dbFile).take(keep)
    list(dbFile).drop(keep).forEach { file ->
      if (deleteWithSidecars(file)) removed++
    }
    // 侧车文件也可能自己留着(主文件先被删、或上次清理被打断):它没有主文件就只是垃圾
    val alive = kept.map { it.absolutePath }.toSet()
    dirOf(dbFile).listFiles()?.forEach { file ->
      val suffix = SIDECARS.firstOrNull { file.name.endsWith(it) } ?: return@forEach
      val main = File(file.absolutePath.removeSuffix(suffix))
      if (main.absolutePath !in alive && !main.exists()) runCatching { file.delete() }
    }
    return removed
  }

  /**
   * 打开备份能读通吗:两张表各数一次,`SQLITE_NOTADB` / 结构损坏都会在这里暴露。
   *
   * 用可写方式打开是必须的 —— 备份里如果带着热日志,只有能写才能完成回滚恢复。
   */
  fun verify(file: File, tables: List<String> = DEFAULT_TABLES): Boolean = runCatching {
    val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
    try {
      tables.forEach { table ->
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst() }
      }
      true
    } finally {
      db.close()
    }
  }.getOrDefault(false)

  /**
   * 把备份复制回 [target](连同侧车文件),返回是否成功。
   *
   * 覆盖前调用方必须确保没有连接开着 —— 真正覆盖线上库只该发生在「库打不开、需要人工回退」时。
   */
  fun restoreTo(source: File, target: File): Boolean = runCatching {
    require(source.exists() && source.length() > 0L) { "备份文件不可用" }
    target.parentFile?.let { if (!it.exists() && !it.mkdirs()) error("目标目录创建失败") }
    source.copyTo(target, overwrite = true)
    SIDECARS.forEach { suffix -> copySidecar(source, target, suffix) }
    verify(target)
  }.getOrDefault(false)

  /**
   * 恢复时该用的那份备份:最近的一份(新的在前)。
   *
   * 只在用户明确要求回退时用;正常升级路径不需要调用它。
   */
  fun latest(dbFile: File): File? = list(dbFile).firstOrNull()

  private fun copySidecar(from: File, to: File, suffix: String) {
    val source = File(from.absolutePath + suffix)
    val dest = File(to.absolutePath + suffix)
    if (source.exists()) source.copyTo(dest, overwrite = true) else runCatching { dest.delete() }
  }

  private fun deleteWithSidecars(file: File): Boolean {
    val sidecars = SIDECARS.map { File(file.absolutePath + it) }
    val removed = runCatching { file.delete() }.getOrDefault(false)
    sidecars.forEach { runCatching { it.delete() } }
    return removed
  }

  private val DEFAULT_TABLES = listOf(UsageSchema.TABLE_CALL_LOGS, UsageSchema.TABLE_HEARTBEATS)
}
