package com.reimei.intersect.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 全局主聊天流式开关,默认关闭以保持既有行为。 */
object StreamingSetting {
  var enabled by mutableStateOf(false)
    private set
  private var initialized = false
  fun init(context: Context) {
    if (initialized) return
    enabled = context.applicationContext.getSharedPreferences("streaming_setting", Context.MODE_PRIVATE)
      .getBoolean("enabled", false)
    initialized = true
  }
  fun setEnabled(context: Context, value: Boolean) {
    init(context)
    enabled = value
    context.applicationContext.getSharedPreferences("streaming_setting", Context.MODE_PRIVATE)
      .edit().putBoolean("enabled", value).apply()
  }
}
