package com.reimei.intersect.data.memory

import android.database.Cursor
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import com.reimei.intersect.data.RestoreMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * P1 —— 「软件备份」里的记忆数据库这一段(memory.db 的三张表)。
 *
 * 三条约束,改之前先看清楚:
 *
 * 1. **只做逻辑读写**:SELECT 出来、INSERT 回去,绝不替换正在被 [MemoryDb] 打开着的库文件或它的 WAL
 *    (与 [com.reimei.intersect.data.UsageCenterBackup] 同一套做法)。
 * 2. **覆盖 = 整表替换;合并 = 只补本机还没有的角色**。memory.db 的三张表都按 `friend_id` 归属,
 *    合并时本机已有的角色一律跳过 —— 本机那份是这段对话后来攒的,盖回去等于抹掉新记忆。
 * 3. **先验后写**:版本 / 表 / 字段全验完才动数据;任何一处对不上就抛异常、整段事务回滚。
 *
 * 单元格不建对象,一行就是一个字符串数组,值带类型前缀(NULL 与 0、'' 必须能分开):
 * `n` = NULL,`i:` 整数,`f:` 浮点,`s:` 文本,`b:` Base64 二进制。
 */
object MemoryCenterBackup {
  const val SCHEMA = "intersect.memory.db"

  /** 快照格式版本(与 Room 的 user_version / 表结构无直接关系)。 */
  const val VERSION = 3

  /** 能读的快照版本:v1(没有稳定身份列)、v2(有 uid / st / src / chg / hash)、v3(含权重表)。 */
  private val SUPPORTED_VERSIONS = setOf(1, 2, 3)

  private val tables = listOf("micro_summary", "node_summary", "rolling_meta", "memory_weight")

  /** 统计「记忆条数」时算进去的表:权重表是内部统计,不算用户攒下来的记忆。 */
  private val countedTables = listOf("micro_summary", "node_summary", "rolling_meta")

  private val tableLabels = mapOf(
    "micro_summary" to "微总结",
    "node_summary" to "大总结",
    "rolling_meta" to "滚动状态",
    "memory_weight" to "记忆权重",
  )

  private fun label(table: String): String = tableLabels[table] ?: table

  private fun quote(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

  private fun columns(db: SupportSQLiteDatabase, table: String): List<String> =
    db.query("PRAGMA table_info(${quote(table)})").use { c ->
      buildList { while (c.moveToNext()) add(c.getString(1)) }
    }.also { require(it.isNotEmpty()) { "记忆表缺失: $table" } }

  private fun friendIds(db: SupportSQLiteDatabase, table: String): Set<String> {
    val out = HashSet<String>()
    db.query("SELECT friend_id FROM ${quote(table)}").use { c ->
      while (c.moveToNext()) out.add(c.getString(0))
    }
    return out
  }

  // ---------------------------------------------------------------- 导出

  fun snapshot(db: SupportSQLiteDatabase): JSONObject {
    db.beginTransaction()
    try {
      val result = JSONObject()
        .put("schema", SCHEMA)
        .put("version", VERSION)
      for (table in tables) {
        val names = columns(db, table)
        val rows = JSONArray()
        db.query("SELECT * FROM ${quote(table)}").use { c ->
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
    } finally {
      db.endTransaction()
    }
  }

  /** 备份里带的记忆条数(微总结 + 大总结 + 滚动状态;权重表不算记忆)。 */
  fun contentRowCount(snapshot: JSONObject?): Int = snapshot?.let { obj ->
    countedTables.sumOf { table -> obj.optJSONObject(table)?.optJSONArray("rows")?.length() ?: 0 }
  } ?: 0

  private fun encode(c: Cursor, index: Int): String = when (c.getType(index)) {
    Cursor.FIELD_TYPE_NULL -> "n"
    Cursor.FIELD_TYPE_INTEGER -> "i:${c.getLong(index)}"
    Cursor.FIELD_TYPE_FLOAT -> "f:${c.getDouble(index)}"
    Cursor.FIELD_TYPE_STRING -> "s:${c.getString(index)}"
    Cursor.FIELD_TYPE_BLOB -> "b:${Base64.encodeToString(c.getBlob(index), Base64.NO_WRAP)}"
    else -> error("未知记忆字段类型")
  }

  // ---------------------------------------------------------------- 恢复

  /**
   * 把 [snapshot] 写回 [db],返回给用户看的一句话。
   *
   * [snapshot] 为 null = 老备份里没有这一段:什么都不动。
   *
   * **版本兼容**:v1(没五个新列)、v2 与 v3(含权重表)都读。v1 缺的 `uid / st / src / chg / hash` 在写回时
   * 现算后补上(uid 按区间拼、hash = SHA-256 前 16 位、st 一律 `NEW`、chg 一律 `TXT`) ——
   * 旧备份一样能恢复,不会把整段记忆丢掉。快照里没有的表(如旧备份没有权重表)整张跳过。
   *
   * 只认快照里存过的列(按列名对),当前表多出来的列由本方法补值;快照里有当前表不认识的列,
   * 说明备份来自更新的版本 → 抛 [IllegalArgumentException],事务整体回滚,不写半份。
   */
  fun restore(db: SupportSQLiteDatabase, snapshot: JSONObject?, mode: RestoreMode): String {
    if (snapshot == null) return "记忆数据库未包含在备份中,已保留本机数据"
    db.beginTransaction()
    try {
      require(snapshot.optString("schema") == SCHEMA) { "这不是记忆数据库快照" }
      val version = snapshot.optInt("version", 0)
      require(version in SUPPORTED_VERSIONS) { "记忆数据库快照版本不兼容" }
      // 先把各表的字段全验完再动手:字段不对时不该已经写进去半份数据。
      // 老版本快照(v1 / v2)没有新表(如 P2 的权重表):整张表跳过,本机那部分数据保留。
      val plan = tables.mapNotNull { table ->
        val data = snapshot.optJSONObject(table) ?: return@mapNotNull null
        val names = data.getJSONArray("columns")
        val snapshotColumns = (0 until names.length()).map { names.getString(it) }
        val actual = columns(db, table)
        require(snapshotColumns.all { it in actual }) { "记忆表字段不兼容: $table" }
        TablePlan(table, actual, snapshotColumns, data.getJSONArray("rows"))
      }
      if (mode == RestoreMode.Replace) {
        for (item in plan) db.execSQL("DELETE FROM ${quote(item.table)}")
      }
      var inserted = 0
      for (item in plan) {
        val existing = if (mode == RestoreMode.Merge) friendIds(db, item.table) else emptySet()
        val friendIndex = item.snapshotColumns.indexOf("friend_id")
        inserted += insertAll(db, item, friendIndex, existing)
      }
      // 恢复(或合并)之后权重表里可能留着指向已不存在总结的 uid:顺手清掉,别让排序读孤儿权重。
      // 快照里没有权重表也不影响:这里动的只是本机表,不会写回快照。
      db.execSQL(
        "DELETE FROM memory_weight WHERE uid NOT IN (" +
          "SELECT uid FROM micro_summary WHERE st != 'DEL' UNION " +
          "SELECT uid FROM node_summary WHERE st != 'DEL')"
      )
      db.setTransactionSuccessful()
      return if (mode == RestoreMode.Replace) {
        "记忆数据库已恢复 $inserted 条"
      } else {
        "记忆数据库已合并 $inserted 条(本机已有记录的角色已跳过)"
      }
    } finally {
      db.endTransaction()
    }
  }

  /** 一张表的写入计划:当前表列、快照里的列名、行数据。 */
  private data class TablePlan(
    val table: String,
    val actual: List<String>,
    val snapshotColumns: List<String>,
    val rows: JSONArray,
  )

  private fun insertAll(
    db: SupportSQLiteDatabase,
    plan: TablePlan,
    friendIndex: Int,
    existingFriends: Set<String>,
  ): Int {
    val actual = plan.actual
    if (plan.rows.length() == 0) return 0
    val sql = "INSERT INTO ${quote(plan.table)} (${actual.joinToString(",") { quote(it) }}) " +
      "VALUES (${actual.joinToString(",") { "?" }})"
    val stmt = db.compileStatement(sql)
    var inserted = 0
    // 同 uid 只写一次(旧快照里可能有同区间的重复行,而 uid 上有唯一索引)
    val seenUids = HashSet<String>()
    try {
      for (r in 0 until plan.rows.length()) {
        val row = plan.rows.getJSONArray(r)
        require(row.length() == plan.snapshotColumns.size) { "记忆记录字段数不匹配" }
        val cells = HashMap<String, String>(plan.snapshotColumns.size)
        for (i in plan.snapshotColumns.indices) {
          val cell = row.get(i)
          require(cell is String) { "记忆字段编码必须是字符串" }
          cells[plan.snapshotColumns[i]] = cell
        }
        if (friendIndex >= 0 && existingFriends.isNotEmpty()) {
          val friendId = textOfCell(cells["friend_id"])
          if (friendId != null && friendId in existingFriends) continue
        }
        // 墓碑行不恢复:它已经是被删掉的记忆,写回来就变成“凭空复活”
        if (textOfCell(cells["st"]) == MemoryState.DEL) continue
        // 同 uid 只收第一条:旧快照里可能有同区间的重复行,写第二条会撞唯一索引
        val uidCell = overriddenCell(plan.table, "uid", cells)
          ?: fallbackCell(plan.table, "uid", cells)
        if (uidCell != null) {
          val uid = textOfCell(uidCell).orEmpty()
          if (uid.isNotEmpty() && !seenUids.add(uid)) continue
        }
        stmt.clearBindings()
        for (i in actual.indices) {
          val column = actual[i]
          val cell = overriddenCell(plan.table, column, cells) ?: fallbackCell(plan.table, column, cells)
            ?: throw IllegalArgumentException("记忆表字段不兼容: ${plan.table}($column)")
          bind(stmt, i + 1, cell)
        }
        stmt.executeInsert()
        inserted++
      }
      return inserted
    } finally {
      stmt.close()
    }
  }

  /**
   * 写回时**强制改写**的列(不看快照里存了什么)。
   *
   * 恢复就是把库换回一份旧状态,与向量索引肯定对不上 —— 所以两张总结表的状态一律置
   * `NEW` / `TXT`,让回填重新对一遍。uid 与 hash 优先用快照里的(有就沿用),
   * uid 为空时返回 null 交给 [fallbackCell] 现拼。
   */
  private fun overriddenCell(table: String, column: String, cells: Map<String, String>): String? {
    if (table == "rolling_meta") return cells[column]
    return when (column) {
      "st" -> cellOf(MemoryState.NEW)
      "chg" -> cellOf(MemoryState.CHG_TEXT)
      "uid" -> cells[column]?.takeIf { textOfCell(it).orEmpty().isNotBlank() }
      "hash" -> cells[column]?.takeIf { textOfCell(it).orEmpty().isNotBlank() }
      else -> cells[column]
    }
  }

  /** 快照里没有这一列(v1 → v2)时的默认值。算不出来就返回 null(上层报字段不兼容)。 */
  private fun fallbackCell(table: String, column: String, cells: Map<String, String>): String? {
    if (table == "rolling_meta") return null
    val kind = if (table == "micro_summary") MemoryIds.PREFIX_MICRO else MemoryIds.PREFIX_NODE
    return when (column) {
      "uid" -> {
        val friendId = textOfCell(cells["friend_id"]) ?: return null
        val from = intOfCell(cells["from_round"]) ?: return null
        val to = intOfCell(cells["to_round"]) ?: return null
        cellOf("$kind|$friendId|$from-$to")
      }
      "hash" -> {
        val text = textOfCell(cells["text"]) ?: return null
        cellOf(MemoryIds.fingerprint(text))
      }
      "st" -> cellOf(MemoryState.NEW)
      "src" -> cellOf(if (table == "micro_summary") MemoryState.SRC_MICRO else MemoryState.SRC_NODE)
      "chg" -> cellOf(MemoryState.CHG_TEXT)
      else -> null
    }
  }

  /** 其余列在 v1 / v2 里完全一致,不提供默认值(缺了就该报不兼容)。 */
  private fun cellOf(value: String): String = "s:$value"

  private fun textOfCell(cell: String?): String? {
    if (cell == null || cell.length < 2 || cell[1] != ':') return null
    return if (cell[0] == 's') cell.substring(2) else null
  }

  private fun intOfCell(cell: String?): Int? {
    val text = textOfCell(cell) ?: return null
    return text.toIntOrNull()
  }

  private fun bind(stmt: androidx.sqlite.db.SupportSQLiteStatement, index: Int, cell: String) {
    if (cell == "n") {
      stmt.bindNull(index)
      return
    }
    require(cell.length >= 2 && cell[1] == ':') { "记忆字段编码无效" }
    val value = cell.substring(2)
    when (cell[0]) {
      'i' -> {
        require(Regex("-?(0|[1-9][0-9]*)").matches(value)) { "记忆整数字段无效" }
        stmt.bindLong(index, value.toLong())
      }
      'f' -> {
        require(Regex("-?(?:[0-9]+\\.[0-9]+)(?:[Ee][+-]?[0-9]+)?").matches(value)) { "记忆浮点字段无效" }
        val number = value.toDouble()
        require(number.isFinite()) { "记忆浮点字段无效" }
        stmt.bindDouble(index, number)
      }
      's' -> stmt.bindString(index, value)
      'b' -> {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(Base64.encodeToString(bytes, Base64.NO_WRAP) == value) { "记忆二进制字段无效" }
        stmt.bindBlob(index, bytes)
      }
      else -> throw IllegalArgumentException("未知记忆字段类型")
    }
  }

  /** 表结构的中文说明(报错与状态行用)。 */
  fun tableLabel(table: String): String = label(table)
}
