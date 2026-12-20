package com.reimei.intersect.data

import android.database.sqlite.SQLiteDatabase

/**
 * 迁移无法安全进行时抛出的异常。
 *
 * 含义很明确:**这次升级没有发生**,库仍停在旧版本上。调用方(统计页面 / 写入入口)
 * 应当把它当成「统计暂时不可用」处理 —— 聊天与消息渲染绝不能被它带下水。
 */
class UsageMigrationException(message: String, cause: Throwable? = null) :
  IllegalStateException(message, cause)

/**
 * 一个版本的迁移脚本。
 *
 * [from] → [from] + 1,只描述增量;完整路径由 [UsageSchema.plan] 串起来。
 */
data class UsageMigration(
  val from: Int,
  val to: Int,
  val statements: List<UsageSql>,
)

/**
 * 迁移执行器:一个事务包住一份迁移路径,任一条语句失败就整体回滚。
 *
 * 回滚靠 SQLite 自己的事务语义,不靠「删表重建」那种补救 —— 统计是历史账,
 * 宁可这次打不开,也不能把它清成一张空表。
 */
object UsageMigrator {
  /**
   * 把库从 [fromVersion] 升到 [toVersion]。
   *
   * @throws UsageMigrationException 没有安全路径,或路径上某条语句执行失败(已回滚)。
   * @return 实际执行的语句条数。
   */
  fun upgrade(db: SQLiteDatabase, fromVersion: Int, toVersion: Int): Int {
    val steps = UsageSchema.plan(fromVersion, toVersion)
      ?: throw UsageMigrationException(
        "没有从 v$fromVersion 到 v$toVersion 的安全迁移路径,放弃升级"
      )
    return run(db, steps)
  }

  /**
   * 执行一串迁移步骤(事务内)。空列表直接返回 0(无需迁移)。
   *
   * 由 [upgrade] 调用;测试也用它直接验证「坏语句会不会把整批改动回滚掉」。
   */
  fun run(db: SQLiteDatabase, steps: List<UsageMigration>): Int {
    if (steps.isEmpty()) return 0
    val range = "v${steps.first().from}→v${steps.last().to}"
    var executed = 0
    db.beginTransaction()
    try {
      steps.forEach { step ->
        step.statements.forEach { statement ->
          db.execSQL(statement.sql, statement.args.toTypedArray())
          executed++
        }
      }
      db.setTransactionSuccessful()
    } catch (error: Throwable) {
      // 注意顺序:先抛出、再由 finally 的 endTransaction() 真正回滚
      throw UsageMigrationException("迁移 $range 在第 ${executed + 1} 条语句失败,已回滚", error)
    } finally {
      db.endTransaction()
    }
    return executed
  }
}
