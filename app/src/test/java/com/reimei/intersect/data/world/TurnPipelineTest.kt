package com.reimei.intersect.data.world

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.random.Random

class TurnPipelineTest {
  private fun prefs(): SharedPreferences {
    val data = mutableMapOf<String, String>()
    val changes = mutableMapOf<String, String?>()
    lateinit var editor: SharedPreferences.Editor
    editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
      when (method.name) {
        "putString" -> { changes[args[0] as String] = args[1] as String; editor }
        "remove" -> { changes[args[0] as String] = null; editor }
        "commit" -> { changes.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }; changes.clear(); true }
        else -> error(method.name)
      }
    } as SharedPreferences.Editor
    return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
      when (method.name) { "getString" -> data[args[0] as String] ?: args[1]; "edit" -> editor; else -> error(method.name) }
    } as SharedPreferences
  }

  @Test fun parsingDistinguishesEmptyAndInvalid() {
    assertTrue(TurnPipeline.parse("{}") is TurnParseResult.Valid)
    listOf("", "[]", "{\"weather\":\"rain\"}", "{\"hpDelta\":1.5}", "{\"complete\":null}", "{\"other\":1}").forEach {
      assertTrue(it, TurnPipeline.parse(it) is TurnParseResult.Invalid)
    }
  }

  @Test fun persistenceAndIdempotency() {
    val storage = prefs(); val pipeline = TurnPipeline(storage, Random(4))
    val proposal = TurnPipeline.parse("""{"actions":[{"action":"walk","target":"park"}],"hpDelta":-5,"addTags":["tired"],"affinityDelta":{"bob":3},"location":"park"}""")
    val first = (pipeline.settle("a", "1", proposal, 0, setOf("park")) as TurnApplyResult.Applied).state
    assertEquals(95, first.hp); assertEquals(3, first.affinity["bob"])
    assertTrue(first.tasks.single().durationMinutes in 5..15)
    assertEquals(first, TurnPipeline(storage).load("a"))
    assertEquals(TurnState(), pipeline.load("b"))
    assertTrue(pipeline.settle("a", "1", proposal, 10, setOf("park")) is TurnApplyResult.Duplicate)
    val id = first.tasks.single().id
    val next = (pipeline.settle("a", "2", TurnPipeline.parse("{}"), 2, emptySet()) as TurnApplyResult.Applied).state
    assertEquals(first.tasks.single().remainingMinutes - 2, next.tasks.single().remainingMinutes)
    val complete = TurnPipeline.parse("""{"complete":["$id"]}""")
    assertTrue(pipeline.settle("a", "3", complete, 0, emptySet()) is TurnApplyResult.Applied)
    assertTrue(pipeline.settle("a", "4", complete, 0, emptySet()) is TurnApplyResult.Rejected)
  }

  @Test fun worldClockRollbackDoesNotChargeTwice() {
    val storage = prefs()
    val pipeline = TurnPipeline(storage, Random(4))
    val start = (pipeline.settle("a", "1", TurnPipeline.parse("""{"actions":[{"action":"work","target":"job"}]}"""), 0, emptySet(), worldMinute = 100) as TurnApplyResult.Applied).state
    val empty = TurnPipeline.parse("{}")
    fun settle(id: String, minute: Long): TurnState =
      (TurnPipeline(storage).settle("a", id, empty, 99, emptySet(), worldMinute = minute) as TurnApplyResult.Applied).state
    val forward = settle("2", 110)
    assertEquals(start.tasks.single().remainingMinutes - 10, forward.tasks.single().remainingMinutes)
    val rollback = settle("3", 100)
    assertEquals(forward.tasks, rollback.tasks)
    assertEquals(110L, rollback.lastWorldMinute)
    assertEquals(forward.tasks, settle("4", 105).tasks)
    assertEquals(forward.tasks, settle("5", 110).tasks)
    val later = settle("6", 113)
    assertEquals(forward.tasks.single().remainingMinutes - 3, later.tasks.single().remainingMinutes)
    assertEquals(113L, later.lastWorldMinute)
  }

  @Test fun authoritativeTagsAndClockSync() {
    val pipeline = TurnPipeline(prefs(), Random(4))
    val first = (pipeline.settle("a", "1", TurnPipeline.parse("""{"actions":[{"action":"work","target":"job"}]}"""), 0, emptySet(), worldMinute = 100, authoritativeFavorability = 70, authoritativeTags = setOf("中毒")) as TurnApplyResult.Applied).state
    val proposal = TurnPipeline.parse("""{"skip":["${first.tasks.single().id}"],"addTags":["失血"],"removeTags":["中毒"],"affinityDelta":{"a":5}}""")
    val second = (pipeline.settle("a", "2", proposal, 0, emptySet(), worldMinute = 100, authoritativeFavorability = 60, authoritativeTags = setOf("中毒")) as TurnApplyResult.Applied).state
    assertEquals(setOf("失血"), second.tags)
    assertEquals(65, second.affinity["a"])
    assertEquals(TurnTaskStatus.SKIPPED, second.tasks.single().status)
    pipeline.syncWorldMinute("a", 120, first.tasks.map { it.id }.toSet())
    assertTrue(pipeline.settle("a", "2", proposal, 0, emptySet(), worldMinute = 120) is TurnApplyResult.Duplicate)
    assertEquals(120L, pipeline.load("a").lastWorldMinute)
  }

  @Test fun invalidOutputDoesNotConsumeTurn() {
    val p = TurnPipeline(prefs())
    assertTrue(p.settle("a", "x", TurnPipeline.parse("bad"), 0, emptySet()) is TurnApplyResult.Rejected)
    assertTrue(p.settle("a", "x", TurnPipeline.parse("{}"), 0, emptySet()) is TurnApplyResult.Applied)
  }
}
