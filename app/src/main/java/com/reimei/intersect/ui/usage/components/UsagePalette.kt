package com.reimei.intersect.ui.usage.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 数据类别的唯一配色表。
 *
 * 同一类别在折线、环形图、排行条、构成格里必须同色,否则「图里那条蓝线」和
 * 「列表里那根蓝条」会看起来是两件事。所以颜色只在这里算一次,别处一律引用。
 *
 * 三档用**实色**(lerp 到背景色)而不是 `alpha`:暗色模式下叠 alpha 会让两条线
 * 混成同一个灰,拉不开层次。
 */
internal data class UsageCategoryColors(
  /** 缓存命中 —— 主色。 */
  val cached: Color,
  /** 输入未命中缓存 —— 主色淡化一档。 */
  val uncached: Color,
  /** 输出 —— 再淡一档。 */
  val output: Color,
  /** 兜底 / 其它(未知币种、未归类)。 */
  val other: Color,
)

@Composable
internal fun usageCategoryColors(): UsageCategoryColors {
  val accent = AppTheme.colors.iconCurrent
  val background = AppTheme.colors.background
  return UsageCategoryColors(
    cached = accent,
    uncached = lerp(accent, background, 0.45f),
    output = lerp(accent, background, 0.72f),
    other = lerp(accent, background, 0.86f),
  )
}

/**
 * 统计页的字号。集中在常量里,避免每个 Tab 各写一套 11sp / 12sp / 13sp 的随手值。
 *
 * 阶段 4 不新增 Typography 令牌体系(见方案 §4),这些常量只服务于统计页。
 */
internal object UsageText {
  /** 页面主数字(总 Token)。 */
  val hero = 30.sp
  /** 卡片里的次要大数字。 */
  val big = 20.sp
  /** 卡片标题。 */
  val title = 15.sp
  /** 正文 / 列表主行。 */
  val body = 13.sp
  /** 次要说明 / 名称。 */
  val meta = 11.sp
  /** 最弱的一档(状态附注、轴标签)。 */
  val tiny = 10.sp

  /** 较长的动作反馈文案(导出完成之类)显示多久。 */
  const val NOTICE_MILLIS = 2_400L
}

/** 排行条的最大占比基准:为空 / 全零时给 1,避免除以 0 画出一整条。 */
internal fun shareBase(value: Long): Long = value.coerceAtLeast(1L)
