package com.reimei.intersect.ui.usage.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/** 统一的卡片外壳:白底(暗色下是深灰)+ 细边 + 圆角。 */
@Composable
internal fun UsageCard(
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val shape = RoundedCornerShape(14.dp)
  Column(
    modifier
      .fillMaxWidth()
      .padding(top = 10.dp)
      .clip(shape)
      .background(AppTheme.colors.listItem)
      .border(1.dp, AppTheme.colors.chatListDivider, shape)
      .padding(horizontal = 14.dp, vertical = 13.dp),
    content = content,
  )
}

@Composable
internal fun CardTitle(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
      title,
      Modifier.weight(1f),
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.textPrimary,
    )
    trailing()
  }
}

/** 小胶囊:连续天数这类附注信息。 */
@Composable
internal fun InfoChip(text: String) {
  Text(
    text,
    Modifier
      .clip(RoundedCornerShape(50))
      .background(AppTheme.colors.background)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    fontSize = 10.sp,
    color = AppTheme.colors.textSecondary,
    maxLines = 1,
  )
}

@Composable
internal fun RowDivider() {
  Box(
    Modifier
      .fillMaxWidth()
      .height(1.dp)
      .background(AppTheme.colors.chatListDivider)
  )
}

/** 设置面板里的一行:标题 + 右侧值 + 箭头。 */
@Composable
internal fun SettingsRow(
  title: String,
  value: String,
  hint: String? = null,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(title, Modifier.weight(1f), fontSize = 13.sp, color = AppTheme.colors.textPrimary)
    if (hint != null) {
      Text(hint, fontSize = 10.sp, color = AppTheme.colors.textSecondary)
      Spacer(Modifier.width(6.dp))
    }
    Text(
      value,
      fontSize = 12.sp,
      color = AppTheme.colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.width(6.dp))
    Icon(
      painterResource(R.drawable.ui_chevron_right),
      contentDescription = null,
      Modifier.size(12.dp),
      tint = AppTheme.colors.more,
    )
  }
}

/** 「标签 : 值」的一行,详情面板里大量复用。 */
@Composable
internal fun UsageKeyValue(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  highlight: Boolean = false,
) {
  Row(modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
    Text(label, Modifier.width(76.dp), fontSize = 11.sp, color = AppTheme.colors.textSecondary)
    Text(
      value,
      Modifier.weight(1f),
      fontSize = 11.sp,
      color = if (highlight) AppTheme.colors.iconCurrent else AppTheme.colors.textPrimary,
    )
  }
}
