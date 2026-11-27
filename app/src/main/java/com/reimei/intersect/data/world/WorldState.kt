package com.reimei.intersect.data.world

import com.reimei.intersect.data.Item
import com.reimei.intersect.data.clock.TimeState

/**
 * 模块 2.1 —— 一个「空间」(地点实体)。
 *
 * [followers] 是这个空间里的随行人数(跟班 / NPC 数量),由 [SpaceManager.updateFollowers] 改;
 * [id] 是稳定标识,不随改名变化,持久化与引用都走它。
 */
data class Space(
  val id: String,
  val name: String,
  val followers: Int = 0,
  val description: String = "",
) {
  /** 人读标签:`废弃医院 · 随行 2 人`。数字只进界面,不进模型注入(见 [ContextInjector])。 */
  fun label(): String = if (followers > 0) "$name · 随行 $followers 人" else name
}

/**
 * 模块 2.1 —— 世界状态池(全局数据聚合)。
 *
 * 只放**状态**不放行为:所有变更都由 [ItemManager] / [SpaceManager] / [WorldTick] /
 * [com.reimei.intersect.data.clock.ClockAuthority] 算好之后产生新的不可变实例。
 *
 * 五个字段就是需求给的那五个,不额外扩张:
 * - [location] 当前地点(与 [SpaceManager] 的当前空间同名)
 * - [hp] 生命值(0..100)
 * - [hunger] 饥饿/水值(0..100,越大越饿)
 * - [statusTags] 状态标签(人读,由 [SemanticMapper] 从数值推导)
 * - [timeState] 时间快照(模块一的 [TimeState])
 */
data class WorldState(
  val location: String,
  val hp: Int,
  val hunger: Int,
  val statusTags: List<String>,
  val timeState: TimeState,
) {
  /** 状态是否已经见底(界面据此标红)。 */
  val isCritical: Boolean get() = hp <= CRITICAL_HP || hunger >= CRITICAL_HUNGER

  /** 换地点(只改地点字段;空间拓扑由 [SpaceManager] 维护)。 */
  fun at(location: String): WorldState = copy(location = location.trim())

  fun withTime(timeState: TimeState): WorldState = copy(timeState = timeState)

  companion object {
    const val MIN_VALUE = 0
    const val MAX_VALUE = 100

    /** 见底阈值:生命 <= 20 或饥饿 >= 80 时界面要提示。 */
    const val CRITICAL_HP = 20
    const val CRITICAL_HUNGER = 80

    /** 初始生命与饥饿(满血、不饿)。 */
    const val DEFAULT_HP = MAX_VALUE
    const val DEFAULT_HUNGER = 0

    /** 数值夹紧到 0..100:所有入口都过它一次,越界的读写不会把状态带跑。 */
    fun clamp(value: Int): Int = value.coerceIn(MIN_VALUE, MAX_VALUE)

    /** 起一个世界状态(标签按数值推导,时刻用传入的时间快照)。 */
    fun initial(
      timeState: TimeState,
      location: String = "",
      hp: Int = DEFAULT_HP,
      hunger: Int = DEFAULT_HUNGER,
    ): WorldState {
      val h = clamp(hp)
      val g = clamp(hunger)
      return WorldState(
        location = location.trim(),
        hp = h,
        hunger = g,
        statusTags = SemanticMapper.tagsOf(h, g),
        timeState = timeState,
      )
    }
  }
}

/**
 * 模块 1.4 —— 时间驱动的状态重算(**纯函数**)。
 *
 * 调用方先用 [com.reimei.intersect.data.clock.RefreshGate.canRefresh] 判节流,
 * 放行了才调这里;不足 6 分钟保持原状态不动(不重算、不刷新标签)。
 *
 * 数值都是暂定常量,集中在这里便于以后调整(需求没给具体数值):
 * - 每小时饥饿 +8;
 * - 饥饿 >= 90 时每小时掉生命 6,>= 70 时掉 3;
 * - 饥饿 < 70 时每小时回血 2(上限满血)。
 */
object WorldTick {

  /** 每小时饥饿增长。 */
  const val HUNGER_PER_HOUR = 8.0

  /** 极度饥饿(>= [SEVERE_HUNGER])时每小时掉的生命。 */
  const val HP_LOSS_PER_HOUR_SEVERE = 6.0

  /** 饥饿(>= [HUNGRY])时每小时掉的生命。 */
  const val HP_LOSS_PER_HOUR_HUNGRY = 3.0

  /** 不饿时每小时回的生命。 */
  const val HP_REGEN_PER_HOUR = 2.0

  /** 极度饥饿阈值。 */
  const val SEVERE_HUNGER = 90

  /** 饥饿阈值。 */
  const val HUNGRY = 70

  /**
   * 按流逝时长重算一次。
   *
   * @param elapsedMillis 距上次刷新的毫秒数。<= 0 时原样返回(不产生抖动)。
   */
  fun tick(state: WorldState, elapsedMillis: Long): WorldState {
    if (elapsedMillis <= 0L) return state
    val hours = elapsedMillis.toDouble() / com.reimei.intersect.data.clock.TimeMath.MILLIS_PER_HOUR
    val hungerAfter = WorldState.clamp(
      kotlin.math.round(state.hunger + HUNGER_PER_HOUR * hours).toInt()
    )
    val hpDelta = when {
      hungerAfter >= SEVERE_HUNGER -> -HP_LOSS_PER_HOUR_SEVERE
      hungerAfter >= HUNGRY -> -HP_LOSS_PER_HOUR_HUNGRY
      else -> HP_REGEN_PER_HOUR
    }
    val hpAfter = WorldState.clamp(kotlin.math.round(state.hp + hpDelta * hours).toInt())
    return state.copy(
      hp = hpAfter,
      hunger = hungerAfter,
      statusTags = SemanticMapper.tagsOf(hpAfter, hungerAfter),
    )
  }
}
