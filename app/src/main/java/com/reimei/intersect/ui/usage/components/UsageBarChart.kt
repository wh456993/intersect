package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 柱状图(趋势用):点哪根柱子就高亮哪根。
 *
 * [labels] 与 [values] 一一对应;横轴只画首 / 中 / 尾三个标签,十几个日期挤一行没人看得清。
 */
@Composable
internal fun UsageBarChart(
  values: List<Float>,
  yLabels: List<String>,
  labels: List<String>,
  accent: Color,
  selectedIndex: Int?,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
  height: Dp = 128.dp,
) {
  // 绘制 lambda 不是 @Composable:配色先读好
  val gridColor = AppTheme.colors.chatListDivider
  val dimColor = accent.copy(alpha = 0.32f)
  val currentOnSelect by rememberUpdatedState(onSelect)
  Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().height(height)) {
      BarAxisLabels(yLabels)
      Canvas(
        Modifier
          .weight(1f)
          .fillMaxHeight()
          .padding(vertical = 2.dp)
          .pointerInput(values.size) {
            detectTapGestures { offset ->
              if (values.isNotEmpty() && size.width > 0) {
                val step = size.width.toFloat() / values.size
                currentOnSelect((offset.x / step).toInt().coerceIn(0, values.lastIndex))
              }
            }
          }
      ) {
        drawGrid(height = size.height, color = gridColor)
        val max = values.maxOrNull() ?: 0f
        if (max <= 0f || values.isEmpty()) return@Canvas
        val step = size.width / values.size
        val barWidth = (step * 0.52f).coerceAtLeast(2.dp.toPx())
        values.forEachIndexed { index, value ->
          val ratio = (value / max).coerceIn(0f, 1f)
          val barHeight = (ratio * size.height).coerceAtLeast(if (value > 0f) 2.dp.toPx() else 0f)
          if (barHeight <= 0f) return@forEachIndexed
          val left = index * step + (step - barWidth) / 2f
          val selected = selectedIndex == index
          drawRoundRect(
            color = if (selected || selectedIndex == null) accent else dimColor,
            topLeft = Offset(left, size.height - barHeight),
            size = Size(barWidth, barHeight),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
          )
        }
      }
    }
    if (labels.isNotEmpty()) {
      Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        // 与图区左对齐:先让出纵轴那一条
        Box(Modifier.width(Y_AXIS_WIDTH))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
          val shown = listOfNotNull(
            labels.firstOrNull(),
            labels.getOrNull(labels.size / 2).takeIf { labels.size > 2 },
            labels.lastOrNull(),
          )
          shown.forEach { label ->
            Text(
              label,
              fontSize = 9.sp,
              color = AppTheme.colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Clip,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun BarAxisLabels(labels: List<String>) {
  Column(
    Modifier
      .width(Y_AXIS_WIDTH)
      .fillMaxHeight()
      .padding(vertical = 2.dp),
    verticalArrangement = Arrangement.SpaceBetween,
    horizontalAlignment = Alignment.Start,
  ) {
    labels.forEach { label ->
      Text(
        label,
        fontSize = 9.sp,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Clip,
      )
    }
  }
}
