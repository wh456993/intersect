package com.reimei.intersect.data.world

import android.content.Context
import android.content.SharedPreferences
import com.reimei.intersect.data.time.*
import java.util.UUID
import kotlin.random.Random

/** 独立回合状态;天气和时钟不在此模型中,调用方仍须交给时间权威管理。 */
data class TurnState(
  val tasks: List<TurnTask> = emptyList(),
  val location: String = "",
  val hp: Int = 100,
  val tags: Set<String> = emptySet(),
  val affinity: Map<String, Int> = emptyMap(),
  val settledTurns: Set<String> = emptySet(),
  val lastWorldMinute: Long? = null,
)
enum class TurnTaskStatus { ACTIVE, COMPLETED, SKIPPED }
data class TurnTask(val id: String, val action: String, val target: String, val status: TurnTaskStatus, val durationMinutes: Int, val remainingMinutes: Int)
data class TurnAction(val action: String, val target: String)
data class TurnProposal(
  val complete: List<String> = emptyList(), val skip: List<String> = emptyList(),
  val actions: List<TurnAction> = emptyList(), val location: String? = null,
  val hpDelta: Int = 0, val addTags: List<String> = emptyList(), val removeTags: List<String> = emptyList(),
  val affinityDelta: Map<String, Int> = emptyMap(),
)
sealed class TurnParseResult {
  data class Valid(val proposal: TurnProposal) : TurnParseResult()
  data class Invalid(val reason: String) : TurnParseResult()
}
sealed class TurnApplyResult {
  data class Applied(val state: TurnState) : TurnApplyResult()
  data class Duplicate(val state: TurnState) : TurnApplyResult()
  data class Rejected(val reason: String) : TurnApplyResult()
}

/**
 * 接口协议:parse 接受一个完整 JSON 对象,{} 是有效无变化;未知字段(包括 weather)或
 * 类型错误整份拒绝。字段 complete/skip 为任务 ID 数组,actions 为 {action,target} 数组;
 * location、hpDelta、addTags、removeTags、affinityDelta 分别表示状态变化。
 * settle 的 turnId 由调用方稳定生成并在重试时复用;elapsedMinutes 是本轮经过的整数分钟。
 * 所有状态和去重记录一次写入同一角色的 SharedPreferences,调用方应以返回的状态为准,
 * 不要将增量再次应用到外部状态。此类不推进时钟、不改天气;地点需在已登记集合中。
 * 同一进程请共用一个实例;不支持跨进程并发写入。
 */
class TurnPipeline(private val prefs: SharedPreferences, private val random: Random = Random.Default) {
  companion object {
    fun create(context: Context): TurnPipeline = TurnPipeline(context.applicationContext.getSharedPreferences("turn_pipeline", Context.MODE_PRIVATE))
    /** 可调整的行为耗时表,区间闭合,均匀采样整数分钟。 */
    val durations: Map<String, IntRange> = mapOf("talk" to 1..5, "walk" to 5..15, "travel" to 30..90, "eat" to 15..30, "rest" to 30..60, "sleep" to 360..480, "work" to 60..120)

    fun parse(raw: String?): TurnParseResult = try {
      val obj = Json.parse(raw ?: "") as? JsonValue.Obj ?: error("需要 JSON 对象")
      val allowed = setOf("complete", "skip", "actions", "location", "hpDelta", "addTags", "removeTags", "affinityDelta")
      require(obj.keys().all { it in allowed }) { "未知或禁止的字段" }
      fun strings(key: String): List<String> = obj[key]?.let { node ->
        (node as? JsonValue.Arr ?: error("$key 必须是数组")).items.map {
          (it as? JsonValue.Str)?.value?.takeIf { s -> s.isNotBlank() } ?: error("$key 包含无效字符串")
        }
      } ?: emptyList()
      fun integer(node: JsonValue): Int = (node as? JsonValue.Num)?.raw?.toIntOrNull() ?: error("必须是整数")
      val actions = obj["actions"]?.let { node ->
        (node as? JsonValue.Arr ?: error("actions 必须是数组")).items.map {
          val a = it as? JsonValue.Obj ?: error("行为必须是对象")
          require(a.keys() == setOf("action", "target")) { "行为字段错误" }
          val code = (a["action"] as? JsonValue.Str)?.value ?: error("缺少行为代码")
          val target = (a["target"] as? JsonValue.Str)?.value ?: error("缺少目标")
          require(code in durations && target.isNotBlank()) { "未知行为或空目标" }
          TurnAction(code, target)
        }
      } ?: emptyList()
      val location = obj["location"]?.let { (it as? JsonValue.Str)?.value ?: error("地点必须是字符串") }?.takeIf { it.isNotBlank() }
      val affinity = obj["affinityDelta"]?.let { node ->
        val fields = (node as? JsonValue.Obj ?: error("affinityDelta 必须是对象")).fields
        require(fields.keys.all { it.isNotBlank() }) { "空角色 ID" }
        fields.mapValues { integer(it.value) }
      } ?: emptyMap()
      TurnParseResult.Valid(TurnProposal(strings("complete"), strings("skip"), actions, location, obj["hpDelta"]?.let(::integer) ?: 0, strings("addTags"), strings("removeTags"), affinity))
    } catch (e: Exception) { TurnParseResult.Invalid(e.message ?: "无效输出") }
  }

  fun load(characterId: String): TurnState {
    require(characterId.isNotBlank())
    val raw = prefs.getString(characterId, null) ?: return TurnState()
    // 数据损坏时禁止覆盖,而不是静默丢弃去重记录。
    return decode(raw)
  }

  @Synchronized fun settle(characterId: String, turnId: String, parsed: TurnParseResult, elapsedMinutes: Int, knownLocations: Set<String>, authoritativeWorld: WorldState? = null, worldMinute: Long? = null, authoritativeFavorability: Int? = null, authoritativeTags: Set<String>? = null, preview: Boolean = false): TurnApplyResult {
    if (characterId.isBlank() || turnId.isBlank() || elapsedMinutes < 0) return TurnApplyResult.Rejected("无效角色、回合或时间")
    val state = try { load(characterId) } catch (e: Exception) { return TurnApplyResult.Rejected("存档损坏") }
    if (turnId in state.settledTurns) return TurnApplyResult.Duplicate(state)
    val p = (parsed as? TurnParseResult.Valid)?.proposal ?: return TurnApplyResult.Rejected("无效模型输出")
    val selected = p.complete + p.skip
    if (selected.size != selected.toSet().size || selected.any { id -> state.tasks.none { it.id == id && it.status == TurnTaskStatus.ACTIVE } }) return TurnApplyResult.Rejected("任务不存在、已结算或重复")
    if (p.location != null && p.location !in knownLocations) return TurnApplyResult.Rejected("地点未登记")
    if (p.actions.any { it.action !in durations || it.target.isBlank() } || p.hpDelta !in -40..40 || p.affinityDelta.any { it.key.isBlank() || it.value !in -40..40 } || (p.addTags + p.removeTags).any { it.isBlank() } || p.addTags.any { it in p.removeTags }) return TurnApplyResult.Rejected("状态变化无效")
    val elapsed = if (worldMinute != null && state.lastWorldMinute != null) {
      val previous = state.lastWorldMinute
      if (worldMinute <= previous) 0
      else if (previous < 0 && worldMinute > Long.MAX_VALUE + previous) Int.MAX_VALUE
      else (worldMinute - previous).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    } else elapsedMinutes
    val tasks = state.tasks.map { task ->
      when (task.id) {
        in p.complete -> task.copy(status = TurnTaskStatus.COMPLETED, remainingMinutes = 0)
        in p.skip -> task.copy(status = TurnTaskStatus.SKIPPED)
        else -> if (task.status == TurnTaskStatus.ACTIVE) task.copy(remainingMinutes = (task.remainingMinutes - elapsed).coerceAtLeast(0)) else task
      }
    } + p.actions.map { action ->
      val range = durations.getValue(action.action)
      val duration = random.nextInt(range.first, range.last + 1)
      TurnTask(UUID.randomUUID().toString(), action.action, action.target, TurnTaskStatus.ACTIVE, duration, duration)
    }
    val affinity = state.affinity.toMutableMap()
    if (authoritativeFavorability != null) affinity[characterId] = authoritativeFavorability.coerceIn(0, 100)
    p.affinityDelta.forEach { (id, delta) ->
      val base = affinity[id] ?: if (id == characterId) 50 else 0
      affinity[id] = (base.toLong() + delta).coerceIn(if (id == characterId) 0 else -100, 100).toInt()
    }
    val updated = state.copy(tasks = tasks, location = p.location ?: authoritativeWorld?.location ?: state.location, hp = ((authoritativeWorld?.hp ?: state.hp) + p.hpDelta).coerceIn(0, 100), tags = ((authoritativeTags ?: state.tags) - p.removeTags.toSet()) + p.addTags, affinity = affinity, settledTurns = state.settledTurns + turnId, lastWorldMinute = when {
      worldMinute == null -> state.lastWorldMinute
      state.lastWorldMinute == null -> worldMinute
      else -> maxOf(worldMinute, state.lastWorldMinute)
    })
    if (!preview && !prefs.edit().putString(characterId, encode(updated)).commit()) return TurnApplyResult.Rejected("持久化失败")
    return TurnApplyResult.Applied(updated)
  }

  /** 仅在预览基线未变化时提交同一份预计算结果,避免重新抽取任务耗时。 */
  @Synchronized fun commitPreview(characterId: String, baseline: TurnState, updated: TurnState): Boolean {
    if (load(characterId) != baseline) return false
    return prefs.edit().putString(characterId, encode(updated)).commit()
  }

  /** 时钟成功推进后同步水位,并让并行的活动任务消耗同一段时间。 */
  @Synchronized fun syncWorldMinute(characterId: String, worldMinute: Long, existingTaskIds: Set<String>): TurnState {
    val state = load(characterId)
    val previous = state.lastWorldMinute ?: worldMinute
    val elapsed = if (worldMinute > previous) (worldMinute - previous).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0
    val updated = state.copy(
      tasks = state.tasks.map { if (it.status == TurnTaskStatus.ACTIVE && it.id in existingTaskIds) it.copy(remainingMinutes = (it.remainingMinutes - elapsed).coerceAtLeast(0)) else it },
      lastWorldMinute = maxOf(previous, worldMinute),
    )
    check(prefs.edit().putString(characterId, encode(updated)).commit()) { "持久化失败" }
    return updated
  }

  /** 删除角色时显式清理;会同时删除该角色的去重记录。 */
  @Synchronized fun remove(characterId: String): Boolean { require(characterId.isNotBlank()); return prefs.edit().remove(characterId).commit() }
}

private fun encode(s: TurnState): String = jobj(
  "tasks" to jarr(s.tasks.map { jobj("id" to jstr(it.id), "action" to jstr(it.action), "target" to jstr(it.target), "status" to jstr(it.status.name), "duration" to jnum(it.durationMinutes), "remaining" to jnum(it.remainingMinutes)) }),
  "location" to jstr(s.location), "hp" to jnum(s.hp), "tags" to jarr(s.tags.map(::jstr)),
  "affinity" to JsonValue.Obj(s.affinity.mapValues { jnum(it.value) }), "turns" to jarr(s.settledTurns.map(::jstr)),
  "lastWorldMinute" to (s.lastWorldMinute?.let { JsonValue.Num(it.toString()) } ?: JsonValue.Null)
).encode()

private fun decode(raw: String): TurnState {
  val o = Json.parse(raw) as JsonValue.Obj
  fun str(n: JsonValue?) = (n as JsonValue.Str).value
  fun int(n: JsonValue?) = (n as JsonValue.Num).raw.toInt()
  fun array(n: JsonValue?) = (n as JsonValue.Arr).items
  val tasks = array(o["tasks"]).map { node ->
    val t = node as JsonValue.Obj
    TurnTask(str(t["id"]), str(t["action"]), str(t["target"]), TurnTaskStatus.valueOf(str(t["status"])), int(t["duration"]), int(t["remaining"]))
  }
  require(tasks.all { it.id.isNotBlank() && it.action in TurnPipeline.durations && it.target.isNotBlank() && it.durationMinutes > 0 && it.remainingMinutes in 0..it.durationMinutes } && tasks.map { it.id }.toSet().size == tasks.size)
  val hp = int(o["hp"]); require(hp in 0..100)
  val affinity = (o["affinity"] as JsonValue.Obj).fields.mapValues { int(it.value).also { v -> require(v in -100..100) } }
  return TurnState(tasks, str(o["location"]), hp, array(o["tags"]).map(::str).toSet(), affinity, array(o["turns"]).map(::str).toSet(), (o["lastWorldMinute"] as? JsonValue.Num)?.raw?.toLongOrNull())
}
