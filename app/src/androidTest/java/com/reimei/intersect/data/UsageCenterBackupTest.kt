package com.reimei.intersect.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 整包备份里「用量记录」这一段([UsageCenterBackup])的真机测试。
 *
 * 为什么是 androidTest 而不是单元测试:snapshot / restore 的每一步都压在真 SQLite 引擎上
 * (`PRAGMA table_info` 的列序、`SELECT *` 取出的**存储类型**、`compileStatement` 的按位绑定、
 * 事务回滚)。JVM 单元测试里这些 API 都是空壳,断言不出任何东西,工程也没有 Robolectric;
 * 所以和 [UsageMigrationDbTest] 一样,拿真引擎跑。
 *
 * 隔离:每个用例自己 `UsageDb(context, 临时库名)` 开**独立**的库文件,源库(造快照)与
 * 目标库(被恢复)分开;全程不碰 [UsageDb.of] 那条单例 —— 那才是用户的 `usage.db`。
 * 收尾把临时库(含 -wal / -shm)与它可能顺带产生的迁移备份一起清掉。
 */
@RunWith(AndroidJUnit4::class)
class UsageCenterBackupTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  /** 用例里开过的 helper 与库名:关连接、删文件都在 [cleanup] 里统一做。 */
  private val helpers = mutableListOf<UsageDb>()
  private val names = mutableListOf<String>()
  private val testPrefix = "usage-backup-test-${java.util.UUID.randomUUID()}-"

  private val logs = UsageSchema.TABLE_CALL_LOGS
  private val beats = UsageSchema.TABLE_HEARTBEATS
  private val unmetered = UsageSchema.TABLE_UNMETERED

  /**
   * 三张表的顺序刻意与 [UsageCenterBackup] 内部一致:
   * 恢复是按这个顺序逐表写的,「写到第二张表失败时第一张表要跟着回滚」这类断言依赖它。
   */
  private val tables = listOf(logs, beats, unmetered)

  /** 固定时间点:2024-01-02 03:04:05 UTC(与其它统计库测试同一基准,便于对账)。 */
  private val base = 1_704_164_645_000L
  private val tenMinutes = 600_000L
  private val dayMs = 86_400_000L

  /** 每个用例都从「没有临时库」开始:手工跑过一次没清干净也不会影响下一次。 */
  @Before
  fun setUp() {
    cleanup()
  }

  @After
  fun tearDown() {
    cleanup()
  }

  private fun cleanup() {
    helpers.forEach { runCatching { it.close() } }
    helpers.clear()
    names.forEach { name ->
      val file = context.getDatabasePath(name)
      listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
        runCatching { File(file.absolutePath + suffix).delete() }
      }
      // 共享目录中只删除本次随机测试库的备份及侧车,包括孤立侧车。
      val prefix = "${file.nameWithoutExtension}-v"
      UsageBackup.dirOf(file).listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { backup ->
        runCatching { backup.delete() }
      }
    }
    names.clear()
  }

  // ------------------------------------------------------------------ 夹具

  /** 开一份临时库(不存在就按 v1 → v3 建好),用完自动关闭并删除。 */
  private fun openDb(name: String): SQLiteDatabase {
    val isolatedName = testPrefix + name
    val helper = UsageDb(context, isolatedName)
    helpers += helper
    if (isolatedName !in names) names += isolatedName
    return helper.writableDatabase
  }

  private fun countOf(db: SQLiteDatabase, table: String): Long =
    db.rawQuery("SELECT COUNT(*) FROM \"$table\"", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }

  private fun columnsOf(db: SQLiteDatabase, table: String): List<String> =
    db.rawQuery("PRAGMA table_info(\"$table\")", null).use { cursor ->
      val index = cursor.getColumnIndexOrThrow("name")
      buildList { while (cursor.moveToNext()) add(cursor.getString(index)) }
    }

  /**
   * 整张表读成「每行 × 每格」的文本:类型 + 值。
   *
   * 逐格对比时连 NULL 和空串的区别也看得出来 —— 这正是恢复最容易翻车的地方
   * (NULL 被绑成 '' 或 0,金额被当成整数)。REAL 用 `toString()` 对比是安全的:
   * 同一个 8 字节 IEEE 值经过 `Double.toString` / `toDouble` 往返不会变。
   */
  private fun dump(db: SQLiteDatabase, table: String): List<List<String>> {
    val columns = columnsOf(db, table)
    val rows = mutableListOf<List<String>>()
    db.rawQuery("SELECT * FROM \"$table\" ORDER BY id", null).use { cursor ->
      while (cursor.moveToNext()) {
        rows += columns.indices.map { i ->
          when (cursor.getType(i)) {
            Cursor.FIELD_TYPE_NULL -> "${columns[i]}=NULL"
            Cursor.FIELD_TYPE_INTEGER -> "${columns[i]}=int:${cursor.getLong(i)}"
            Cursor.FIELD_TYPE_FLOAT -> "${columns[i]}=real:${cursor.getDouble(i)}"
            Cursor.FIELD_TYPE_BLOB ->
              "${columns[i]}=blob:${Base64.encodeToString(cursor.getBlob(i), Base64.NO_WRAP)}"
            else -> "${columns[i]}=text:${cursor.getString(i)}"
          }
        }
      }
    }
    return rows
  }

  /** 在 [db] 里造一份「有代表性」的用量数据:三张表各两行,类型覆盖 INTEGER / REAL / TEXT / NULL。 */
  private fun seedUsage(db: SQLiteDatabase) {
    // 流水 1:字段最全的一行
    db.execSQL(
      "INSERT INTO \"$logs\" (id, timestamp, key_group_id, model_name, chat_window_id, prompt_tokens, " +
        "completion_tokens, cached_tokens, total_tokens, cost, character_uid, conversation_id, " +
        "fx_rate, latency_ms, is_stream, pricing_local_time) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
      arrayOf<Any?>(
        1L, base, "key_1", "deepseek-flash", "friend_a", 1000, 500, 400, 1500, 0.125,
        42L, "", 7.2, 1234L, 1, "2024-01-02 03:04:05",
      )
    )
    // 流水 2:可空列全为 NULL、含中文,金额 0 —— NULL 与 0 必须原样回来,不能互相顶替
    db.execSQL(
      "INSERT INTO \"$logs\" (id, timestamp, key_group_id, model_name, chat_window_id, prompt_tokens, " +
        "completion_tokens, cached_tokens, total_tokens, cost, character_uid, conversation_id, " +
        "fx_rate, latency_ms, is_stream, pricing_local_time) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
      arrayOf<Any?>(
        2L, base + dayMs, "", "qwen-max", "角色·乙", 200, 0, 0, 200, 0.0,
        null, "conv_2", null, null, null, "",
      )
    )
    // 心跳:前台 / 后台各一条
    db.execSQL(
      "INSERT INTO \"$beats\" (id, timestamp, app_state) VALUES (?,?,?)",
      arrayOf<Any?>(1L, base, "foreground")
    )
    db.execSQL(
      "INSERT INTO \"$beats\" (id, timestamp, app_state) VALUES (?,?,?)",
      arrayOf<Any?>(2L, base + tenMinutes, "background")
    )
    // 未计量事件:没有 token 的那些请求也在这个备份段里
    db.execSQL(
      "INSERT INTO \"$unmetered\" (id, timestamp, metering_status, reason, key_group_id, provider_id, " +
        "model_name, model_role, character_id, conversation_id, chat_window_id, status) " +
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
      arrayOf<Any?>(
        1L, base, "missing_usage", "服务商未返回 usage", "key_1", "api.deepseek.com",
        "deepseek-flash", "chat", "friend_a", "conv_1", "friend_a", "success",
      )
    )
    db.execSQL(
      "INSERT INTO \"$unmetered\" (id, timestamp, metering_status, reason) VALUES (?,?,?,?)",
      arrayOf<Any?>(2L, base, "request_failed", "")
    )
  }

  /** 只往 [table] 塞一行:用来造「本机某张表非空」的目标库。 */
  private fun seedOneRow(db: SQLiteDatabase, table: String) {
    when (table) {
      logs -> db.execSQL("INSERT INTO \"$logs\" (timestamp) VALUES (?)", arrayOf<Any?>(base))
      beats -> db.execSQL(
        "INSERT INTO \"$beats\" (timestamp, app_state) VALUES (?, 'foreground')",
        arrayOf<Any?>(base)
      )
      unmetered -> db.execSQL("INSERT INTO \"$unmetered\" (timestamp) VALUES (?)", arrayOf<Any?>(base))
      else -> error("未知表: $table")
    }
  }

  // ---- 快照的 JSON 改写小工具(用来伪造各种「坏备份」) ----

  /** 复制一份快照再改:避免改到同一对象上,用例之间互不影响。 */
  private fun copyOf(snapshot: JSONObject): JSONObject = JSONObject(snapshot.toString())

  private fun setColumns(snapshot: JSONObject, table: String, names: List<String>) {
    val array = JSONArray()
    names.forEach { array.put(it) }
    snapshot.getJSONObject(table).put("columns", array)
  }

  // ------------------------------------------------------------------ 往返

  @Test
  fun 三张表的快照往返后每个单元格都一致() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val snapshot = UsageCenterBackup.snapshot(source)

    assertEquals("快照要带上库版本,恢复端据此拒绝不兼容的备份", UsageSchema.VERSION, snapshot.getInt("version"))
    tables.forEach { assertTrue("快照里必须有 $it 这一段", snapshot.has(it)) }

    val target = openDb("usage-center-backup-dst.db")
    val message = UsageCenterBackup.restore(target, snapshot)
    // 2 条流水 + 2 条心跳 + 2 条未计量 = 6
    assertEquals("用量记录已恢复 6 条", message)

    tables.forEach { table ->
      assertEquals("$table 的行数", countOf(source, table), countOf(target, table))
      assertEquals("$table 的每个单元格(类型 + 值)", dump(source, table), dump(target, table))
    }
    // 快照是只读的:源库不能被写
    assertEquals(6L, tables.sumOf { countOf(source, it) })
  }

  @Test
  fun 整包格式序列化后在隔离库往返() {
    val source = openDb("envelope-source.db")
    seedUsage(source)
    val payload = BackupPayload(characters = emptyList(), chats = emptyList(), apiKeys = emptyList(),
      usage = UsageCenterBackup.snapshot(source))
    val encoded = BackupFormat.payloadJson(payload).toString()
    val decoded = BackupFormat.payloadFromJson(BackupSection.Full, JSONObject(encoded))
    val target = openDb("envelope-target.db")
    assertEquals("用量记录已恢复 6 条", UsageCenterBackup.restore(target, decoded.usage))
    tables.forEach { assertEquals("序列化往返 $it", dump(source, it), dump(target, it)) }
  }

  @Test
  fun 内容计数排除心跳且双表非空时整段保持不变() {
    val source = openDb("count-source.db")
    seedUsage(source)
    val snapshot = UsageCenterBackup.snapshot(source)
    assertEquals(4, UsageCenterBackup.contentRowCount(snapshot))
    assertEquals(0, UsageCenterBackup.contentRowCount(null))

    val target = openDb("both-blocked.db")
    tables.forEach { seedOneRow(target, it) }
    val before = tables.associateWith { dump(target, it) }
    assertEquals(
      "用量记录已跳过:本机已有调用流水 / 未计量事件记录",
      UsageCenterBackup.restore(target, snapshot),
    )
    tables.forEach { assertEquals(before.getValue(it), dump(target, it)) }
  }

  @Test
  fun 空库的快照恢复出0条而不是造假行() {
    val source = openDb("usage-center-backup-src.db")
    val snapshot = UsageCenterBackup.snapshot(source)
    val target = openDb("usage-center-backup-dst.db")

    assertEquals("用量记录已恢复 0 条", UsageCenterBackup.restore(target, snapshot))
    tables.forEach { assertEquals("$it 不能凭空多出行", 0L, countOf(target, it)) }
  }

  /**
   * 二进制单元格走 Base64 中转。
   *
   * 真实用量数据里没有 BLOB(表里也没有 BLOB 列),但 snapshot/restore 各有一条 `"b"` 分支,
   * 只要有一端写错,备份文件就会在恢复时悄悄变成空值 —— 这里用 TEXT 列塞字节把它跑通
   * (SQLite 的 TEXT 亲和性会把 BLOB 原样存下来)。
   */
  @Test
  fun BLOB单元格往返后仍是原始字节() {
    val payload = byteArrayOf(0, 1, 2, 127, -1, -128, 64)
    val source = openDb("usage-center-backup-src.db")
    source.execSQL(
      "INSERT INTO \"$logs\" (timestamp, key_group_id, price_unit_input) VALUES (?,?,?)",
      arrayOf<Any?>(base, "key_blob", payload)
    )

    val target = openDb("usage-center-backup-dst.db")
    UsageCenterBackup.restore(target, UsageCenterBackup.snapshot(source))

    target.rawQuery("SELECT price_unit_input FROM \"$logs\"", null).use { cursor ->
      assertTrue("恢复后应当有这一行", cursor.moveToFirst())
      assertEquals("字节必须还是 BLOB 而不是被当成文本", Cursor.FIELD_TYPE_BLOB, cursor.getType(0))
      assertArrayEquals(payload, cursor.getBlob(0))
    }
  }

  // -------------------------------------------------------------- 拒绝与跳过

  /** 真实用量任一表非空时整段跳过,包括备份中的心跳。 */
  @Test
  fun 真实用量非空就跳过恢复且本机数据原样保留() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val snapshot = UsageCenterBackup.snapshot(source)

    listOf(logs to "调用流水", unmetered to "未计量事件").forEachIndexed { index, (nonEmpty, label) ->
      val target = openDb("usage-center-backup-skip-$index.db")
      seedOneRow(target, nonEmpty)
      val before = tables.associateWith { dump(target, it) }

      assertEquals(
        "$nonEmpty 非空时应当整段跳过",
        "用量记录已跳过:本机已有${label}记录",
        UsageCenterBackup.restore(target, snapshot),
      )
      tables.forEach { table ->
        assertEquals("$nonEmpty 非空时 $table 必须一字不改", before.getValue(table), dump(target, table))
      }
    }
  }

  @Test
  fun 仅有本机心跳时保留心跳并恢复真实用量() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val target = openDb("usage-center-backup-heartbeat.db")
    seedOneRow(target, beats)
    val localBeats = dump(target, beats)

    assertEquals(
      "用量记录已恢复 4 条;前台采样本机已有记录,已跳过",
      UsageCenterBackup.restore(target, UsageCenterBackup.snapshot(source)),
    )
    assertEquals(localBeats, dump(target, beats))
    listOf(logs, unmetered).forEach { assertEquals(dump(source, it), dump(target, it)) }
  }

  /** 老备份里根本没有用量段(`usage` 为 null):保留本机数据,不报错、不当成空备份清空。 */
  @Test
  fun 旧备份没有用量段时保留本机数据() {
    val target = openDb("usage-center-backup-dst.db")
    seedOneRow(target, logs)
    val before = tables.associateWith { dump(target, it) }

    assertEquals(
      "用量记录未包含在备份中,已保留本机数据",
      UsageCenterBackup.restore(target, null),
    )
    tables.forEach { assertEquals("$it 必须原样保留", before.getValue(it), dump(target, it)) }

    // 空库遇到老备份同样什么都不发生
    val empty = openDb("usage-center-backup-old-empty.db")
    assertEquals(
      "用量记录未包含在备份中,已保留本机数据",
      UsageCenterBackup.restore(empty, null),
    )
    tables.forEach { assertEquals("$it 不能被清空成「成功恢复」", 0L, countOf(empty, it)) }
  }

  /** 版本不兼容(比本机新或旧)一律拒绝,并且一行都不许写 —— 不猜缺的字段,也不丢新的字段。 */
  @Test
  fun 版本不兼容的备份被拒绝且一行都不写() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val good = UsageCenterBackup.snapshot(source)

    listOf(UsageSchema.VERSION - 1, UsageSchema.VERSION + 1).forEachIndexed { index, version ->
      val snapshot = copyOf(good).apply { put("version", version) }
      val target = openDb("usage-center-backup-version-$index.db")

      val failure = runCatching { UsageCenterBackup.restore(target, snapshot) }.exceptionOrNull()
      assertTrue("v$version 的用量段必须被拒绝,实际: $failure", failure is IllegalArgumentException)
      assertTrue("拒绝理由要说清是版本问题", failure!!.message!!.contains("版本"))
      tables.forEach { table ->
        assertEquals("v$version 被拒绝后 $table 不能留任何行", 0L, countOf(target, table))
      }

      // 被拒绝的事务必须已经收尾干净:紧接着恢复一份好备份要能成功、条数不少
      assertEquals(
        "拒绝 v$version 之后,本机仍应能正常恢复一份兼容的备份",
        "用量记录已恢复 6 条",
        UsageCenterBackup.restore(target, good),
      )
    }
  }

  /**
   * 字段不匹配(缺列 / 多列 / 顺序不同)一律拒绝。
   *
   * 三种都要拒:缺列会让新字段变 NULL,多列会让新数据被丢掉,
   * 而**顺序不同**最阴险 —— 恢复是按位置绑定的,顺序一换就把值写进了错的列。
   *
   * 恢复在写入前验证所有表的字段,因此不兼容时不能写入任何表。
   */
  @Test
  fun 字段不匹配的备份在写入前被拒绝() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val good = UsageCenterBackup.snapshot(source)

    val cases = listOf(
      "缺列" to copyOf(good).apply { setColumns(this, logs, columnsOf(source, logs).dropLast(1)) },
      "多列" to copyOf(good).apply { setColumns(this, beats, columnsOf(source, beats) + "ghost_column") },
      "顺序不同" to copyOf(good).apply { setColumns(this, unmetered, columnsOf(source, unmetered).reversed()) },
    )

    cases.forEachIndexed { index, (label, snapshot) ->
      val target = openDb("usage-center-backup-columns-$index.db")
      val failure = runCatching { UsageCenterBackup.restore(target, snapshot) }.exceptionOrNull()

      assertTrue("$label 的用量段必须被拒绝,实际: $failure", failure is IllegalArgumentException)
      assertTrue("$label:拒绝理由要说清是哪张表的字段", failure!!.message!!.startsWith("用量表字段不兼容"))
      tables.forEach { table ->
        assertEquals("$label 被拒绝后 $table 不能留半张表", 0L, countOf(target, table))
      }
    }
  }

  @Test
  fun 坏编码在后续表写入时回滚且保留本机心跳() {
    val source = openDb("bad-encoding-source.db")
    seedUsage(source)
    val good = UsageCenterBackup.snapshot(source)
    val badCells: List<Any> = listOf(123, "x:1", "i:01", "i:9223372036854775808", "f:NaN", "f:1.0E999", "b:%%%")
    badCells.forEachIndexed { index, cell ->
      val snapshot = copyOf(good)
      // 未计量表最后写入:此前流水已插入,心跳因本机非空而跳过。
      snapshot.getJSONObject(unmetered).getJSONArray("rows").getJSONArray(0).put(1, cell)
      val target = openDb("bad-encoding-$index.db")
      seedOneRow(target, beats)
      val before = tables.associateWith { dump(target, it) }
      val failure = runCatching { UsageCenterBackup.restore(target, snapshot) }.exceptionOrNull()
      assertTrue("坏编码 $cell 应被拒绝: $failure", failure is IllegalArgumentException)
      tables.forEach { assertEquals("坏编码回滚 $it", before.getValue(it), dump(target, it)) }
      assertEquals("用量记录已恢复 4 条;前台采样本机已有记录,已跳过", UsageCenterBackup.restore(target, good))
    }
  }

  @Test
  fun 数据库约束失败时回滚先前表并可再次恢复() {
    val source = openDb("constraint-source.db")
    seedUsage(source)
    val good = UsageCenterBackup.snapshot(source)
    val bad = copyOf(good)
    val timestamp = columnsOf(source, unmetered).indexOf("timestamp")
    assertTrue(timestamp >= 0)
    // 编码合法但违反 NOT NULL,确保覆盖 executeInsert 的数据库错误路径。
    bad.getJSONObject(unmetered).getJSONArray("rows").getJSONArray(0).put(timestamp, "n")
    val target = openDb("constraint-target.db")
    val failure = runCatching { UsageCenterBackup.restore(target, bad) }.exceptionOrNull()
    assertTrue("违反约束应失败: $failure", failure is android.database.sqlite.SQLiteException)
    tables.forEach { assertEquals("约束失败后 $it 回滚", 0L, countOf(target, it)) }
    assertEquals("用量记录已恢复 6 条", UsageCenterBackup.restore(target, good))
    tables.forEach { assertEquals(dump(source, it), dump(target, it)) }
  }

  /** 单行字段数对不上(备份被截断 / 手改坏)同样整段回滚,而不是插一条残缺记录。 */
  @Test
  fun 记录字段数不匹配时整批回滚() {
    val source = openDb("usage-center-backup-src.db")
    seedUsage(source)
    val snapshot = copyOf(UsageCenterBackup.snapshot(source))

    val rows = snapshot.getJSONObject(beats).getJSONArray("rows")
    val first = rows.getJSONArray(0)
    val shortened = JSONArray()
    for (i in 0 until first.length() - 1) shortened.put(first.get(i))
    rows.remove(0)
    rows.put(shortened)

    val target = openDb("usage-center-backup-dst.db")
    val failure = runCatching { UsageCenterBackup.restore(target, snapshot) }.exceptionOrNull()
    assertTrue("字段数不对的记录必须被拒绝,实际: $failure", failure is IllegalArgumentException)
    assertTrue("拒绝理由要说清字段数", failure!!.message!!.contains("字段数不匹配"))
    // 流水表的两行已经写过,必须跟着回滚
    tables.forEach { assertEquals("$it 不能留下半批数据", 0L, countOf(target, it)) }
  }
}
