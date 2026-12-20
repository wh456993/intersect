package com.reimei.intersect.ui.usage.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.reimei.intersect.ui.usage.UsageCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一次统计查询的状态:加载中 / 有数据 / 失败。
 *
 * 三个字段而不是一个 `T?`:`null` 既可能是「还在查」也可能是「查完是空的」,
 * 界面要能分别显示「正在统计」与「还没有记录」。
 */
internal data class UsageData<T>(
  val loading: Boolean = true,
  val value: T? = null,
  val error: String? = null,
) {
  val isEmpty: Boolean get() = !loading && value == null
}

/**
 * 把一次读库调用变成可组合的查询。
 *
 * - 查询在 IO 线程跑,失败不抛(数据层本来就 runCatching,这里再兜一层);
 * - 结果进 [cache],所以切回已经看过的页签不会重查;
 * - [key] 里必须包含所有影响结果的输入(区间 / 子筛选 / 刷新计数)。
 */
@Composable
internal fun <T : Any> rememberUsageData(
  key: String,
  cache: UsageCache,
  load: suspend () -> T,
): UsageData<T> {
  val cached = remember(key) { cache.get<T>(key) }
  var state by remember(key) {
    mutableStateOf(UsageData(loading = cached == null, value = cached))
  }
  LaunchedEffect(key) {
    if (cached != null) return@LaunchedEffect
    state = state.copy(loading = true)
    try {
      val value = withContext(Dispatchers.IO) { load() }
      cache.put(key, value)
      state = UsageData(loading = false, value = value)
    } catch (error: CancellationException) {
      throw error
    } catch (error: Exception) {
      state = UsageData(loading = false, error = error.message ?: "未知错误")
    }
  }
  return state
}
