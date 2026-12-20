package com.reimei.intersect.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **设备上真实统计库**的迁移验证。
 *
 * 与 [UsageMigrationDbTest] 的分工:
 * - 那边造一份 v1 假库,专门验证迁移脚本的各种边界;
 * - 这里直接对着用户手机里那份 `usage.db` 跑 —— 因为真正要回答的问题是
 *   「我这台机器上已有的 23 条流水、131 条心跳,升到新版本后还在不在、数对不对」。
 *
 * 用的是 [UsageDb] 自己那条路径(App 启动时打开统计库走的就是它),
 * 所以等于把「第一次升级」在真实数据上先演一遍,并且**不上屏**:instrumented 测试跑在
 * 应用进程里,不需要拉起界面。
 *
 * 为了随时可回退,`onUpgrade` 会先备份;这里额外断言备份确实是升级**前**的样子。
 */
@RunWith(AndroidJUnit4::class)
class UsageRealDbMigrationTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val dbFile: File get() = context.getDatabasePath(UsageDb.DB_NAME)

  /** 迁移前后必须逐位相等的五个合计:流水数、心跳数、四类 token、金额。 */
  private data class Snapshot(
    val version: Int,
    val logs: Long,
    val heartbeats: Long,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val totalTokens: Long,
    val cost: Double,
  )

  private fun snapshotOf(file: File): Snapshot {
    val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    return try {
      db.rawQuery(
        "SELECT COUNT(*), SUM(prompt_tokens), SUM(completion_tokens), SUM(cached_tokens), " +
          "SUM(total_tokens), SUM(cost) FROM ${UsageSchema.TABLE_CALL_LOGS}",
        null
      ).use { cursor ->
        cursor.moveToFirst()
        Snapshot(
          version = db.version,
          logs = cursor.getLong(0),
          heartbeats = db.rawQuery("SELECT COUNT(*) FROM ${UsageSchema.TABLE_HEARTBEATS}", null)
            .use { if (it.moveToFirst()) it.getLong(0) else 0L },
          promptTokens = cursor.getLong(1),
          completionTokens = cursor.getLong(2),
          cachedTokens = cursor.getLong(3),
          totalTokens = cursor.getLong(4),
          cost = cursor.getDouble(5),
        )
      }
    } finally {
      db.close()
    }
  }

  @Test
  fun 设备上的真实统计库升级后历史流水与心跳一条不少且金额不变() {
    assumeTrue("设备上没有真实统计库,跳过", dbFile.exists() && dbFile.length() > 0L)
    val before = snapshotOf(dbFile)
    assumeTrue("真实库还没有任何流水,跳过", before.logs > 0L)

    // App 启动时打开统计库走的就是这条路径:onUpgrade 先备份,再事务迁移
    val helper = UsageDb(context, UsageDb.DB_NAME)
    val db = helper.writableDatabase

    assertEquals("结构版本必须升到最新", UsageSchema.VERSION, db.version)
    val after = snapshotOf(dbFile)
    assertEquals("历史流水条数不能变", before.logs, after.logs)
    assertEquals("心跳条数不能变", before.heartbeats, after.heartbeats)
    assertEquals("输入 token 不能变", before.promptTokens, after.promptTokens)
    assertEquals("输出 token 不能变", before.completionTokens, after.completionTokens)
    assertEquals("缓存 token 不能变", before.cachedTokens, after.cachedTokens)
    assertEquals("总 token 不能变", before.totalTokens, after.totalTokens)
    assertEquals("历史金额不能变", before.cost, after.cost, 0.0)

    if (before.version < UsageSchema.VERSION) {
      // 升级前的样子必须留了备份,而且备份里还是旧版本、旧条数
      val backup = UsageBackup.latest(dbFile)
      assertTrue("升级必须留下备份", backup != null && backup.exists())
      val snapshot = snapshotOf(backup!!)
      assertEquals(before.version, snapshot.version)
      assertEquals(before.logs, snapshot.logs)
      assertEquals(before.heartbeats, snapshot.heartbeats)
      assertEquals(before.cost, snapshot.cost, 0.0)
      assertTrue("备份只留最近两份", UsageBackup.list(dbFile).size <= UsageBackup.KEEP)
    }

    // 回填:历史行的 estimated_amount = cost,币种 CNY,model_role 未知,
    // 角色从 chat_window_id 来(开发者控制台的伪窗口除外),其余无法恢复的保持 NULL
    db.rawQuery(
      "SELECT chat_window_id, cost, character_id, character_uid, conversation_id, provider_id, " +
        "model_role, estimated_amount, estimated_currency, original_amount, original_currency, " +
        "fx_rate, status, latency_ms, is_stream FROM ${UsageSchema.TABLE_CALL_LOGS}",
      null
    ).use { cursor ->
      var checked = 0
      while (cursor.moveToNext()) {
        val window = cursor.getString(0) ?: ""
        val cost = cursor.getDouble(1)
        assertEquals(
          "控制台伪窗口不得归入角色卡",
          if (window == UsageSchema.WINDOW_DEVELOPER_CONSOLE) "" else window,
          cursor.getString(2) ?: ""
        )
        assertNull("历史没有角色 UID,不得编造", if (cursor.isNull(3)) null else cursor.getLong(3))
        assertEquals("", cursor.getString(4) ?: "")
        assertEquals("", cursor.getString(5) ?: "")
        assertEquals(UsageSchema.UNKNOWN_VALUE, cursor.getString(6))
        assertEquals("历史金额必须回填进 estimated_amount", cost, cursor.getDouble(7), 1e-12)
        assertEquals(Pricing.CURRENCY_CNY, cursor.getString(8))
        assertNull("原始金额历史里没有记录,不得编造", if (cursor.isNull(9)) null else cursor.getDouble(9))
        assertEquals("", cursor.getString(10) ?: "")
        assertNull("汇率历史里没有记录,不得编造", if (cursor.isNull(11)) null else cursor.getDouble(11))
        assertEquals(UsageSchema.UNKNOWN_VALUE, cursor.getString(12))
        assertNull("延迟历史里没有记录", if (cursor.isNull(13)) null else cursor.getLong(13))
        assertNull("流式标记历史里没有记录", if (cursor.isNull(14)) null else cursor.getInt(14))
        checked++
      }
      assertEquals(before.logs.toInt(), checked)
    }

    // 新增字段的索引齐了(多维统计按角色 / 会话 / 服务商查)
    val indexes = mutableSetOf<String>()
    db.rawQuery("PRAGMA index_list(${UsageSchema.TABLE_CALL_LOGS})", null).use { cursor ->
      val nameIndex = cursor.getColumnIndexOrThrow("name")
      while (cursor.moveToNext()) indexes.add(cursor.getString(nameIndex))
    }
    listOf(
      "index_call_logs_character_id",
      "index_call_logs_character_uid",
      "index_call_logs_conversation",
      "index_call_logs_provider",
      "index_call_logs_character_time",
    ).forEach { assertTrue("缺少索引 $it", indexes.contains(it)) }

    // 老字段必须还在(旧代码 / UsageStats / UsageExport 仍在读它们)
    val columns = mutableSetOf<String>()
    db.rawQuery("PRAGMA table_info(${UsageSchema.TABLE_CALL_LOGS})", null).use { cursor ->
      val nameIndex = cursor.getColumnIndexOrThrow("name")
      while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex))
    }
    listOf(
      UsageSchema.Columns.COST,
      UsageSchema.Columns.CHAT_WINDOW_ID,
      UsageSchema.Columns.KEY_GROUP_ID,
      UsageSchema.Columns.MODEL_NAME,
    ).forEach { assertTrue("老列 $it 不能丢", columns.contains(it)) }
    assertTrue(columns.containsAll(UsageSchema.columnsOf(UsageSchema.VERSION)))

    helper.close()
  }
}
