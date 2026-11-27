package com.reimei.intersect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.console.CommandHelpItem
import com.reimei.intersect.data.console.DirectorHelpData
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 帮助表最多占多高:再长就改成表内滚动。
 *
 * 它和输入栏共用屏幕底边那一块地方(见 [com.reimei.intersect.ui.ChatBottomBar]):
 * 上限留得够小,键盘弹起时也还能看见小半张表,不至于只剩一行。
 */
private val HELP_LIST_MAX_HEIGHT = 320.dp

/**
 * 指令帮助表:一条指令一张卡片,点一行就把它的**示例**填进输入框。
 *
 * 为什么填示例而不是语法:[CommandHelpItem.syntax] 里是「分钟数」「地点名」这类占位词,
 * 直接填进去发出去只会被当成普通聊天内容(解析失败),而示例是解析器认得的成品。
 * 用户想改的话,填进来之后再编辑那个数字/名字即可。
 *
 * 表本身是 [LazyColumn]:指令会越加越多(每加一种就加一条),滚动比压缩行高更耐得住。
 */
@Composable
fun DirectorHelpSheet(onPick: (String) -> Unit, onBack: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        "指令帮助",
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary
      )
      Spacer(Modifier.weight(1f))
      Text(
        "返回",
        Modifier
          .clip(RoundedCornerShape(8.dp))
          .clickable(onClick = onBack)
          .padding(horizontal = 8.dp, vertical = 4.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.iconCurrent
      )
    }
    Text(
      "点任意一行,示例就填进输入框",
      Modifier.padding(top = 2.dp, bottom = 6.dp),
      fontSize = 11.sp,
      color = AppTheme.colors.textSecondary
    )
    LazyColumn(
      Modifier
        .fillMaxWidth()
        .heightIn(max = HELP_LIST_MAX_HEIGHT),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      items(DirectorHelpData.items) { item -> HelpRow(item, onPick) }
    }
  }
}

/** 帮助表里的一行:指令名 + 说明一行,语法 / 示例一行。整张卡片可点(不用对准某个按钮)。 */
@Composable
private fun HelpRow(item: CommandHelpItem, onPick: (String) -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.textFieldBackground)
      .clickable { onPick(item.example) }
      .padding(horizontal = 10.dp, vertical = 8.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        item.command,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = AppTheme.colors.textPrimary,
        maxLines = 1
      )
      Spacer(Modifier.width(8.dp))
      Text(
        item.description,
        Modifier.weight(1f),
        fontSize = 11.sp,
        color = AppTheme.colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
    }
    Row(
      Modifier
        .fillMaxWidth()
        .padding(top = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("语法", fontSize = 11.sp, color = AppTheme.colors.textSecondary, maxLines = 1)
      Text(
        item.syntax,
        Modifier.padding(start = 6.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Spacer(Modifier.weight(1f))
      // 右侧这一串就是「点下去会填进输入框的东西」,用强调色标出来
      Text(
        item.example,
        Modifier.padding(start = 8.dp),
        fontSize = 12.sp,
        color = AppTheme.colors.iconCurrent,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}
