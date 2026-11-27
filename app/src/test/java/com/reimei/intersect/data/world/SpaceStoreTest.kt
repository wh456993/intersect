package com.reimei.intersect.data.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空间拓扑持久化的往返验收 —— [SpaceStore] 的编解码用纯 Kotlin 的 MiniJson,
 * 所以这些断言真的能在 JVM 单测里跑(用 `org.json` 的话一行都测不到)。
 */
class SpaceStoreTest {

  private val sample = listOf(
    Space("space_1", "废弃医院", followers = 2, description = "走廊尽头有积水"),
    Space("space_2", "屋顶", followers = 0),
  )

  @Test
  fun `清单编解码往返后完全相等`() {
    assertEquals(sample, SpaceStore.decode(SpaceStore.encode(sample)))
  }

  @Test
  fun `空清单往返仍是空清单`() {
    assertEquals(emptyList<Space>(), SpaceStore.decode(SpaceStore.encode(emptyList())))
    assertEquals(emptyList<Space>(), SpaceStore.decode(null))
    assertEquals(emptyList<Space>(), SpaceStore.decode("   "))
  }

  @Test
  fun `id 重复的条目只留第一条`() {
    // 界面拿 id 当 LazyColumn 的 key,重复 key 会直接抛异常
    val raw = """[{"id":"s1","name":"屋顶"},{"id":"s1","name":"地下室"}]"""
    val spaces = SpaceStore.decode(raw)
    assertEquals(1, spaces.size)
    assertEquals("屋顶", spaces.first().name)
  }

  @Test
  fun `坏文本降级成空清单而不是抛异常`() {
    assertEquals(emptyList<Space>(), SpaceStore.decode("不是 JSON"))
    assertEquals(emptyList<Space>(), SpaceStore.decode("{\"a\":1}"))
    // 顶层是对象而不是数组
    assertEquals(emptyList<Space>(), SpaceStore.decode("{\"id\":\"s1\",\"name\":\"屋顶\"}"))
  }

  @Test
  fun `缺 id 或空名字的条目被跳过`() {
    val raw = """
      [{"id":"","name":"屋顶"},
       {"id":"space_1","name":"   "},
       {"id":"space_2","name":"废弃医院","followers":1}]
    """.trimIndent()
    val spaces = SpaceStore.decode(raw)
    assertEquals(1, spaces.size)
    assertEquals("space_2", spaces.first().id)
    // 名字两侧的空白被去掉
    assertEquals("废弃医院", spaces.first().name)
  }

  @Test
  fun `随行人数负数被夹到零、缺字段按零处理`() {
    val raw = """[{"id":"s1","name":"屋顶","followers":-3},{"id":"s2","name":"地下室"}]"""
    val spaces = SpaceStore.decode(raw)
    assertEquals(listOf(0, 0), spaces.map { it.followers })
  }

  @Test
  fun `引号换行等字符能原样往返`() {
    val tricky = listOf(Space("s1", "医务室 \"B\"", followers = 1, description = "第一行\n第二行\t带制表符"))
    assertEquals(tricky, SpaceStore.decode(SpaceStore.encode(tricky)))
  }

  @Test
  fun `拓扑顺序按登记顺序保留`() {
    val names = listOf("废弃医院", "屋顶", "地下室", "走廊")
    val spaces = names.mapIndexed { index, name -> Space("s$index", name) }
    assertEquals(names, SpaceStore.decode(SpaceStore.encode(spaces)).map { it.name })
  }

  @Test
  fun `当前地点在仓库里没有位置`() {
    // 当前地点只存在 WorldState 里:拓扑序列化不该带上「谁当前」这类字段
    val encoded = SpaceStore.encode(sample)
    assertTrue(!encoded.contains("current"))
    assertTrue(encoded.contains("废弃医院"))
  }
}
