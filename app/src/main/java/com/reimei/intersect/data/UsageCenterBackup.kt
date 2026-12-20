package com.reimei.intersect.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「软件备份」里的用量记录这一段([UsageDb] 的三张表)。
 *
 * 两条硬约束,改之前先看清楚:
 *
 * 1. **只做逻辑读写**:SELECT 出来、INSERT 回去,绝不替换正在被 [UsageDb.of] 打开着的库文件或它的 WAL。
 *    同类备份里 [UsageBackup] 走的是文件复制,那条路要求目标库没被打开,这里用不了。
 * 2. **只补空用量**:真实用量两表任一非空就整段跳过;仅心跳非空时保留心跳并恢复真实用量。
 *
 * 单元格不建对象,一行就是一个字符串数组,值带类型前缀(NULL 与 0、'' 必须能分开):
 * `n` = NULL,`i:` 整数,`f:` 浮点,`s:` 文本,`b:` Base64 二进制。
 * 快照和整包 JSON 仍完整驻留内存,数据量大时可能耗尽内存。
 */
internal object UsageCenterBackup {
  private val tables = listOf(UsageSchema.TABLE_CALL_LOGS, UsageSchema.TABLE_HEARTBEATS, UsageSchema.TABLE_UNMETERED)

  /**
   * 代表「用户真实用量」的两张表。
   *
   * [UsageSchema.TABLE_HEARTBEATS] 不在此列:前台采样每 10 分钟自动写一条,新机装完没多久就有几千行,
   * 拿它当「本机已有用量记录」的判据会让「只补空库」永远不成立。
   */
  private val contentTables = listOf(UsageSchema.TABLE_CALL_LOGS, UsageSchema.TABLE_UNMETERED)

  private val tableLabels = mapOf(
    UsageSchema.TABLE_CALL_LOGS to "调用流水",
    UsageSchema.TABLE_HEARTBEATS to "前台采样",
    UsageSchema.TABLE_UNMETERED to "未计量事件",
  )

  private fun label(table: String) = tableLabels[table] ?: table

  private fun quote(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

  private fun columns(db: SQLiteDatabase, table: String): List<String> =
    db.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c ->
      buildList { while (c.moveToNext()) add(c.getString(1)) }
    }.also { require(it.isNotEmpty()) { "用量表缺失: $table" } }

  private fun isEmpty(db: SQLiteDatabase, table: String): Boolean =
    db.rawQuery("SELECT 1 FROM ${quote(table)} LIMIT 1", null).use { !it.moveToFirst() }

  // ---------------------------------------------------------------- 导出

  fun snapshot(db: SQLiteDatabase): JSONObject {
    db.beginTransaction()
    try {
      val result = JSONObject().put("version", db.version)
      for (table in tables) {
        val names = columns(db, table)
        val rows = JSONArray()
        db.rawQuery("SELECT * FROM ${quote(table)}", null).use { c ->
          while (c.moveToNext()) {
            val row = JSONArray()
            for (i in names.indices) row.put(encode(c, i))
            rows.put(row)
          }
        }
        result.put(table, JSONObject().put("columns", JSONArray(names)).put("rows", rows))
      }
      db.setTransactionSuccessful()
      return result
    } finally { db.endTransaction() }
  }

  /** 备份里带的「真实用量」条数(流水 + 未计量事件);心跳是自动采样,不算用户的记录量。 */
  fun contentRowCount(snapshot: JSONObject?): Int = snapshot?.let { obj ->
    contentTables.sumOf { table -> obj.optJSONObject(table)?.optJSONArray("rows")?.length() ?: 0 }
  } ?: 0

  private fun encode(c: Cursor, index: Int): String = when (c.getType(index)) {
    Cursor.FIELD_TYPE_NULL -> "n"
    Cursor.FIELD_TYPE_INTEGER -> "i:${c.getLong(index)}"
    Cursor.FIELD_TYPE_FLOAT -> "f:${c.getDouble(index)}"
    Cursor.FIELD_TYPE_STRING -> "s:${c.getString(index)}"
    Cursor.FIELD_TYPE_BLOB -> "b:${Base64.encodeToString(c.getBlob(index), Base64.NO_WRAP)}"
    else -> error("未知用量字段类型")
  }

  // ---------------------------------------------------------------- 恢复

  /**
   * 把 [snapshot] 写回 [db],返回给用户看的一句话。
   *
   * [snapshot] 为 null = 老备份里没有这一段:什么都不动。
   * 版本或字段对不上时抛 [IllegalArgumentException],事务整体回滚 —— 宁可整段不要,也不补默认值。
   *
   * 判空按表来:调用流水或未计量事件在本机已有记录时整段跳过(用量行没有跨设备稳定身份,合并只能靠猜);
   * 只剩自动采样的心跳非空时,照常恢复真实用量,只跳过心跳表。
   */
  fun restore(db: SQLiteDatabase, snapshot: JSONObject?): String {
    if (snapshot == null) return "用量记录未包含在备份中,已保留本机数据"
    db.beginTransaction()
    try {
      require(snapshot.getInt("version") == db.version) { "用量库版本不兼容" }
      // 先把三张表的字段全验完再动手:字段不对时不该已经写进去半份数据
      val plan = tables.map { table ->
        val data = snapshot.getJSONObject(table)
        val names = data.getJSONArray("columns")
        val actual = columns(db, table)
        require((0 until names.length()).map { names.getString(it) } == actual) { "用量表字段不兼容: $table" }
        Triple(table, actual, data.getJSONArray("rows"))
      }
      val blocked = contentTables.filter { !isEmpty(db, it) }
      if (blocked.isNotEmpty()) {
        db.setTransactionSuccessful()
        return "用量记录已跳过:本机已有" + blocked.joinToString(" / ") { label(it) } + "记录"
      }
      var inserted = 0
      val skipped = mutableListOf<String>()
      for ((table, actual, rows) in plan) {
        // 走到这里真实用量表都是空的,剩下可能非空的只有心跳表
        if (!isEmpty(db, table)) {
          skipped.add(table)
          continue
        }
        inserted += insertAll(db, table, actual, rows)
      }
      db.setTransactionSuccessful()
      return when {
        inserted > 0 && skipped.isNotEmpty() -> "用量记录已恢复 $inserted 条;前台采样本机已有记录,已跳过"
        inserted > 0 -> "用量记录已恢复 $inserted 条"
        else -> "用量记录已恢复 0 条"
      }
    } finally { db.endTransaction() }
  }

  private fun insertAll(db: SQLiteDatabase, table: String, actual: List<String>, rows: JSONArray): Int {
    if (rows.length() == 0) return 0
    val sql = "INSERT INTO ${quote(table)} (${actual.joinToString(",") { quote(it) }}) " +
      "VALUES (${actual.joinToString(",") { "?" }})"
    val stmt = db.compileStatement(sql)
    try {
      for (r in 0 until rows.length()) {
        val row = rows.getJSONArray(r)
        require(row.length() == actual.size) { "用量记录字段数不匹配" }
        stmt.clearBindings()
        for (i in actual.indices) {
          val cell = row.get(i)
          require(cell is String) { "用量字段编码必须是字符串" }
          bind(stmt, i + 1, cell)
        }
        stmt.executeInsert()
      }
      return rows.length()
    } finally { stmt.close() }
  }

  private fun bind(stmt: android.database.sqlite.SQLiteStatement, index: Int, cell: String) {
    if (cell == "n") { stmt.bindNull(index); return }
    require(cell.length >= 2 && cell[1] == ':') { "用量字段编码无效" }
    val value = cell.substring(2)
    when (cell[0]) {
      'i' -> {
        require(Regex("-?(0|[1-9][0-9]*)").matches(value)) { "用量整数字段无效" }
        stmt.bindLong(index, value.toLong())
      }
      'f' -> {
        require(Regex("-?(?:[0-9]+\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?").matches(value)) { "用量浮点字段无效" }
        val number = value.toDouble()
        require(number.isFinite()) { "用量浮点字段无效" }
        stmt.bindDouble(index, number)
      }
      's' -> stmt.bindString(index, value)
      'b' -> {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(Base64.encodeToString(bytes, Base64.NO_WRAP) == value) { "用量二进制字段无效" }
        stmt.bindBlob(index, bytes)
      }
      else -> throw IllegalArgumentException("未知用量字段类型")
    }
  }
}
