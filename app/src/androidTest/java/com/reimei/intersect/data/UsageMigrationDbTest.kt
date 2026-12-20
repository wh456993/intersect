package com.reimei.intersect.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 统计库迁移的**真机**测试:用真的 SQLite 引擎跑 v1 → v2。
 *
 * 单元测试只能检查迁移脚本长什么样,「跑完之后老数据还在不在」「失败到底有没有回滚」
 * 只有真库能回答,所以这里全程用一份独立的测试库(`usage-migration-test.db`),
 * 不碰用户真实的统计库与它的备份。
 */
@RunWith(AndroidJUnit4::class)
class UsageMigrationDbTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val dbName = "usage-migration-test.db"
  private val dbFile: File get() = context.getDatabasePath(dbName)
  private var helper: UsageDb? = null

  /** v1 时代的三条流水:两条角色会话 + 一条开发者控制台。 */
  private val rows = listOf(
    Triple("friend_a", "deepseek-flash", 1000 to 400),
    Triple("friend_b", "qwen-max", 200 to 0),
    Triple(UsageSchema.WINDOW_DEVELOPER_CONSOLE, "deepseek-flash", 300 to 100),
  )

  @Before
  fun setUp() {
    deleteFiles()
  }

  @After
  fun tearDown() {
    runCatching { helper?.close() }
    helper = null
    deleteFiles()
  }

  private fun deleteFiles() {
    listOf("", "-wal", "-shm").forEach { suffix ->
      runCatching { File(dbFile.absolutePath + suffix).delete() }
    }
    // 走备份自己的清理入口(keep=0 = 全清),连残留的侧车文件一起收掉
    UsageBackup.prune(dbFile, 0)
    runCatching { File(dbFile.parentFile, RESTORED_NAME).delete() }
  }

  private fun openHelper(): UsageDb = UsageDb(context, dbName).also { helper = it }

  /** 造一份真正的 v1 库:表结构就是当年的那句 CREATE TABLE,版本号写 1。 */
  private fun createV1Database(heartbeats: Int = 2) {
    dbFile.parentFile?.mkdirs()
    val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    UsageSchema.CREATE_V1.forEach { db.execSQL(it.sql, it.args.toTypedArray()) }
    rows.forEachIndexed { index, row ->
      val (prompt, cached) = row.third
      val completion = 100 * (index + 1)
      db.execSQL(
        "INSERT INTO api_call_logs (timestamp, key_group_id, model_name, chat_window_id, " +
          "prompt_tokens, completion_tokens, cached_tokens, total_tokens, cost) " +
          "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        arrayOf<Any>(
          1_704_164_645_000L + index * 86_400_000L,
          "key_${index + 1}",
          row.second,
          row.first,
          prompt,
          completion,
          cached,
          prompt + completion,
          0.125 * (index + 1),
        )
      )
    }
    repeat(heartbeats) { index ->
      db.execSQL(
        "INSERT INTO user_heartbeats (timestamp, app_state) VALUES (?, 'foreground')",
        arrayOf<Any>(1_704_164_645_000L + index * 600_000L)
      )
    }
    db.version = 1
    db.close()
  }

  private fun columnsOf(db: SQLiteDatabase, table: String): Set<String> {
    val result = mutableSetOf<String>()
    db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
      val nameIndex = cursor.getColumnIndexOrThrow("name")
      while (cursor.moveToNext()) result.add(cursor.getString(nameIndex))
    }
    return result
  }

  private fun countOf(db: SQLiteDatabase, table: String): Long =
    db.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

  /** 一条流水表的五个合计:token 与金额有没有被动过,看这几个数就够了。 */
  private fun totalsOf(db: SQLiteDatabase): List<Double> = db.rawQuery(
    "SELECT SUM(prompt_tokens), SUM(completion_tokens), SUM(cached_tokens), " +
      "SUM(total_tokens), SUM(cost) FROM api_call_logs",
    null
  ).use { cursor ->
    cursor.moveToFirst()
    listOf(
      cursor.getDouble(0),
      cursor.getDouble(1),
      cursor.getDouble(2),
      cursor.getDouble(3),
      cursor.getDouble(4),
    )
  }

  private fun openReadOnly(file: File): SQLiteDatabase =
    SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)

  @Test
  fun v1数据库能迁移到最新版本且历史流水与心跳一条不少() {
    createV1Database()
    val beforeLogs = openReadOnly(dbFile).use { countOf(it, UsageSchema.TABLE_CALL_LOGS) }
    val beforeHeartbeats = openReadOnly(dbFile).use { countOf(it, UsageSchema.TABLE_HEARTBEATS) }
    val beforeTotals = openReadOnly(dbFile).use { totalsOf(it) }
    assertEquals(3L, beforeLogs)
    assertEquals(2L, beforeHeartbeats)

    val db = openHelper().writableDatabase
    assertEquals(UsageSchema.VERSION, db.version)
    assertEquals(beforeLogs, countOf(db, UsageSchema.TABLE_CALL_LOGS))
    assertEquals(beforeHeartbeats, countOf(db, UsageSchema.TABLE_HEARTBEATS))
    // Token 数量与金额一分不变
    assertEquals(beforeTotals, totalsOf(db))

    // 新列齐全,老列(含 cost / chat_window_id)一个没少
    val columns = columnsOf(db, UsageSchema.TABLE_CALL_LOGS)
    assertTrue(columns.containsAll(UsageSchema.columnsOf(2)))
    assertTrue(columns.contains(UsageSchema.Columns.CHAT_WINDOW_ID))
    assertTrue(columns.contains(UsageSchema.Columns.COST))
  }

  @Test
  fun 历史记录的新字段默认值与回填值正确() {
    createV1Database()
    val db = openHelper().writableDatabase

    var index = 0
    db.rawQuery(
      "SELECT chat_window_id, cost, character_id, character_uid, conversation_id, provider_id, " +
        "model_role, estimated_amount, estimated_currency, original_amount, original_currency, " +
        "fx_rate, status, latency_ms, is_stream FROM api_call_logs ORDER BY id ASC",
      null
    ).use { cursor ->
      while (cursor.moveToNext()) {
        val window = cursor.getString(0)
        val cost = cursor.getDouble(1)
        // 角色:从 chat_window_id 回填;开发者控制台的伪窗口不归任何角色卡
        assertEquals(
          if (window == UsageSchema.WINDOW_DEVELOPER_CONSOLE) "" else window,
          cursor.getString(2)
        )
        // 无法恢复的信息一律「未记录」,不编造
        assertTrue("character_uid 应为 NULL", cursor.isNull(3))
        assertNull(cursor.getString(3))
        assertEquals("", cursor.getString(4))
        assertEquals("", cursor.getString(5))
        assertEquals(UsageSchema.UNKNOWN_VALUE, cursor.getString(6))
        assertEquals(cost, cursor.getDouble(7), 1e-12)
        assertEquals(Pricing.CURRENCY_CNY, cursor.getString(8))
        assertTrue("original_amount 应为 NULL", cursor.isNull(9))
        assertEquals("", cursor.getString(10))
        assertTrue("fx_rate 应为 NULL", cursor.isNull(11))
        assertEquals(UsageSchema.UNKNOWN_VALUE, cursor.getString(12))
        assertTrue("latency_ms 应为 NULL", cursor.isNull(13))
        assertTrue("is_stream 应为 NULL", cursor.isNull(14))
        index++
      }
    }
    assertEquals(3, index)
  }

  @Test
  fun 迁移前会留下可读的备份且只保留最近两份() {
    createV1Database()
    openHelper().writableDatabase // 触发迁移,顺带产生第 1 份备份

    val backups = UsageBackup.list(dbFile)
    assertEquals(1, backups.size)
    val backup = backups.first()
    assertTrue(backup.name.startsWith("usage-migration-test-v1-"))
    openReadOnly(backup).use { snapshot ->
      assertEquals(3L, countOf(snapshot, UsageSchema.TABLE_CALL_LOGS))
      assertEquals(2L, countOf(snapshot, UsageSchema.TABLE_HEARTBEATS))
      // 备份是升级**前**的样子:还是 v1,没有新列
      assertEquals(1, snapshot.version)
      assertFalse(
        columnsOf(snapshot, UsageSchema.TABLE_CALL_LOGS).contains(UsageSchema.Columns.CHARACTER_ID)
      )
    }

    // 再攒两份,总数超过 2:最旧的那份被清掉
    UsageBackup.create(dbFile, 2, at = 2_000_000_000_000L)
    UsageBackup.create(dbFile, 2, at = 2_000_000_000_001L)
    val kept = UsageBackup.list(dbFile)
    assertEquals(2, kept.size)
    assertFalse(kept.any { it.name == backup.name })
  }

  @Test
  fun 备份可以恢复到一份新文件里() {
    createV1Database()
    openHelper().writableDatabase
    val backup = UsageBackup.list(dbFile).first()

    val restored = File(dbFile.parentFile, RESTORED_NAME)
    runCatching { restored.delete() }
    assertTrue(UsageBackup.restoreTo(backup, restored))
    openReadOnly(restored).use { snapshot ->
      assertEquals(3L, countOf(snapshot, UsageSchema.TABLE_CALL_LOGS))
      // 1000 + 200 + 300
      assertEquals(1500.0, totalsOf(snapshot)[0], 0.0)
    }
    restored.delete()
  }

  @Test
  fun 迁移到一半失败会整体回滚且版本不前进() {
    createV1Database()
    val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    assertEquals(1, db.version)

    val steps = listOf(
      UsageMigration(
        from = 1,
        to = 2,
        statements = listOf(
          UsageSql("ALTER TABLE api_call_logs ADD COLUMN rollback_probe TEXT"),
          // 这句一定失败:表不存在
          UsageSql("ALTER TABLE no_such_table ADD COLUMN boom TEXT"),
        )
      )
    )
    var failed = false
    try {
      UsageMigrator.run(db, steps)
    } catch (error: UsageMigrationException) {
      failed = true
    }
    assertTrue("坏语句必须抛 UsageMigrationException", failed)
    // 第一句的改动也一起回滚了
    assertFalse(columnsOf(db, UsageSchema.TABLE_CALL_LOGS).contains("rollback_probe"))
    assertEquals(1, db.version)
    assertEquals(3L, countOf(db, UsageSchema.TABLE_CALL_LOGS))
    db.close()
  }

  @Test
  fun 不支持的安全路径会让升级直接失败并保住旧库() {
    // 把库的版本号写成将来才有的版本(降级场景):不该发生的升级必须拒绝,数据原样留着
    createV1Database()
    SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { it.version = UsageSchema.VERSION + 1 }

    var failed = false
    try {
      openHelper().writableDatabase
    } catch (error: Throwable) {
      failed = true
    }
    assertTrue("降级必须拒绝", failed)

    openReadOnly(dbFile).use { snapshot ->
      assertEquals(UsageSchema.VERSION + 1, snapshot.version)
      assertEquals(3L, countOf(snapshot, UsageSchema.TABLE_CALL_LOGS))
    }
  }

  @Test
  fun 新流水的扩展字段能落库并读回() {
    createV1Database()
    val helper = openHelper()
    val entry = UsageWriter.build(
      UsageCall(
        timestamp = 1_704_250_000_000L,
        keyGroupId = "key_new",
        model = "deepseek-flash",
        chatWindowId = "friend_a",
        usage = ApiUsage(
          promptTokens = 1_000_000,
          completionTokens = 500_000,
          cachedTokens = 400_000,
          totalTokens = 1_500_000,
          cacheWriteTokens = 2_000,
          reasoningTokens = 3_000,
        ),
        characterId = "friend_a",
        characterUid = 7L,
        conversationId = "conv_1",
        providerId = "api.deepseek.com",
        modelRole = UsageModelRole.CHAT,
        latencyMs = 2_400L,
        isStream = true,
      ),
      PriceConfig().priceOf("deepseek-flash"),
      PriceConfig().usdToCny,
    )
    assertNotNull(entry)
    val id = helper.insertEntry(entry!!)
    assertTrue(id > 0L)

    helper.writableDatabase.rawQuery(
      "SELECT character_id, character_uid, conversation_id, provider_id, model_role, " +
        "cache_write_tokens, reasoning_tokens, estimated_amount, estimated_currency, " +
        "original_amount, original_currency, fx_rate, status, latency_ms, is_stream " +
        "FROM api_call_logs WHERE id = ?",
      arrayOf(id.toString())
    ).use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("friend_a", cursor.getString(0))
      assertEquals(7L, cursor.getLong(1))
      assertEquals("conv_1", cursor.getString(2))
      assertEquals("api.deepseek.com", cursor.getString(3))
      assertEquals(UsageModelRole.CHAT, cursor.getString(4))
      assertEquals(2_000, cursor.getInt(5))
      assertEquals(3_000, cursor.getInt(6))
      // deepseek-flash 内置单价:输入 2 / 缓存 0.5 / 输出 8(元每百万 token)
      assertEquals(5.4, cursor.getDouble(7), 1e-9)
      assertEquals(Pricing.CURRENCY_CNY, cursor.getString(8))
      assertEquals(5.4, cursor.getDouble(9), 1e-9)
      assertEquals(Pricing.CURRENCY_CNY, cursor.getString(10))
      assertEquals(1.0, cursor.getDouble(11), 1e-9)
      assertEquals(UsageStatus.SUCCESS, cursor.getString(12))
      assertEquals(2_400L, cursor.getLong(13))
      assertEquals(1, cursor.getInt(14))
    }
  }

  private companion object {
    const val RESTORED_NAME = "usage-migration-restored.db"
  }
}
