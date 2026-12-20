package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import kotlin.math.atan2
import kotlin.math.sqrt

/** 负值不参与构成;使用 Double 求和避免 Long 溢出,并保留原始切片索引。 */
internal fun pieFractions(values: List<Long>): List<Float> {
  val total = values.sumOf { it.coerceAtLeast(0L).toDouble() }
  if (total <= 0.0) return emptyList()
  return values.map { (it.coerceAtLeast(0L).toDouble() / total).toFloat() }
}

/** 环形图的一段:名称 + 数值 + 颜色(颜色来自 [usageCategoryColors],不在这里自选)。 */
internal data class UsagePieSlice(
  val label: String,
  val value: Long,
  val color: Color,
)

/**
 * 环形图(Token 构成用)。
 *
 * 不用饼图而用环形:中间那块空位正好写「总 Token」,否则图里最需要的一个数字
 * 只能挤在图例里。点一下选中某段并加粗它 —— 三段的占比光靠眼睛分不清.
 *
 * 没有数据时画一个空环并显示「暂无数据」,不画一个看起来像 100% 的整圆.
 */
@Composable
internal fun UsagePieChart(
  slices: List<UsagePieSlice>,
  modifier: Modifier = Modifier,
  diameter: Dp = 132.dp,
  strokeWidth: Dp = 16.dp,
  selectedIndex: Int? = null,
  onSelect: ((Int) -> Unit)? = null,
  centerTitle: String? = null,
  centerValue: String? = null,
) {
  val emptyColor = AppTheme.colors.chatListDivider
  val selectedColor = AppTheme.colors.listItem
  val fractions = pieFractions(slices.map { it.value })
  val currentOnSelect by rememberUpdatedState(onSelect)

  Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
    Canvas(
      Modifier
        .fillMaxSize()
        .then(
          if (onSelect == null || fractions.isEmpty()) {
            Modifier
          } else {
            Modifier.pointerInput(fractions, strokeWidth, selectedIndex) {
              detectTapGestures { offset ->
                val center = Offset(size.width / 2f, size.height / 2f)
                val dx = offset.x - center.x
                val dy = offset.y - center.y
                // Only the painted annulus is interactive, not the center or corners.
                val stroke = strokeWidth.toPx()
                val radius = (minOf(size.width, size.height) - stroke) / 2f
                val distance = sqrt(dx * dx + dy * dy)
                val halfWidth = stroke * if (selectedIndex == null) 0.5f else 0.75f
                if (distance < radius - halfWidth || distance > radius + halfWidth) return@detectTapGestures
                // 从 12 点方向顺时针累计,和绘制顺序一致
                var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
                if (angle < 0f) angle += 360f
                var acc = 0f
                fractions.forEachIndexed { index, fraction ->
                  acc += fraction * 360f
                  if (fraction > 0f && angle < acc) {
                    currentOnSelect?.invoke(index)
                    return@detectTapGestures
                  }
                }
                fractions.indexOfLast { it > 0f }.takeIf { it >= 0 }?.let { currentOnSelect?.invoke(it) }
              }
            }
          }
        )
    ) {
      val stroke = strokeWidth.toPx()
      val inset = stroke / 2f
      val arcSize = Size(size.width - stroke, size.height - stroke)
      if (fractions.isEmpty()) {
        drawArc(
          color = emptyColor,
          startAngle = 0f,
          sweepAngle = 360f,
          useCenter = false,
          topLeft = Offset(inset, inset),
          size = arcSize,
          style = Stroke(width = stroke),
        )
      } else {
        var start = -90f
        fractions.forEachIndexed { index, fraction ->
          val sweep = fraction * 360f
          val selected = selectedIndex == index
          if (sweep > 0f) drawArc(
            color = slices[index].color,
            startAngle = start,
            sweepAngle = if (sweep > 2.4f) sweep - 1.2f else sweep,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = if (selected) stroke * 1.5f else stroke),
          )
          start += sweep
        }
        // 选中段在圆外再描一圈细边,暗色下也能一眼看出选的是哪段
        selectedIndex?.let { index ->
          if (index in fractions.indices && fractions[index] > 0f) {
            var acc = -90f
            fractions.take(index).forEach { acc += it * 360f }
            drawArc(
              color = selectedColor,
              startAngle = acc,
              sweepAngle = fractions[index] * 360f,
              useCenter = false,
              topLeft = Offset(inset - stroke * 0.18f, inset - stroke * 0.18f),
              size = Size(arcSize.width + stroke * 0.36f, arcSize.height + stroke * 0.36f),
              style = Stroke(width = 1.dp.toPx()),
            )
          }
        }
      }
    }
    if (centerValue != null || centerTitle != null) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (centerTitle != null) {
          Text(centerTitle, fontSize = 9.sp, color = AppTheme.colors.textSecondary, maxLines = 1)
        }
        if (centerValue != null) {
          Text(centerValue, fontSize = 13.sp, color = AppTheme.colors.textPrimary, maxLines = 1)
        }
      }
    }
  }
}
