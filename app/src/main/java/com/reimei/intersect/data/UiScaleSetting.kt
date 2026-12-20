package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 界面缩放设置:整体(字号与间距一起)放大 / 缩小,不改布局结构。
 *
 * 档位固定为 **80% ~ 120%,每档 4%,共 11 档**,100% 正好是中间那一档(索引 5)。
 * 上下限收得比较窄是有意的 —— 更极端的档位会让气泡、按钮这些按 dp 写死的地方看着变形。
 *
 * 实现方式是在 MainActivity 的 setContent 里用当前 density × [factor]
 * 覆盖 [androidx.compose.ui.platform.LocalDensity],所有 sp / dp 一起等比缩放,
 * 不需要逐个界面改字号。
 *
 * U4 —— **两个比例,不是一个**:
 * - [index] 是**已提交**比例(全局生效):它一变,MainActivity 那层 LocalDensity 就失效,
 *   整棵界面树重新 measure/layout。所以拖动中绝不能碰它;
 * - [pendingIndex] 是**待生效**比例(持久化):缩放页里拖动只改页面内的局部 state,
 *   松手时把挡位写进这个待生效值(只写一个值);离开缩放页时才把它抬升成 [index],
 *   这时才发生那一次全局重组。
 *
 * 冷启动对账([init]):待生效与已提交不一致(比如上次离开得太急,没走上提交)时
 * 把待生效抬升成已提交,并清掉待生效标记 —— 保证「松手杀进程重启仍保持松手值」。
 */
object UiScaleSetting {
  private const val PREFS = "ui_scale_setting"
  /** 存的是档位索引(0..10),不是百分比:档位表将来调整时也不会读出半个档。 */
  private const val KEY_INDEX = "index"
  /** 待生效档位索引;没有待生效值时不存在(读出来是 [NO_PENDING])。 */
  private const val KEY_PENDING = "pending_index"

  /** 最小百分比。 */
  const val MIN_PERCENT = 80
  /** 最大百分比。 */
  const val MAX_PERCENT = 120
  /** 每档步进(百分比)。 */
  const val STEP_PERCENT = 4
  /** 档位总数:(120 - 80) / 4 + 1 = 11。 */
  const val STEP_COUNT = (MAX_PERCENT - MIN_PERCENT) / STEP_PERCENT + 1
  /** 出厂档位索引 = 100%,正好居中。 */
  const val DEFAULT_INDEX = 5
  /** 没有待生效比例的标记值。 */
  const val NO_PENDING = -1

  /** 已提交(全局生效)的档位索引(0..[STEP_COUNT]-1),默认 [DEFAULT_INDEX]。 */
  var index by mutableStateOf(DEFAULT_INDEX)
    private set

  /** 待生效档位索引;没有待生效值时是 [NO_PENDING]。 */
  var pendingIndex by mutableStateOf(NO_PENDING)
    private set

  /** 当前百分比(80 ~ 120)。 */
  val percent: Int
    get() = percentOf(index)

  /** 当前缩放系数(0.80 ~ 1.20)。 */
  val factor: Float
    get() = percent / 100f

  /** 档位索引 → 百分比。 */
  fun percentOf(value: Int): Int = MIN_PERCENT + value.coerceIn(0, STEP_COUNT - 1) * STEP_PERCENT

  /** 档位索引 → 缩放系数。 */
  fun factorOf(value: Int): Float = percentOf(value) / 100f

  private var prefs: SharedPreferences? = null

  /**
   * 在主界面组合之前调用一次即可,重复调用无副作用。
   *
   * 对账:盘上还有待生效值(上次没走完离开流程)就把它抬升成已提交并清掉标记;
   * 值不合法(越界 / 旧版本残留)则只清标记,按已提交值走。
   */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.appPrefs(PREFS)
    prefs = p
    val committed = p.getInt(KEY_INDEX, DEFAULT_INDEX).coerceIn(0, STEP_COUNT - 1)
    val pending = p.getInt(KEY_PENDING, NO_PENDING)
    if (pending in 0 until STEP_COUNT) {
      index = pending
      if (pending != committed) {
        p.edit().putInt(KEY_INDEX, pending).remove(KEY_PENDING).apply()
      } else {
        p.edit().remove(KEY_PENDING).apply()
      }
    } else {
      index = committed
      if (p.contains(KEY_PENDING)) p.edit().remove(KEY_PENDING).apply()
    }
    pendingIndex = NO_PENDING
  }

  /**
   * 拖动松手:**只把待生效比例写盘**,全局缩放先不动。
   *
   * 写盘只写这一个值 —— 拖动过程中不落盘(拖一次可能跨过十来个档位,
   * 每跨一档就 apply 会把 QueuedWork 堆满)。
   */
  fun setPending(context: Context, value: Int) {
    val v = value.coerceIn(0, STEP_COUNT - 1)
    pendingIndex = v
    prefsOf(context).edit().putInt(KEY_PENDING, v).apply()
  }

  /**
   * 离开缩放页(或组合销毁)时调用:把待生效比例抬升为全局生效,并清掉待生效标记。
   *
   * 这是唯一会改 [index] 的地方 —— 也就是「离开页面全局生效」的那一次全局重组。
   * 没有待生效值时是空操作,可以放心重复调。
   */
  fun commitPending(context: Context) {
    val pending = pendingIndex
    if (pending == NO_PENDING) return
    pendingIndex = NO_PENDING
    val v = pending.coerceIn(0, STEP_COUNT - 1)
    if (v != index) {
      index = v
      prefsOf(context).edit().putInt(KEY_INDEX, v).remove(KEY_PENDING).apply()
    } else {
      prefsOf(context).edit().remove(KEY_PENDING).apply()
    }
  }

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}
