package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.Period

/**
 * 模块 1.2 —— 时钟生命周期与暂停控制(需求里的 `TimeAuthority`)。
 *
 * 命名说明:项目里已经有 [com.reimei.intersect.data.time.TimeAuthority](导演写入时钟的唯一入口,
 * 带事务/快照/权限),两者职责不同 —— 那个管「剧情时钟怎么写」,这个管「虚拟时间怎么走」。
 * 同名会让调用方每次都要看 import,所以这里叫 `ClockAuthority`。
 *
 * 时间源是**晶振时钟**([systemClock],默认 `System.currentTimeMillis()`):
 *  - 运行时:虚拟时间 = 锚点虚拟时刻 + (物理时间 − 锚点物理时刻),跟着真实时间匀速走;
 *  - 暂停([pause]):冻结在当前虚拟时刻,物理时间继续走也不影响虚拟时间;
 *  - 恢复([resume]):把锚点重置为「现在」,于是**后台流逝的时间差被整段剔除** ——
 *    回到前台不会突然过去两小时。
 *
 * 这个类不打日志、不落盘、不碰 Android:持久化与生命周期绑定都在调用方
 * ([com.reimei.intersect.MainViewModel] + 页面生命周期观察者)。
 */
class ClockAuthority(
  private val systemClock: () -> Long = { System.currentTimeMillis() },
  initialTimeMillis: Long? = null,
  eraName: String = "",
  weather: String = "",
  timePeriodMap: Map<Period, String> = TimeState.DEFAULT_PERIOD_MAP,
) {
  /** 锚点的虚拟时刻(毫秒)。 */
  private var anchorVirtual: Long = initialTimeMillis ?: systemClock()

  /** 锚点的物理时刻(毫秒),用来把物理流逝换算成虚拟流逝。 */
  private var anchorPhysical: Long = systemClock()

  /** 非 null 表示暂停中,值就是冻结住的虚拟时刻。 */
  private var frozenAt: Long? = null

  private var lastInteraction: Long = anchorVirtual
  private var era: String = eraName
  private var weatherText: String = weather
  private var periodMap: Map<Period, String> = timePeriodMap

  /** 暂停中吗。 */
  val isPaused: Boolean get() = frozenAt != null

  /** 当前虚拟时刻(毫秒)。暂停时不随物理时间变化。 */
  fun currentTimeMillis(): Long = frozenAt ?: (anchorVirtual + (systemClock() - anchorPhysical))

  /** 当前状态快照(纯数据,交给 UI / 注入层 / 持久化)。 */
  fun snapshot(): TimeState = TimeState(
    currentTimeMillis = currentTimeMillis(),
    isPaused = isPaused,
    lastInteractionTime = lastInteraction,
    eraName = era,
    weather = weatherText,
    timePeriodMap = periodMap,
  )

  /**
   * 暂停(绑定 Activity.onStop / 角色卡退出事件)。
   *
   * 幂等:已在暂停中时只是刷新一次冻结时刻,不会把时间往回拨。
   */
  fun pause(at: Long = currentTimeMillis()): TimeState {
    if (frozenAt == null) frozenAt = at
    return snapshot()
  }

  /**
   * 恢复(回到前台)。**剔除后台流逝的时间差**:锚点虚拟时刻仍是冻结值,锚点物理时刻换成现在。
   *
   * 没有暂停过时是空操作(不改变虚拟时间)。
   */
  fun resume(): TimeState {
    val frozen = frozenAt ?: return snapshot()
    anchorVirtual = frozen
    anchorPhysical = systemClock()
    frozenAt = null
    return snapshot()
  }

  /**
   * 模块 1.3 —— 执行回退:把虚拟时刻**强制覆写**为 [millis]。
   *
   * 暂停中时改的是冻结值(保持暂停);运行中时重设两个锚点(不产生跳变后的漂移)。
   */
  fun setTime(millis: Long): TimeState {
    if (frozenAt != null) {
      frozenAt = millis
    } else {
      anchorVirtual = millis
      anchorPhysical = systemClock()
    }
    lastInteraction = millis
    return snapshot()
  }

  /**
   * 推进(或回拨)[minutes] 分钟。
   *
   * 暂停中调用是空操作:暂停的语义就是「时间不动」,导演要改时间请用 [setTime]。
   */
  fun advance(minutes: Int): TimeState {
    if (minutes == 0 || isPaused) return snapshot()
    val target = currentTimeMillis() + minutes.toLong() * TimeMath.MILLIS_PER_MINUTE
    return setTime(target)
  }

  /** 记一次交互(不推进时钟):回退比较与「最后交互时间」用它。 */
  fun touch(at: Long = currentTimeMillis()): TimeState {
    lastInteraction = at
    return snapshot()
  }

  fun setWeather(value: String): TimeState {
    weatherText = value
    return snapshot()
  }

  fun setEra(name: String): TimeState {
    era = name
    return snapshot()
  }

  fun setPeriodMap(map: Map<Period, String>): TimeState {
    periodMap = map
    return snapshot()
  }

  /**
   * 从落盘的状态接管(重启后恢复):暂停状态照原样恢复,交互时间也照原样。
   *
   * 暂停中的状态接管后仍然暂停 —— 用户离开时是暂停的,回来继续暂停才符合预期;
   * 恢复由页面前台事件调 [resume] 触发。
   */
  fun restore(state: TimeState): TimeState {
    era = state.eraName
    weatherText = state.weather
    periodMap = state.timePeriodMap
    lastInteraction = state.lastInteractionTime
    anchorPhysical = systemClock()
    anchorVirtual = state.currentTimeMillis
    frozenAt = if (state.isPaused) state.currentTimeMillis else null
    return snapshot()
  }
}
