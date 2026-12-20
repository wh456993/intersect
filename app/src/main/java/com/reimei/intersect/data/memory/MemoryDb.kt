package com.reimei.intersect.data.memory

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 轻量记忆库:micro_summary / node_summary / rolling_meta / memory_weight 四张表,库文件 memory.db。
 *
 * **schema 版本 3**(P2):新增 `memory_weight` 权重表(见 [MemoryWeightEntity] 与 [MIGRATION_2_3])。
 *
 * **schema 版本 2**(P1-2):两张总结表各加了五个「稳定身份 + 状态」列
 * (`uid` / `st` / `src` / `chg` / `hash`,语义见 [MemoryIdentity.kt] 的 [MemoryIds] 与 [MemoryState])。
 *
 * 以前这里是 `fallbackToDestructiveMigration()` —— 用户一升级,记忆全没。现在换成手写迁移
 * [MIGRATION_1_2]:加列 → 按区间去重 → 用 SQL 补 uid → 建 uid 唯一索引。
 * **旧数据一行不丢**,只把重复的区间行收敛成一条(留 id 最大的那条,也就是最后写进去的)。
 *
 * 正文指纹(`hash`)的补算要 SHA-256,SQL 里做不了,所以放在 Kotlin 侧做一次
 * ([MemoryIdBackfill]):迁移完成后的首次启动把 hash 补上,并把所有行的 `st` 统一置 `NEW` ——
 * 等于让索引管线把旧数据重新对一遍。
 *
 * 与向量库([com.reimei.intersect.search.VectorDb])的区别:那边仍允许破坏重建,
 * 因为向量随时能从原文重算;记忆是用户攒下来的东西,不能随手清空。
 */
@Database(
  entities = [MicroSummaryEntity::class, NodeSummaryEntity::class, RollingMetaEntity::class, MemoryWeightEntity::class],
  version = 3,
  exportSchema = false,
)
abstract class MemoryDb : RoomDatabase() {

  abstract fun memory(): MemoryDao

  companion object {
    private const val DB_NAME = "memory.db"

    /** v1→v2:两张总结表加稳定身份与状态列,并按区间去重后建 uid 唯一索引。 */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        addStableColumns(db, "micro_summary", MemoryIds.PREFIX_MICRO, MemoryState.SRC_MICRO)
        addStableColumns(db, "node_summary", MemoryIds.PREFIX_NODE, MemoryState.SRC_NODE)
      }
    }

    /**
     * v2→v3(P2):新增权重表 `memory_weight`(主键 uid,按 friend_id 建索引)。
     *
     * 建表 SQL 必须与 Room 由 [MemoryWeightEntity] 生成的完全一致(列顺序、类型、NOT NULL、
     * 主键与索引名),否则升级后首次打开会校验失败。表是**空表新建**,不动旧数据。
     */
    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "CREATE TABLE IF NOT EXISTS `memory_weight` (" +
            "`uid` TEXT NOT NULL, `friend_id` TEXT NOT NULL, `hits` INTEGER NOT NULL, " +
            "`weight` REAL NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`uid`))"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_memory_weight_friend_id` ON `memory_weight` (`friend_id`)"
        )
      }
    }

    /**
     * 给一张总结表补上五个新列,并回填 uid。
     *
     * 顺序不能乱:**先去重再建唯一索引**,否则旧库里同一个区间的重复行会让建索引直接失败。
     * uid 的拼法与 [MemoryIds.microUid] / [MemoryIds.nodeUid] 一致(`PREFIX|friendId|from-to`),
     * 两边必须保持同步 —— 单测里有一致性断言。
     */
    private fun addStableColumns(
      db: SupportSQLiteDatabase,
      table: String,
      prefix: String,
      src: String,
    ) {
      db.execSQL("ALTER TABLE $table ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE $table ADD COLUMN st TEXT NOT NULL DEFAULT '${MemoryState.NEW}'")
      db.execSQL("ALTER TABLE $table ADD COLUMN src TEXT NOT NULL DEFAULT '$src'")
      db.execSQL("ALTER TABLE $table ADD COLUMN chg TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE $table ADD COLUMN hash TEXT NOT NULL DEFAULT ''")
      db.execSQL(
        "DELETE FROM $table WHERE id NOT IN " +
          "(SELECT MAX(id) FROM $table GROUP BY friend_id, from_round, to_round)"
      )
      db.execSQL(
        "UPDATE $table SET uid = '$prefix|' || friend_id || '|' || " +
          "from_round || '-' || to_round"
      )
      db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_${table}_uid ON $table (uid)")
    }

    @Volatile
    private var instance: MemoryDb? = null

    fun getInstance(context: Context): MemoryDb =
      instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          MemoryDb::class.java,
          DB_NAME,
        )
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
          .build()
          .also { instance = it }
      }
  }
}
