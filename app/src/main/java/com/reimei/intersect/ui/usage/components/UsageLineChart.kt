package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import kotlin.math.roundToInt

/** 纵轴标签占的宽度:所有图共用,横轴标签才能和图区对齐。 */
internal val Y_AXIS_WIDTH = 40.dp

/** 一条序列:名称 + 每点数值 + 颜色。多序列共用同一个纵轴最大值。 */
internal data class UsageSeries(
  val label: String,
  val values: List<Float>,
  val color: Color,
  val lineStyle: Int = 0,
)

/**
 * 折线图(总览 / 趋势 / 活跃记录用)。
 *
 * 纵轴三条虚线刻度 + 左侧标签;多序列各画一条;点一下选中最近的数据点
 * (选中处画一条竖虚线 + 加粗圆点),配合页面的数值说明就能精确读数。
 *
 * 点太多时不画每个点的小圆(会糊成一条粗线),只保留选中点与最后一个点。
 */
@Composable
internal fun UsageLineChart(
  series: List<UsageSeries>,
  yLabels: List<String>,
  modifier: Modifier = Modifier,
  height: Dp = 128.dp,
  xLabels: List<String> = emptyList(),
  selectedIndex: Int? = null,
  onSelect: ((Int) -> Unit)? = null,
) {
  // Canvas 的绘制 lambda 不是 @Composable,颜色必须先在这里读好
  val gridColor = AppTheme.colors.chatListDivider
  val selectLineColor = AppTheme.colors.textSecondary
  val holeColor = AppTheme.colors.listItem
  val pointCount = series.maxOfOrNull { it.values.size } ?: 0
  val currentOnSelect by rememberUpdatedState(onSelect)
  Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().height(height)) {
      AxisLabels(yLabels)
      Canvas(
        Modifier
          .weight(1f)
          .fillMaxHeight()
          .padding(vertical = 2.dp)
          .then(
            if (onSelect == null || pointCount == 0) {
              Modifier
            } else {
              Modifier.pointerInput(pointCount) {
                detectTapGestures { offset ->
                  if (size.width <= 0) return@detectTapGestures
                  val index = if (pointCount > 1) {
                    val step = size.width.toFloat() / (pointCount - 1)
                    (offset.x / step).roundToInt()
                  } else {
                    0
                  }
                  currentOnSelect?.invoke(index.coerceIn(0, pointCount - 1))
                }
              }
            }
          )
      ) {
        drawGrid(height = size.height, color = gridColor)
        if (pointCount == 0) return@Canvas
        val max = (series.flatMap { it.values }.maxOrNull() ?: 0f).let { if (it > 0f) it else 1f }
        val stepX = if (pointCount > 1) size.width / (pointCount - 1) else 0f
        fun xOf(index: Int): Float = if (pointCount > 1) index * stepX else size.width / 2f

        selectedIndex?.let { index ->
          if (index in 0 until pointCount) {
            drawLine(
              color = selectLineColor,
              start = Offset(xOf(index), 0f),
              end = Offset(xOf(index), size.height),
              strokeWidth = 1f,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()), 0f),
            )
          }
        }

        series.forEach { line ->
          if (line.values.isEmpty()) return@forEach
          val points = line.values.mapIndexed { index, value ->
            Offset(xOf(index), size.height - (value / max).coerceIn(0f, 1f) * size.height)
          }
          if (points.size > 1) {
            val path = Path().apply {
              moveTo(points.first().x, points.first().y)
              points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(
              path = path,
              color = line.color,
              style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, pathEffect = lineDash(line.lineStyle, 1.dp.toPx())),
            )
          }
          if (points.size <= DOTS_LIMIT) {
            points.forEach { drawCircle(color = line.color, radius = 2.dp.toPx(), center = it) }
          } else {
            // 点太多只标最后一个,保证「最新一条」可读
            drawCircle(color = line.color, radius = 2.4.dp.toPx(), center = points.last())
          }
          // 选中点:无论点多密都画出来,否则「点了一下却看不出点在哪」
          val index = selectedIndex
          if (index != null && index in points.indices) {
            drawCircle(color = line.color, radius = 3.6.dp.toPx(), center = points[index])
            drawCircle(color = holeColor, radius = 1.6.dp.toPx(), center = points[index])
          }
        }
      }
    }
    if (xLabels.isNotEmpty()) {
      Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        // 与图区左对齐:先让出纵轴那一条
        Box(Modifier.width(Y_AXIS_WIDTH))
        BoxWithConstraints(Modifier.weight(1f).height(16.dp)) {
          val labelWidth = 48.dp.coerceAtMost(maxWidth)
          axisLabelIndices(xLabels.size).forEach { index ->
            val fraction = if (xLabels.size == 1) 0.5f else index.toFloat() / (xLabels.size - 1)
            val left = (maxWidth * fraction - labelWidth / 2).coerceIn(0.dp, maxWidth - labelWidth)
            Text(
              xLabels[index], modifier = Modifier.offset(x = left).width(labelWidth),
              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
              fontSize = 9.sp, color = AppTheme.colors.textSecondary,
              maxLines = 1, overflow = TextOverflow.Clip,
            )
          }
        }
      }
    }
  }
}

internal fun axisLabelIndices(count: Int): List<Int> = when {
  count <= 0 -> emptyList()
  count == 1 -> listOf(0)
  count == 2 -> listOf(0, 1)
  else -> listOf(0, count / 2, count - 1)
}

private fun lineDash(style: Int, unit: Float): PathEffect? =
  if (style <= 0) null else PathEffect.dashPathEffect(floatArrayOf((style * 3 + 2) * unit, 3 * unit), 0f)

/** 图例一行:色点 + 名称 + 数值。 */
@Composable
internal fun UsageLegendRow(
  color: Color,
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  lineStyle: Int? = null,
) {
  Row(
    modifier.fillMaxWidth().padding(vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (lineStyle == null) {
      Box(Modifier.size(8.dp).clip(CircleShape).background(color))
    } else {
      Canvas(Modifier.width(24.dp).height(8.dp)) {
        drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2),
          strokeWidth = 1.8.dp.toPx(), pathEffect = lineDash(lineStyle, 1.dp.toPx()))
      }
    }
    Box(Modifier.width(6.dp))
    Text(label, Modifier.weight(1f), fontSize = 11.sp, color = AppTheme.colors.textSecondary, maxLines = 1)
    Text(value, fontSize = 11.sp, color = AppTheme.colors.textPrimary, maxLines = 1)
  }
}

/** 纵轴标签:上 / 中 / 下,与三条虚线对齐。 */
@Composable
internal fun AxisLabels(labels: List<String>) {
  BoxWithConstraints(Modifier.width(Y_AXIS_WIDTH).fillMaxHeight().padding(vertical = 2.dp)) {
    val labelHeight = 12.dp.coerceAtMost(maxHeight)
    labels.forEachIndexed { index, label ->
      val fraction = if (labels.size == 1) 0.5f else index.toFloat() / (labels.size - 1)
      val top = (maxHeight * fraction - labelHeight / 2).coerceIn(0.dp, maxHeight - labelHeight)
      Text(
        label,
        modifier = Modifier.offset(y = top).height(labelHeight),
        fontSize = 9.sp,
        color = AppTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Clip,
      )
    }
  }
}

/**
 * 坐标系:左纵轴 + 底横轴画实线,中线留一条虚线。
 *
 * 稿子里的坐标系就是一个「L 形轴 + 一条参考线」。把 0 基线画成实线之后,
 * 「这条折线离 0 有多远」不用再靠数虚线猜。
 */
internal fun DrawScope.drawGrid(height: Float, color: Color) {
  val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
  // 中线只作参考,虚线不与折线抢
  drawLine(
    color = color,
    start = Offset(0f, height / 2f),
    end = Offset(size.width, height / 2f),
    strokeWidth = 1f,
    pathEffect = dash,
  )
  // 左纵轴与底横轴:实线
  drawLine(color = color, start = Offset(0f, 0f), end = Offset(0f, height), strokeWidth = 1f)
  drawLine(color = color, start = Offset(0f, height), end = Offset(size.width, height), strokeWidth = 1f)
}

/** 超过这个点数就不画数据点(点数 × 2dp 会连成一条粗线)。 */
private const val DOTS_LIMIT = 45
