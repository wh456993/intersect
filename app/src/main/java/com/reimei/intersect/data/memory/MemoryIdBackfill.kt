package com.reimei.intersect.data.memory

import android.content.Context
import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.appPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * memory.db v1→v2 迁移的**收尾一步**(P1-2):正文指纹没法用 SQL 算。
 *
 * 迁移 SQL 已经把新列加好、旧行按区间去重、uid 用 SQL 拼好、唯一索引建好;
 * 剩下两件事得在 Kotlin 里做:
 *
 * 1. **补 hash**:`SHA-256(正文)` 的十六进制前 16 位。SQL 里没有 SHA-256 函数,
 *    只能在 Kotlin 里循环算一遍写回;
 * 2. **把所有行置 `st=NEW`**:旧行在 v1 里根本没被索引过(索引以前只收聊天与旧的即时记忆),
 *    统一置 `NEW` 就等于让索引管线下一次回填时把它们全量对一遍(索引里没有的会被收进去)。
 *
 * 只跑一次:完成后在 SharedPreferences 里落一个标记。重复调用空转,不再扫全表。
 * 幂等也由「只处理 hash 为空的行」兜底 —— 中途被杀掉,下次重跑只补没补完的那些。
 */
object MemoryIdBackfill {

  private const val PREFS = "memory_db_upgrade"
  private const val KEY_DONE = "v2_hash_backfilled"

  /**
   * 需要时跑一次迁移收尾。返回 true 表示这次真的做了事。
   *
   * 全程 try/catch:这一步失败不该影响启动,下次启动会重试(标记只在成功后写)。
   */
  suspend fun runIfNeeded(context: Context): Boolean = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val prefs = app.appPrefs(PREFS)
    if (prefs.getBoolean(KEY_DONE, false)) return@withContext false
    runCatching {
      val dao = MemoryDb.getInstance(app).memory()
      var micros = 0
      for (row in dao.microsMissingHash()) {
        val uid = row.uid.ifBlank { MemoryIds.microUid(row.friendId, row.fromRound, row.toRound) }
        dao.setMicroHash(uid, MemoryIds.fingerprint(row.text))
        micros++
      }
      var nodes = 0
      for (row in dao.nodesMissingHash()) {
        val uid = row.uid.ifBlank { MemoryIds.nodeUid(row.friendId, row.fromRound, row.toRound) }
        dao.setNodeHash(uid, MemoryIds.fingerprint(row.text))
        nodes++
      }
      // 指纹补完之后统一置 NEW:旧数据在 v1 里没进过索引,让管线重新对一遍
      dao.resetAllMicroState()
      dao.resetAllNodeState()
      prefs.edit().putBoolean(KEY_DONE, true).apply()
      BugLog.log("总结", "memory.db 升级到 v2:补指纹 微总结 $micros 条 / 大总结 $nodes 条,全部置 NEW")
    }.onFailure {
      // 失败不抛:下次启动再试(迁移本身已经由 Room 做完,这里只是收尾)
      BugLog.log("总结", "memory.db v2 收尾失败:${it.javaClass.simpleName}: ${it.message}")
    }
    true
  }
}
