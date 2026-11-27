package com.reimei.intersect.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「深度思考内容怎么显示」—— 设置页里的**一个**开关,管两个模式:
 *
 * - [showThinking] = true(默认的「开启深度思考,并自动折叠」):模型给的思考过程印在气泡里,
 *   但默认是**收起来**的,点一下标题展开,再点收起;
 * - [showThinking] = false(「开启深度思考,但不打印思考内容」):思考过程不显示,
 *   气泡里只留回复正文 —— 思考照样在服务端发生(请求参数照发),只是不落到界面上。
 *
 * 两个模式本来就只差「显示与不显示」这一件事,所以不做成两个开关:一个开关的两态就是这两个模式。
 *
 * 与 [BackgroundSetting] 同一套做法:改完即生效并落盘,界面状态由这两个 Compose 状态驱动。
 */
object ThinkingSetting {
  private const val PREFS = "thinking_setting"
  private const val KEY_SHOW_THINKING = "show_thinking"

  /** 思考内容是否显示(并默认折叠);false 表示不打印思考内容。 */
  var showThinking by mutableStateOf(true)
    private set

  private var prefs: SharedPreferences? = null

  /** 在主界面组合之前调用一次即可,重复调用无副作用。 */
  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    showThinking = p.getBoolean(KEY_SHOW_THINKING, true)
  }

  fun setShowThinking(context: Context, value: Boolean) {
    showThinking = value
    prefsOf(context).edit().putBoolean(KEY_SHOW_THINKING, value).apply()
  }

  private fun prefsOf(context: Context): SharedPreferences {
    init(context)
    return prefs!!
  }
}
