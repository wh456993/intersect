package com.reimei.intersect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 气泡里的「深度思考」块:一行标题 + 可折叠的思考正文。
 *
 * 默认是**收起**的(设置里的深度思考选项叫「自动折叠」):一轮回复再长,思考过程也不该把正文
 * 挤出屏幕;想看的人点一下标题就展开,再点收起。
 *
 * 展开状态只记在这一次组合里(键是这段思考文本):换个会话 / 重启之后一律回到收起,
 * 不会出现「上次展开的那条还敞着」。想完全不打印思考内容时由调用方整块跳过
 * (见 [com.reimei.intersect.data.ThinkingSetting])。
 *
 * 两处用它:主聊天([ConversationPage])与开发者控制台([DevConsolePage])——两边样式一致,
 * 只是控制台是调试窗口,不看设置里的那个开关,收到的思考链一律显示。
 */
@Composable
internal fun ThinkingBlock(text: String) {
  var expanded by remember(text) { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier
        .clip(RoundedCornerShape(4.dp))
        .clickable { expanded = !expanded }
        .padding(vertical = 2.dp, horizontal = 2.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        if (expanded) "收起深度思考" else "深度思考",
        fontSize = 12.sp,
        color = AppTheme.colors.textSecondary
      )
      // 小三角:收起时朝下、展开时朝上,和标题一起表明可点
      Text(
        if (expanded) "▴" else "▾",
        Modifier.padding(start = 4.dp),
        fontSize = 10.sp,
        color = AppTheme.colors.textSecondary
      )
    }
    if (expanded) {
      Text(
        text,
        Modifier.padding(top = 4.dp),
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = AppTheme.colors.textSecondary
      )
    }
    // 与正文之间的淡分隔线:收起时也留着,一眼看出上面这块不是回复正文
    Box(
      Modifier
        .fillMaxWidth()
        .padding(top = 6.dp)
        .height(0.5.dp)
        .background(AppTheme.colors.chatListDivider)
    )
  }
}
