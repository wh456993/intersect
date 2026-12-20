package com.reimei.intersect.data.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * memory.db 的读写入口。全部是 suspend:调用方一律在 IO 上跑(Room 自己切线程),
 * 主线程拿不到阻塞句柄,发消息那条高频路径不会被数据库顿住。
 *
 * P1-2 —— **墓碑纪律**:所有「读给用户 / 读给模型」的查询一律带 `st != 'DEL'`。
 * 删消息 / 回滚 / 清洗脏大总结都不再当场物理删行,而是把 `st` 标成 `'DEL'`(墓碑),
 * 等后台索引回填把陈旧向量清掉之后,再由 [purgeDeletedMicro] / [purgeDeletedNode] 统一物理删
 * (见 [SearchIndexer.backfill])。删角色([deleteMicro] / [deleteNode])才是真删 ——
 * 那个角色的东西整体不要了,没有什么需要对账。
 */
@Dao
interface MemoryDao {

  // —— 微总结 ——

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertMicro(row: MicroSummaryEntity): Long

  /** 最近 N 条微总结(新的在前)。状态快照里取 3 条,流水线判断「够不够 3 条」也用它。 */
  @Query(
    "SELECT * FROM micro_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "ORDER BY to_round DESC, id DESC LIMIT :limit"
  )
  suspend fun recentMicro(friendId: String, limit: Int): List<MicroSummaryEntity>

  /** 全部微总结(旧的在前),给记忆库页/调试用。墓碑不出现。 */
  @Query(
    "SELECT * FROM micro_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "ORDER BY from_round ASC, id ASC"
  )
  suspend fun allMicro(friendId: String): List<MicroSummaryEntity>

  /**
   * 还没并进大总结的微总结(旧的在前,最多 [limit] 条)。
   *
   * [nodedToRound] 是已并进大总结的水位(最新大总结的 to_round):只取水位之后的,
   * 所以每 3 条微总结只会被压缩一次,不会每次都在滑动窗口里重复压同几段。
   */
  @Query(
    "SELECT * FROM micro_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "AND from_round > :nodedToRound ORDER BY from_round ASC, id ASC LIMIT :limit"
  )
  suspend fun pendingMicro(friendId: String, nodedToRound: Int, limit: Int): List<MicroSummaryEntity>

  @Query("SELECT COUNT(*) FROM micro_summary WHERE friend_id = :friendId AND st != 'DEL'")
  suspend fun microCount(friendId: String): Int

  /** 这个角色的全部微总结(**含墓碑**):修复/重建做新旧比对时要用,墓碑也得算「旧行」。 */
  @Query("SELECT * FROM micro_summary WHERE friend_id = :friendId ORDER BY from_round ASC, id ASC")
  suspend fun allMicroWithTombstones(friendId: String): List<MicroSummaryEntity>

  /**
   * 删消息 / 回滚之后,把覆盖范围超出当前轮数的微总结**立墓碑**(不物理删)。
   *
   * 不物理删的理由见类注释:向量索引里那条还在,得等回填一起清。
   */
  @Query(
    "UPDATE micro_summary SET st = 'DEL', chg = '' " +
      "WHERE friend_id = :friendId AND to_round > :rounds AND st != 'DEL'"
  )
  suspend fun markMicroBeyond(friendId: String, rounds: Int)

  /** 按 uid 重写同区间那条微总结(修复 / 重建用):区间没变,只是内容与状态变了。 */
  @Query(
    "UPDATE micro_summary SET text = :text, score = :score, created_at = :createdAt, " +
      "hash = :hash, st = :st, chg = :chg, src = :src WHERE uid = :uid"
  )
  suspend fun updateMicroByUid(
    uid: String,
    text: String,
    score: Int,
    createdAt: Long,
    hash: String,
    st: String,
    chg: String,
    src: String,
  )

  @Query("UPDATE micro_summary SET st = :st, chg = :chg WHERE uid = :uid")
  suspend fun setMicroState(uid: String, st: String, chg: String)

  @Query("UPDATE micro_summary SET st = 'DEL', chg = '' WHERE uid = :uid")
  suspend fun markMicroDeleted(uid: String)

  @Query("UPDATE micro_summary SET hash = :hash WHERE uid = :uid")
  suspend fun setMicroHash(uid: String, hash: String)

  /** 跨角色的全部有效微总结:后台索引回填收语料用。 */
  @Query("SELECT * FROM micro_summary WHERE st != 'DEL'")
  suspend fun activeMicroAll(): List<MicroSummaryEntity>

  /** 还没补正文指纹的行(迁移后的首次启动要用)。 */
  @Query("SELECT * FROM micro_summary WHERE hash = ''")
  suspend fun microsMissingHash(): List<MicroSummaryEntity>

  /** 迁移后的一次性回填:把所有行的状态统一置 `NEW`(让索引管线重新对一遍)。 */
  @Query("UPDATE micro_summary SET st = 'NEW', chg = ''")
  suspend fun resetAllMicroState()

  /** 索引回填收尾:墓碑行物理删掉(此时向量表里对应的行已经清过)。 */
  @Query("DELETE FROM micro_summary WHERE st = 'DEL'")
  suspend fun purgeDeletedMicro(): Int

  /**
   * 索引回写:一条微总结已经被 vectors 收录(或确认已对齐)→ 置 `ACT`。
   *
   * 条件带上 `hash = :hash`:索引期间正文又被改过的行不会被错标成已对齐;
   * 已立墓碑的行也不动。返回受影响行数(0 = 没改,1 = 改成了 ACT)。
   */
  @Query(
    "UPDATE micro_summary SET st = 'ACT', chg = '' " +
      "WHERE uid = :uid AND hash = :hash AND st != 'DEL'"
  )
  suspend fun markMicroIndexed(uid: String, hash: String): Int

  // —— 大总结 ——

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertNode(row: NodeSummaryEntity): Long

  /** 最新 1 条大总结(状态快照只用这一条)。 */
  @Query(
    "SELECT * FROM node_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "ORDER BY to_round DESC, id DESC LIMIT 1"
  )
  suspend fun latestNode(friendId: String): NodeSummaryEntity?

  /** 这个轮次区间是否已经有可用的大总结了(3 条微总结只该压出一条,重复触发时据此跳过)。 */
  @Query(
    "SELECT COUNT(*) FROM node_summary " +
      "WHERE friend_id = :friendId AND from_round = :fromRound AND to_round = :toRound " +
      "AND st != 'DEL'"
  )
  suspend fun nodeCount(friendId: String, fromRound: Int, toRound: Int): Int

  /** 与 [markMicroBeyond] 同理:回滚之后超出现有轮数的大总结立墓碑。 */
  @Query(
    "UPDATE node_summary SET st = 'DEL', chg = '' " +
      "WHERE friend_id = :friendId AND to_round > :rounds AND st != 'DEL'"
  )
  suspend fun markNodeBeyond(friendId: String, rounds: Int)

  /** 这个角色的全部大总结(旧的在前,不含墓碑),给「清洗脏大总结」扫描用。 */
  @Query(
    "SELECT * FROM node_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "ORDER BY from_round ASC, id ASC"
  )
  suspend fun allNode(friendId: String): List<NodeSummaryEntity>

  /** 全部大总结(**含墓碑**):修复 / 重建做新旧比对时用。 */
  @Query("SELECT * FROM node_summary WHERE friend_id = :friendId ORDER BY from_round ASC, id ASC")
  suspend fun allNodeWithTombstones(friendId: String): List<NodeSummaryEntity>

  /** 就地重写一条大总结的正文:轮次区间与生成时间都保持原样(它描述的还是那一段剧情)。 */
  @Query(
    "UPDATE node_summary SET text = :text, hash = :hash, st = :st, chg = :chg WHERE id = :id"
  )
  suspend fun updateNodeText(id: Long, text: String, hash: String, st: String, chg: String)

  /** 按 uid 重写同区间那条大总结(修复 / 重建用)。 */
  @Query(
    "UPDATE node_summary SET text = :text, created_at = :createdAt, hash = :hash, " +
      "st = :st, chg = :chg, src = :src WHERE uid = :uid"
  )
  suspend fun updateNodeByUid(
    uid: String,
    text: String,
    createdAt: Long,
    hash: String,
    st: String,
    chg: String,
    src: String,
  )

  @Query("UPDATE node_summary SET st = :st, chg = :chg WHERE uid = :uid")
  suspend fun setNodeState(uid: String, st: String, chg: String)

  /** 清洗后仍不可用的那一行不再物理删,立墓碑(等索引回填收尾时一起清)。 */
  @Query("UPDATE node_summary SET st = 'DEL', chg = '' WHERE uid = :uid")
  suspend fun markNodeDeleted(uid: String)

  @Query("UPDATE node_summary SET hash = :hash WHERE uid = :uid")
  suspend fun setNodeHash(uid: String, hash: String)

  /** 跨角色的全部有效大总结:后台索引回填收语料用。 */
  @Query("SELECT * FROM node_summary WHERE st != 'DEL'")
  suspend fun activeNodeAll(): List<NodeSummaryEntity>

  @Query("SELECT * FROM node_summary WHERE hash = ''")
  suspend fun nodesMissingHash(): List<NodeSummaryEntity>

  @Query("UPDATE node_summary SET st = 'NEW', chg = ''")
  suspend fun resetAllNodeState()

  @Query("DELETE FROM node_summary WHERE st = 'DEL'")
  suspend fun purgeDeletedNode(): Int

  /** 同 [markMicroIndexed],大总结版。 */
  @Query(
    "UPDATE node_summary SET st = 'ACT', chg = '' " +
      "WHERE uid = :uid AND hash = :hash AND st != 'DEL'"
  )
  suspend fun markNodeIndexed(uid: String, hash: String): Int

  // —— 权重表(P2:动态记忆召回的命中统计) ——

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertWeight(row: MemoryWeightEntity)

  /** 这个角色全部权重行(动态召回读它当排序输入;量级 = 总结条数,一次读完)。 */
  @Query("SELECT * FROM memory_weight WHERE friend_id = :friendId")
  suspend fun weightsOf(friendId: String): List<MemoryWeightEntity>

  @Query("DELETE FROM memory_weight WHERE friend_id = :friendId")
  suspend fun deleteWeights(friendId: String)

  /**
   * 清掉这个角色**已经失效**的权重行:uid 不再对应任何有效(非墓碑)总结。
   *
   * 在 trimBeyond(回滚立墓碑)、replaceAll(修复换血)、restore(整表写回)之后调用 ——
   * 权重绑在稳定 uid 上,uid 还在的(同区间内容变了)权重继续有效,只有 uid 消失的才清。
   */
  @Query(
    "DELETE FROM memory_weight WHERE friend_id = :friendId AND uid NOT IN (" +
      "SELECT uid FROM micro_summary WHERE friend_id = :friendId AND st != 'DEL' " +
      "UNION SELECT uid FROM node_summary WHERE friend_id = :friendId AND st != 'DEL')"
  )
  suspend fun pruneWeights(friendId: String): Int

  // —— 滚动状态 ——

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertRollingMeta(row: RollingMetaEntity)

  @Query("SELECT * FROM rolling_meta WHERE friend_id = :friendId")
  suspend fun rollingMeta(friendId: String): RollingMetaEntity?

  // —— 清理(删角色:整体物理删) ——

  @Query("DELETE FROM micro_summary WHERE friend_id = :friendId")
  suspend fun deleteMicro(friendId: String)

  @Query("DELETE FROM node_summary WHERE friend_id = :friendId")
  suspend fun deleteNode(friendId: String)

  @Query("DELETE FROM rolling_meta WHERE friend_id = :friendId")
  suspend fun deleteRollingMeta(friendId: String)
}
