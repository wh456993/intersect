package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 排行里的一行。
 *
 * [amountLines] 是**已经格式化好的分币种金额**(`¥ 12.80`、`$ 1.90` 各一行):
 * 金额不能在这里合成一个数,币种不同不能相加(决策 2)。
 */
internal data class UsageRankRow(
  val key: String,
  val name: String,
  val tokens: Long,
  val amountLines: List<String> = emptyList(),
  /** 这些请求里没算出费用的条数(不是 0 元,是「没有金额」)。 */
  val unestimated: Long = 0L,
  /** 历史数据里连计价状态都没有的条数。 */
  val unknownPricing: Long = 0L,
  /** 非空时覆盖默认 Token 占比;未知金额可传 0 并通过文案说明。 */
  val barFraction: Float? = null,
)

/**
 * 紧凑排行列表:名称 + Token + 占比条 + 分币种金额。
 *
 * 占比条按 [maxValue] 归一(不是按总和):排行里最想知道的是「谁是第一、差多少」,
 * 按总和的条在长尾数据里全都短得看不见。
 */
@Composable
internal fun UsageRankList(
  rows: List<UsageRankRow>,
  maxValue: Long,
  modifier: Modifier = Modifier,
  onClick: ((String) -> Unit)? = null,
) {
  val accent = AppTheme.colors.iconCurrent
  val track = AppTheme.colors.background
  val base = shareBase(maxValue)
  Column(modifier.fillMaxWidth()) {
    rows.forEach { row ->
      val fraction = (row.barFraction ?: (row.tokens.toFloat() / base.toFloat())).coerceIn(0f, 1f)
      Column(
        Modifier
          .fillMaxWidth()
          .then(if (onClick == null) Modifier else Modifier.clickable { onClick(row.key) })
          .padding(vertical = 7.dp)
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            row.name,
            Modifier.weight(1f),
            fontSize = UsageText.body,
            color = AppTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.width(8.dp))
          Text(
            com.reimei.intersect.ui.UsageFmt.tokens(row.tokens),
            fontSize = UsageText.body,
            fontWeight = FontWeight.Medium,
            color = AppTheme.colors.textPrimary,
            maxLines = 1,
          )
        }
        Spacer(Modifier.height(5.dp))
        Box(
          Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(track)
        ) {
          Box(
            Modifier
              .fillMaxWidth(fraction)
              .height(3.dp)
              .clip(RoundedCornerShape(2.dp))
              .background(accent)
          )
        }
        val notes = buildList {
          addAll(row.amountLines)
          if (row.unestimated > 0L) add("未估算 ${row.unestimated} 条")
          if (row.unknownPricing > 0L) add("历史数据无价格 ${row.unknownPricing} 条")
        }
        if (notes.isNotEmpty()) {
          Spacer(Modifier.height(3.dp))
          Text(
            notes.joinToString(" · "),
            fontSize = UsageText.tiny,
            color = AppTheme.colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

/** 排行空状态:不说「0」,直接说这段时间没有记录。 */
@Composable
internal fun UsageRankEmpty(text: String = "这段时间没有记录") {
  Text(
    text,
    Modifier.fillMaxWidth().padding(vertical = 10.dp),
    fontSize = UsageText.meta,
    color = AppTheme.colors.textSecondary,
  )
}
