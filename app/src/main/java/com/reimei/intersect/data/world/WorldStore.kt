package com.reimei.intersect.data.world

import android.content.Context
import com.reimei.intersect.data.Item
import com.reimei.intersect.data.ItemStore
import com.reimei.intersect.data.clock.TimeState
import com.reimei.intersect.data.time.Period
import org.json.JSONArray
import org.json.JSONObject

/**
 * 世界状态的本地持久化,按角色分开存(与 [ItemStore] 同一个套路:SharedPreferences + `org.json`)。
 *
 * 只存**状态**,不存管理器:读出来之后由调用方喂给 [ItemManager] / [SpaceManager]。
 * 解析失败一律回落到「当前时刻 + 满血不饿」,不让一条坏数据把整个会话卡住。
 */
object WorldStore {
  private const val PREFS = "world_store"
  private const val KEY_PREFIX = "world_"

  /** 读某个角色的世界状态;没存过或数据坏了时用 [now] 起一个初始状态。 */
  fun load(context: Context, friendId: String, now: Long): WorldState {
    val raw = prefsOf(context).getString(keyOf(friendId), null) ?: return WorldState.initial(TimeState.of(now))
    return try {
      val obj = JSONObject(raw)
      val time = obj.optJSONObject("time")
      val timeState = if (time == null) {
        TimeState.of(now)
      } else {
        TimeState(
          currentTimeMillis = time.optLong("currentTimeMillis", now),
          isPaused = time.optBoolean("isPaused", false),
          lastInteractionTime = time.optLong("lastInteractionTime", now),
          eraName = time.optString("eraName"),
          weather = time.optString("weather"),
          timePeriodMap = periodMapOf(time.optJSONObject("periodMap")),
        )
      }
      val tags = obj.optJSONArray("statusTags")?.let { array ->
        (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { it.isNotEmpty() } }
      }.orEmpty()
      WorldState(
        location = obj.optString("location"),
        hp = WorldState.clamp(obj.optInt("hp", WorldState.DEFAULT_HP)),
        hunger = WorldState.clamp(obj.optInt("hunger", WorldState.DEFAULT_HUNGER)),
        statusTags = tags,
        timeState = timeState,
      )
    } catch (e: Exception) {
      // 记录坏了就当全新世界,不让一次解析失败挡住整个聊天
      WorldState.initial(TimeState.of(now))
    }
  }

  fun save(context: Context, friendId: String, state: WorldState) {
    prefsOf(context).edit().putString(keyOf(friendId), toJson(state).toString()).apply()
  }

  /** 删掉某个角色的世界状态(删除角色时用)。 */
  fun remove(context: Context, friendId: String) {
    prefsOf(context).edit().remove(keyOf(friendId)).apply()
  }

  /** 状态 → JSON(公开出来是为了让持久化格式能被单测/迁移工具直接验证)。 */
  fun toJson(state: WorldState): JSONObject = JSONObject().apply {
    put("location", state.location)
    put("hp", state.hp)
    put("hunger", state.hunger)
    put("statusTags", JSONArray(state.statusTags))
    put(
      "time",
      JSONObject().apply {
        put("currentTimeMillis", state.timeState.currentTimeMillis)
        put("isPaused", state.timeState.isPaused)
        put("lastInteractionTime", state.timeState.lastInteractionTime)
        put("eraName", state.timeState.eraName)
        put("weather", state.timeState.weather)
        put(
          "periodMap",
          JSONObject().apply {
            state.timeState.timePeriodMap.forEach { (period, word) -> put(period.name, word) }
          }
        )
      }
    )
  }

  /** 物品清单直接走 [ItemStore](同一个角色一份),不在这里重复存。 */
  fun loadItems(context: Context, friendId: String): List<Item> = ItemStore.load(context, friendId)

  fun saveItems(context: Context, friendId: String, items: List<Item>) =
    ItemStore.save(context, friendId, items)

  private fun periodMapOf(obj: JSONObject?): Map<Period, String> {
    if (obj == null) return TimeState.DEFAULT_PERIOD_MAP
    val out = LinkedHashMap<Period, String>()
    obj.keys().forEach { key ->
      val period = Period.fromName(key) ?: return@forEach
      val word = obj.optString(key)
      if (word.isNotBlank()) out[period] = word
    }
    return if (out.isEmpty()) TimeState.DEFAULT_PERIOD_MAP else out
  }

  private fun keyOf(friendId: String) = "$KEY_PREFIX$friendId"

  private fun prefsOf(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
