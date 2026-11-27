package com.reimei.intersect.data.world

import com.reimei.intersect.data.Item
import com.reimei.intersect.data.clock.TimeFormatter
import com.reimei.intersect.data.clock.TimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模块 2.1–2.4 验收 —— 钉住四件事:
 *
 * 1. [SemanticMapper] 的边界(需求给的两个例子:`hp=20` 是濒死、`hunger=90` 是极度饥饿);
 * 2. [ContextInjector] 拼出来的注入文本**绝不含阿拉伯数字**;
 * 3. [ItemManager] / [SpaceManager] 的三个能力各自的行为;
 * 4. [PreModelEngine] 的解析与降级(坏 JSON 不崩)。
 */
class WorldModuleTest {

  private fun timeState() = TimeState.of(0L)

  private fun world(hp: Int = 100, hunger: Int = 0, location: String = "废弃医院") =
    WorldState.initial(timeState(), location = location, hp = hp, hunger = hunger)

  @Test
  fun `生命值与饥饿值各自映射到词`() {
    assertEquals("康健", SemanticMapper.hpWord(100))
    assertEquals("轻伤", SemanticMapper.hpWord(80))
    assertEquals("濒死", SemanticMapper.hpWord(20))
    assertEquals("已逝", SemanticMapper.hpWord(0))
    assertEquals("饱足", SemanticMapper.hungerWord(0))
    assertEquals("饥饿", SemanticMapper.hungerWord(79))
    assertEquals("极度饥饿", SemanticMapper.hungerWord(90))
  }

  @Test
  fun `状态标签由数值推导且去重`() {
    assertEquals(listOf("濒死", "极度饥饿"), SemanticMapper.tagsOf(20, 90))
  }

  @Test
  fun `注入文本不含阿拉伯数字`() {
    val text = ContextInjector.inject(
      state = world(hp = 20, hunger = 90, location = "第三医院 3 楼"),
      items = listOf(Item("i1", "手电筒", "备用", status = "电量耗尽"), Item("i2", "绷带", "")),
      spaces = listOf(Space("s1", "废弃医院", followers = 2)),
    )
    assertFalse("注入里出现了阿拉伯数字:$text", TimeFormatter.hasArabicDigit(text))
    assertTrue(text.startsWith(ContextInjector.HEADER))
    assertTrue(text.contains("第三医院 三 楼"))
    assertTrue(text.contains("手电筒(电量耗尽)"))
    assertTrue(text.contains("随身物品"))
  }

  @Test
  fun `全角数字也会被换成中文数字`() {
    assertEquals("三 个", ContextInjector.sanitize("3 个"))
    assertFalse(TimeFormatter.hasArabicDigit(ContextInjector.sanitize("123")))
  }

  @Test
  fun `物品管理器的登记改状态与按上下文查询`() {
    val manager = ItemManager()
    assertNull(manager.registerItem("   "))
    val item = manager.registerItem("手电筒", description = "备用", status = "没电了")
    assertNotNull(item)
    assertEquals(1, manager.all().size)

    assertTrue(manager.updateItemStatus(item!!.id, "已充好电"))
    assertEquals("已充好电", manager.byId(item.id)?.status)
    assertFalse(manager.updateItemStatus("不存在", "x"))

    assertEquals(1, manager.queryItemsByContext("我拿起手电筒照了照").size)
    assertEquals(0, manager.queryItemsByContext("什么都没有").size)
    assertEquals(item.id, manager.findByName("手电筒")?.id)
  }

  @Test
  fun `改地点时目标空间不存在会自动登记`() {
    val manager = SpaceManager()
    assertNull(manager.changeLocation("  "))
    val space = manager.changeLocation("废弃医院")
    assertNotNull(space)
    assertEquals("废弃医院", manager.currentLocation)
    assertEquals(1, manager.topology().size)
    // 同一个名字不会重复登记
    manager.changeLocation("废弃医院")
    assertEquals(1, manager.topology().size)

    assertTrue(manager.updateFollowers(space!!.id, 3))
    assertEquals(3, manager.current()?.followers)
    assertFalse(manager.updateFollowers("不存在", 1))
  }

  @Test
  fun `删空间不动当前地点`() {
    val manager = SpaceManager()
    val space = manager.changeLocation("废弃医院")!!
    assertTrue(manager.remove(space.id))
    // 当前地点仍是那个名字,只是它已经不对应任何已登记空间
    assertEquals("废弃医院", manager.currentLocation)
    assertNull(manager.current())
    assertTrue(manager.topology().isEmpty())
    assertFalse(manager.remove("不存在"))
  }

  @Test
  fun `时间驱动的状态重算按小时推进`() {
    val base = world(hp = 100, hunger = 0)
    val afterOneHour = WorldTick.tick(base, 60 * 60 * 1000L)
    assertEquals(8, afterOneHour.hunger)
    assertEquals(100, afterOneHour.hp)
    // 流逝为 0 时原样返回
    assertEquals(base, WorldTick.tick(base, 0L))
  }

  @Test
  fun `极度饥饿时生命下降`() {
    val starving = world(hp = 100, hunger = 90)
    val after = WorldTick.tick(starving, 60 * 60 * 1000L)
    assertEquals(98, after.hunger)
    // 一小时掉六点生命(100 → 94,仍在「康健」档),标签按新数值重算
    assertEquals(94, after.hp)
    assertEquals(listOf("康健", "极度饥饿"), after.statusTags)
  }

  @Test
  fun `前置模型解析合法 JSON`() {
    val raw = """
      {"location":"废弃医院","eraName":"第三纪",
       "time":{"year":2026,"month":5,"day":6,"hour":8,"minute":22},
       "items":[{"name":"手电筒","description":"备用","status":"没电了"}]}
    """.trimIndent()
    val blueprint = PreModelEngine.parse(raw, now = 0L)
    assertNotNull(blueprint)
    assertEquals("废弃医院", blueprint!!.location)
    assertEquals("", blueprint.weather)
    assertEquals("第三纪", blueprint.eraName)
    assertEquals(1, blueprint.items.size)
    assertEquals("手电筒", blueprint.items.first().name)
    assertFalse(blueprint.degraded)
  }

  @Test
  fun `带代码围栏的输出也能解析`() {
    val raw = "```json\n{\"location\":\"屋顶\",\"time\":{\"year\":2026,\"month\":1,\"day\":1}}\n```"
    assertEquals("屋顶", PreModelEngine.parse(raw, 0L)?.location)
  }

  @Test
  fun `坏 JSON 与缺字段一律返回 null`() {
    assertNull(PreModelEngine.parse(null, 0L))
    assertNull(PreModelEngine.parse("", 0L))
    assertNull(PreModelEngine.parse("不是 JSON", 0L))
    // 天气由程序控制,模型不得提供
    assertNull(PreModelEngine.parse("{\"weather\":\"晴\",\"time\":{\"year\":2026,\"month\":1,\"day\":1}}", 0L))
    // 缺 time
    assertNull(PreModelEngine.parse("{\"location\":\"屋顶\"}", 0L))
    // 月份越界
    assertNull(
      PreModelEngine.parse(
        "{\"location\":\"x\",\"time\":{\"year\":2026,\"month\":13,\"day\":1}}",
        0L
      )
    )
    // 日期不存在的 2 月 30 日
    assertNull(
      PreModelEngine.parse(
        "{\"location\":\"x\",\"time\":{\"year\":2026,\"month\":2,\"day\":30}}",
        0L
      )
    )
  }

  @Test
  fun `prompt 要求只输出 JSON`() {
    val prompt = PreModelEngine.prompt("一个废弃医院的开局")
    assertTrue(prompt.contains(PreModelEngine.HEADER))
    assertTrue(prompt.contains("JSON"))
    assertTrue(prompt.contains("一个废弃医院的开局"))
  }

  @Test
  fun `降级蓝图装配出空世界但不崩`() {
    val blueprint = PreModelEngine.Blueprint.degraded(now = 123L)
    assertTrue(blueprint.degraded)
    val (items, spaces, state) = PreModelEngine.apply(blueprint, timeState())
    assertTrue(items.isEmpty())
    assertTrue(spaces.topology().isEmpty())
    assertEquals("", state.location)
    assertEquals(WorldState.DEFAULT_HP, state.hp)
  }
}
