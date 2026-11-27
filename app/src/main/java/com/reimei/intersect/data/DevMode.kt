package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 调试模式开关(设置 → 开发者):**唯一的调试总闸**。
 *
 * 关着的时候应用就是个普通聊天软件:角色卡、聊天页上都看不到任何存储层的东西。
 * 打开之后,三件事一起放开 ——
 * - 主聊天里每条 AI 回复下面自动附带这一轮的记忆索引([MemoryStamp]:角色 UID /
 *   用户 UID / 落盘时间)。界面上**没有开关**:以前附件面板里那个「全部显示」已经把开关删了,
 *   现在总闸开着就一直显示,关掉自动收起;
 * - 附件面板与角色信息页出现「调试记录」(Inspector)入口;
 * - Inspector 开始落盘(关着时这一层直接返回 null,盘上不会有任何新增)。
 *
 * 以前「调试记录」另有自己的开关,两个开关叠在一起让人分不清到底算不算开;
 * 现在只有这一个总闸,不再单独设两个。
 *
 * 与 [BackgroundSetting] 同一套做法:改完即生效并落盘,界面状态由 [enabled] 这个
 * Compose 状态驱动,所以正在看的聊天页会立刻跟着变。
 */
object DevMode {
  private const val PREFS = "dev_mode"
  private const val KEY_ENABLED = "enabled"

  var enabled by mutableStateOf(false)
    private set

  private var prefs: SharedPreferences? = null

  /** 在主界面组合之前调用一次即可,重复调用无副作用。 */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    enabled = p.getBoolean(KEY_ENABLED, false)
  }

  fun setEnabled(context: Context, value: Boolean) {
    enabled = value
    prefsOf(context).edit().putBoolean(KEY_ENABLED, value).apply()
  }

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}
