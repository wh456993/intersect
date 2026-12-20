package com.reimei.intersect.data.memory

import java.security.MessageDigest

/**
 * 记忆库的**稳定 ID**(P1-2)。
 *
 * 为什么需要它:以前 `micro_summary` / `node_summary` 只有自增主键(id)。修复 / 重建是
 * 「整表删掉再写一遍」,自增 id 每次都换号 —— 于是「同一段剧情的同一条总结」在向量索引里
 * 变成一条全新的行,旧行只能靠「快照里没有就删」清掉,权重、外部引用也跟着断链。
 *
 * 稳定 uid 把身份固定在**语义区间**上:同角色 + 同类型 + 同轮次区间 = 同一个 uid。
 * 修复一遍之后区间没变 → uid 不变,只是内容(与 hash)变了,由状态字段标出来。
 *
 * 格式(定死,单测钉住,迁移 SQL 也是按它拼的,改这里必须同步改 `MemoryDb` 的迁移):
 * - 微总结:`MIC|<friendId>|<fromRound>-<toRound>`
 * - 大总结:`NOD|<friendId>|<fromRound>-<toRound>`
 */
object MemoryIds {

  /** 微总结的 uid 前缀。 */
  const val PREFIX_MICRO = "MIC"

  /** 大总结的 uid 前缀。 */
  const val PREFIX_NODE = "NOD"

  /** 微总结的 uid。 */
  fun microUid(friendId: String, fromRound: Int, toRound: Int): String =
    "$PREFIX_MICRO|$friendId|$fromRound-$toRound"

  /** 大总结的 uid。 */
  fun nodeUid(friendId: String, fromRound: Int, toRound: Int): String =
    "$PREFIX_NODE|$friendId|$fromRound-$toRound"

  /**
   * 正文指纹:UTF-8 的 SHA-256,取前 16 位十六进制(小写)。
   *
   * 只用来判「内容变了没有」,不做安全用途;16 位十六进制(64 bit)对同一角色的几千条
   * 总结来说碰撞概率可以忽略,而短一点更省库里的空间、也更好读日志。
   */
  fun fingerprint(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val out = StringBuilder(16)
    for (i in 0 until 8) {
      val byte = digest[i].toInt() and 0xFF
      out.append(HEX[byte ushr 4]).append(HEX[byte and 0x0F])
    }
    return out.toString()
  }

  private const val HEX = "0123456789abcdef"
}

/**
 * 记忆行的**状态字段**与流转规则(纯 Kotlin,不碰数据库 —— JVM 单测直接钉住)。
 *
 * 五个列的意思(两张总结表各一份):
 * - `uid`:见 [MemoryIds];
 * - `st`:生命周期状态 `NEW`(新写/待索引)→ `ACT`(已被向量索引收录)→ `MOD`(内容变了,待重算)
 *   → 或者 `DEL`(**墓碑**,不再注入、不再索引,等下一次回填收尾时物理删掉);
 * - `src`:来源类型 `MIC` / `NOD`(进索引时映射成 `source=memory_micro` / `memory_node`);
 * - `chg`:最近一次改动的原因 `TXT`(正文变了)/ `SCR`(评分变了)/ `RND`(轮次区间变了,预留)/ 空;
 * - `hash`:正文指纹,判「内容变了没有」。
 *
 * 为什么删行只立墓碑、不当场物理删:**向量索引里那条还在**(后台回填是充电 + 息屏才跑)。
 * 当场删库的话,索引与库就对不上,而且下一次 `backfill` 还能靠墓碑知道「这条该清掉了」;
 * 等回填把陈旧向量清掉之后再统一物理删除,两边才真正对齐。
 */
object MemoryState {

  /** 新写入 / 从备份恢复 / 迁移回填后,等索引管线对一遍。 */
  const val NEW = "NEW"

  /** 已进向量索引,且内容与索引一致。 */
  const val ACT = "ACT"

  /** 内容变了(或上次索引没成功),待重算。 */
  const val MOD = "MOD"

  /** 墓碑:逻辑删除,等回填收尾时物理删。 */
  const val DEL = "DEL"

  /** 没有改动原因。 */
  const val CHG_NONE = ""

  /** 改动原因是正文变了。 */
  const val CHG_TEXT = "TXT"

  /** 改动原因是评分变了(微总结独有)。 */
  const val CHG_SCORE = "SCR"

  /** 改动原因是轮次区间变了(预留:区间正常由 uid 管,改区间 = 换 uid)。 */
  const val CHG_ROUND = "RND"

  /** 微总结的来源标记。 */
  const val SRC_MICRO = "MIC"

  /** 大总结的来源标记。 */
  const val SRC_NODE = "NOD"

  /** 一条已存在的行在比对时只需要这三样(外加改动原因,照原样保留)。 */
  data class RowKey(val uid: String, val hash: String, val state: String, val change: String = CHG_NONE)

  /** 一行的新状态。 */
  data class Plan(val state: String, val change: String)

  /**
   * `replaceAll`(记忆修复 / 重建)的单行判定:
   * - 新 uid(旧库里没有这段区间的总结)→ `NEW`;
   * - 同 uid 同 hash(内容一字没变)→ **保持原状态原样不动**(不白重算向量);
   * - 同 uid 不同 hash(同区间内容变了)→ `MOD` + `TXT`。
   */
  fun planFor(old: RowKey?, newHash: String): Plan = when {
    old == null -> Plan(NEW, CHG_NONE)
    old.hash == newHash -> Plan(old.state, old.change)
    else -> Plan(MOD, CHG_TEXT)
  }

  /**
   * `replaceAll` 的墓碑判定:旧库里这些 uid 在新结果里已经不存在了 → 标 `DEL`(不物理删)。
   *
   * 已经是 `DEL` 的行不重复列出来(免得每一轮都白写一遍同样的值)。
   */
  fun tombstones(old: List<RowKey>, incomingUids: Set<String>): List<String> =
    old.filter { it.uid !in incomingUids && it.state != DEL }.map { it.uid }

  /**
   * 索引回写(后台回填把一条记忆写/确认进 vectors 之后):
   * - 索引时用的 hash 与行里现在的 hash 一致 → 置 `ACT` 并清掉改动原因;
   * - 不一致(索引期间正文又被改了)→ **不动**,留给下一趟回填;
   * - 行已经立了墓碑(`DEL`)→ 也不动,别把删掉的记忆又叫醒。
   */
  fun afterIndexed(rowHash: String, indexedHash: String, currentState: String): Plan? = when {
    currentState == DEL -> null
    rowHash != indexedHash -> null
    else -> Plan(ACT, CHG_NONE)
  }

  /** 进向量索引时的 `source` 标签值(微总结 / 大总结 / 旧即时记忆)。 */
  fun sourceTag(src: String): String = when (src) {
    SRC_MICRO -> SOURCE_MICRO
    SRC_NODE -> SOURCE_NODE
    else -> "memory"
  }

  /** 进向量索引时的层级先验:微总结 1,大总结 2(旧即时记忆 1)。 */
  fun tierOf(src: String): Int = if (src == SRC_NODE) 2 else 1

  const val SOURCE_MICRO = "memory_micro"
  const val SOURCE_NODE = "memory_node"
}
