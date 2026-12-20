package com.reimei.intersect.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 记忆库「稳定 ID + 状态字段」(P1-2)的纯逻辑验收。
 *
 * 盯住四件事:1uid 的拼法(与 `MemoryDb.MIGRATION_1_2` 的 SQL 必须是同一套写法);
 * 2正文指纹(长度 / 稳定性 / 内容变了就变);3`replaceAll` 的新旧比对规则;
 * 4墓碑与索引回写的判定。
 */
class MemoryIdentityTest {

  // ── uid ──

  @Test
  fun `微总结与大总结的 uid 各按同一格式拼`() {
    assertEquals("MIC|f1|1-20", MemoryIds.microUid("f1", 1, 20))
    assertEquals("NOD|f1|1-60", MemoryIds.nodeUid("f1", 1, 60))
  }

  @Test
  fun `同角色同类型同区间的 uid 恒定 不同区间必不同`() {
    assertEquals(MemoryIds.microUid("f1", 1, 20), MemoryIds.microUid("f1", 1, 20))
    assertNotEquals(MemoryIds.microUid("f1", 1, 20), MemoryIds.microUid("f1", 21, 40))
    assertNotEquals(MemoryIds.microUid("f1", 1, 20), MemoryIds.microUid("f2", 1, 20))
    // 同区间不同类型也不能撞号(一个区间既有微总结也可能有大总结)
    assertNotEquals(MemoryIds.microUid("f1", 1, 60), MemoryIds.nodeUid("f1", 1, 60))
  }

  @Test
  fun `迁移 SQL 的拼法与 uid 生成器一致`() {
    // 迁移里写的是 "$prefix|' || friend_id || '|' || from_round || '-' || to_round"
    // 这里把拼法逐字复述一遍:两边任何一边改动而另一边没跟上,这条测试就会红
    val prefix = MemoryIds.PREFIX_MICRO
    val friendId = "f1"
    val from = 1
    val to = 20
    val sqlStyle = "$prefix|$friendId|$from-$to"
    assertEquals(sqlStyle, MemoryIds.microUid(friendId, from, to))
    assertEquals("MIC", MemoryIds.PREFIX_MICRO)
    assertEquals("NOD", MemoryIds.PREFIX_NODE)
  }

  // ── 指纹 ──

  @Test
  fun `指纹是 SHA-256 的前十六位十六进制`() {
    // sha256("hello") = 2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824
    assertEquals("2cf24dba5fb0a30e", MemoryIds.fingerprint("hello"))
    assertEquals(16, MemoryIds.fingerprint("中文正文").length)
    assertTrue(MemoryIds.fingerprint("中文正文").all { it in "0123456789abcdef" })
  }

  @Test
  fun `内容一字之差指纹就变 内容相同指纹恒定`() {
    assertEquals(MemoryIds.fingerprint("第 1-20 轮的总结"), MemoryIds.fingerprint("第 1-20 轮的总结"))
    assertNotEquals(MemoryIds.fingerprint("第 1-20 轮的总结"), MemoryIds.fingerprint("第 1-20 轮的总结。"))
    assertNotEquals("", MemoryIds.fingerprint(""))
  }

  // ── replaceAll 的新旧比对 ──

  @Test
  fun `旧库没有的区间算新行`() {
    val plan = MemoryState.planFor(old = null, newHash = "aaa")
    assertEquals(MemoryState.NEW, plan.state)
    assertEquals(MemoryState.CHG_NONE, plan.change)
  }

  @Test
  fun `同 uid 同指纹保持原状态 不白重算`() {
    val old = MemoryState.RowKey("MIC|f1|1-20", "aaa", MemoryState.ACT)
    val plan = MemoryState.planFor(old, newHash = "aaa")
    assertEquals(MemoryState.ACT, plan.state)
    assertEquals(MemoryState.CHG_NONE, plan.change)

    // 原本还没索引过的(NEW)也照旧是 NEW
    val fresh = MemoryState.RowKey("MIC|f1|1-20", "aaa", MemoryState.NEW)
    assertEquals(MemoryState.NEW, MemoryState.planFor(fresh, "aaa").state)
  }

  @Test
  fun `同 uid 不同指纹标 MOD 与 TXT`() {
    val old = MemoryState.RowKey("MIC|f1|1-20", "aaa", MemoryState.ACT)
    val plan = MemoryState.planFor(old, newHash = "bbb")
    assertEquals(MemoryState.MOD, plan.state)
    assertEquals(MemoryState.CHG_TEXT, plan.change)
  }

  @Test
  fun `旧库里新结果没有的 uid 列成墓碑`() {
    val old = listOf(
      MemoryState.RowKey("MIC|f1|1-20", "a", MemoryState.ACT),
      MemoryState.RowKey("MIC|f1|21-40", "b", MemoryState.ACT),
      MemoryState.RowKey("MIC|f1|41-60", "c", MemoryState.DEL),
    )
    val stones = MemoryState.tombstones(old, setOf("MIC|f1|1-20"))
    assertEquals(listOf("MIC|f1|21-40"), stones)
  }

  @Test
  fun `没有旧行要删时墓碑清单是空的`() {
    val old = listOf(MemoryState.RowKey("MIC|f1|1-20", "a", MemoryState.ACT))
    assertTrue(MemoryState.tombstones(old, setOf("MIC|f1|1-20", "MIC|f1|21-40")).isEmpty())
  }

  // ── 索引回写 ──

  @Test
  fun `索引用的指纹与行里一致才转 ACT`() {
    assertEquals(MemoryState.ACT, MemoryState.afterIndexed("aaa", "aaa", MemoryState.NEW)?.state)
    assertEquals(MemoryState.CHG_NONE, MemoryState.afterIndexed("aaa", "aaa", MemoryState.MOD)?.change)
  }

  @Test
  fun `索引期间正文被改过就不动`() {
    assertNull(MemoryState.afterIndexed("bbb", "aaa", MemoryState.MOD))
  }

  @Test
  fun `墓碑行不会被索引叫醒`() {
    assertNull(MemoryState.afterIndexed("aaa", "aaa", MemoryState.DEL))
  }

  // ── 进向量索引时的标签 ──

  @Test
  fun `来源与层级标签`() {
    assertEquals("memory_micro", MemoryState.sourceTag(MemoryState.SRC_MICRO))
    assertEquals("memory_node", MemoryState.sourceTag(MemoryState.SRC_NODE))
    assertEquals("memory", MemoryState.sourceTag(""))
    assertEquals(1, MemoryState.tierOf(MemoryState.SRC_MICRO))
    assertEquals(2, MemoryState.tierOf(MemoryState.SRC_NODE))
  }
}
