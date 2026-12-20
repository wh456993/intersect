package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.UiScaleSetting
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme
import kotlin.math.roundToInt

/**
 * 界面缩放页(「设置 → 调整界面」)。
 *
 * 上面一块**示例聊天窗口**,底部**固定**一块档位滑块:
 * - 示例用的是真实气泡色与真实圆角,文字也走同一条渲染路径,所以它就是缩放的所见即所得 ——
 *   拖动滑块时这块示例立刻按新档位重排;
 * - 档位是离散的(80% ~ 120%,每档 4%,共 11 档),出厂值 100% 落在正中:滑块两端标注上下限,
 *   中间不画刻度 —— 11 条刻度会把滑块糊成一片,当前值看右上角就够了;
 * - 滑块控件本身**不参与缩放**,永远是 100% 档的大小(见 [baseDensity]),而且钉在页面底部;
 * - **拖动只重渲染这一页**(U4):拖动中改的只是本页的局部 state [preview],再用本页局部的
 *   `CompositionLocalProvider(LocalDensity ...)` 把这一页的示例按新比例画出来,MainActivity 那层
 *   全局缩放(已提交比例 [UiScaleSetting.index])一动不动 —— 整棵界面树不重组;
 * - 松手才落盘一次(写的是「待生效」比例,[UiScaleSetting.setPending]);离开页面
 *   (返回键 / 组合销毁)才把待生效抬升成全局生效([UiScaleSetting.commitPending]),
 *   那时才有一次全局重组。
 *
 * 之所以做成二级页而不是设置页里的就地浮层:这里要摆一块示例,浮层塞不下;
 * 而缩放这种事「先看一眼再决定」比「选个数字」重要得多。
 */
@Composable
fun UiScalePage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit
) {
  val context = LocalContext.current
  val haptics = LocalHapticFeedback.current
  // 本页的预览档位:进来时先看待生效值(上次松手后没走完离开流程的情况),否则看已提交值
  var preview by remember {
    mutableStateOf(
      UiScaleSetting.pendingIndex.takeIf { it != UiScaleSetting.NO_PENDING } ?: UiScaleSetting.index
    )
  }
  // 拖动中的连续位置:null = 没在拖,显示吸附后的档位
  var dragPosition by remember { mutableStateOf<Float?>(null) }

  // 离开页面:先把待生效抬升为全局生效,再退出去(返回键与顶栏返回走同一条路)
  val leave: () -> Unit = {
    UiScaleSetting.commitPending(context)
    onBack()
  }
  BackHandler { leave() }
  // 组合销毁(被外层直接移除、返回手势等任何路径)也要提交,不能把待生效留在盘上不生效
  DisposableEffect(Unit) {
    onDispose { UiScaleSetting.commitPending(context) }
  }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "调整界面", onBack = leave)

    // 本页预览的 density:全局已提交比例 → 本页预览比例(只影响这一块,不影响别处)
    val current = LocalDensity.current
    val committedFactor = UiScaleSetting.factor
    val previewFactor = UiScaleSetting.factorOf(preview)
    val previewDensity = remember(current.density, current.fontScale, committedFactor, previewFactor) {
      Density(
        current.density / committedFactor * previewFactor,
        current.fontScale / committedFactor * previewFactor,
      )
    }

    // 上下两块分开摆:上面只放示例,吃掉全部剩余高度;滑块单独钉在底部。
    // 这样换档位时示例怎么涨缩,滑块的**位置都不会上下跳** —— 否则拖动时手指下的滑块
    // 会自己挪走,选档变成追着点。
    CompositionLocalProvider(LocalDensity provides previewDensity) {
      Column(
        Modifier
          .fillMaxWidth()
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 12.dp)
      ) {
        // ---- 示例聊天窗口 ----
        Column(
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(AppTheme.colors.chatPage)
            .padding(vertical = 8.dp)
        ) {
          ScalePreviewBubble(mine = false, text = "今天的天气真不错,要不要一起出去走走?")
          ScalePreviewBubble(mine = true, text = "好啊,等我把手上的事做完。")
          ScalePreviewBubble(mine = false, text = "那我先去楼下等你。", time = "14:32")
        }
      }
    }

    // ---- 档位滑块(固定在页面底部) ----
    // 整块控件钉在**基线 density**上:滑块(拇指球、轨道、刻度)不跟着档位涨缩,
    // 始终是 100% 那一档的大小。不然调到 120% 时拇指球会变成一颗大圆饼、调到 80% 又
    // 细得捏不住,拖起来非常别扭 —— 要看的缩放效果由上面那块示例聊天窗口负责。
    CompositionLocalProvider(LocalDensity provides baseDensity()) {
      Column(
        Modifier
          .fillMaxWidth()
          .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 20.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
          .padding(horizontal = 16.dp, vertical = 14.dp)
      ) {
        Row(
          Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            "界面缩放",
            Modifier.weight(1f),
            fontSize = 16.sp,
            color = AppTheme.colors.textPrimary
          )
          Text(
            "${UiScaleSetting.percentOf(preview)}%",
            fontSize = 14.sp,
            color = AppTheme.colors.iconCurrent
          )
        }
        Spacer(Modifier.height(4.dp))
        Slider(
          // 拖动中显示**连续位置**,松手才回落到吸附后的档位:[steps] 会在拖动时就把 value
          // 吸到档位上,手指与 thumb 因此脱节,滑起来像黏住一样。这里不传 steps,自己吸附。
          value = dragPosition ?: preview.toFloat(),
          onValueChange = { raw ->
            dragPosition = raw
            val snapped = raw.roundToInt()
            // 只改本页局部 state:拖动中不碰全局缩放,也不落盘
            if (snapped != preview) {
              preview = snapped
              // 少了 steps 的机械顿感,用一次轻触觉补回「一格一格」的手感
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
          },
          onValueChangeFinished = {
            dragPosition = null
            // 松手只写一次盘:写的是「待生效」比例,离开页面才全局生效
            UiScaleSetting.setPending(context, preview)
          },
          valueRange = 0f..(UiScaleSetting.STEP_COUNT - 1).toFloat(),
          colors = SliderDefaults.colors(
            thumbColor = AppTheme.colors.iconCurrent,
            activeTrackColor = AppTheme.colors.iconCurrent,
            inactiveTrackColor = AppTheme.colors.chatListDivider
          )
        )
        Row(Modifier.fillMaxWidth()) {
          Text(
            "${UiScaleSetting.MIN_PERCENT}%",
            fontSize = 12.sp,
            color = AppTheme.colors.textSecondary
          )
          Spacer(Modifier.weight(1f))
          Text(
            "${UiScaleSetting.MAX_PERCENT}%",
            fontSize = 12.sp,
            color = AppTheme.colors.textSecondary
          )
        }
      }
    }
  }
}

/**
 * 不被界面缩放影响的那份 density —— 也就是 100% 档时的样子。
 *
 * 页面整体已经被 [com.reimei.intersect.data.UiScaleSetting] 的**已提交**系数乘过一次
 * (见 MainActivity 里对 LocalDensity 的覆盖),这里按同一系数除回去即可拿回基线,
 * 不需要另外再存一份原值。滑块控件用它做局部覆盖,做到「拖到哪一档,控件大小都不变」。
 *
 * 注意:页面里改比例的那块示例用的是另一层局部覆盖(预览比例),它只在自己那块子树里生效,
 * 这里读到的仍是全局那份,两者不会互相污染。
 */
@Composable
private fun baseDensity(): Density {
  val current = LocalDensity.current
  val scale = UiScaleSetting.factor
  return remember(current.density, current.fontScale, scale) {
    Density(current.density / scale, current.fontScale / scale)
  }
}

/**
 * 示例聊天窗口里的一条气泡。
 *
 * 刻意复刻 [com.reimei.intersect.ui.MessageItem] 的外观(4dp 圆角、20/10 内边距、同一组气泡色、
 * 自己靠右对方靠左带头像),但不带长按菜单、不带思考块、不带记忆索引 ——
 * 这里只是让人看「缩放到这一档之后对话长什么样」,不承担任何真实消息的行为。
 */
@Composable
private fun ScalePreviewBubble(
  mine: Boolean,
  text: String,
  time: String? = null
) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 8.dp, vertical = 4.dp),
    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    verticalAlignment = Alignment.Top
  ) {
    if (!mine) PreviewAvatar()
    Column(
      Modifier
        .clip(RoundedCornerShape(4.dp))
        .background(if (mine) AppTheme.colors.bubbleMe else AppTheme.colors.bubbleOthers)
        .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
      Text(
        text,
        color = if (mine) AppTheme.colors.textPrimaryMe else AppTheme.colors.textPrimary
      )
      if (time != null) {
        Text(
          time,
          Modifier.padding(top = 4.dp),
          fontSize = 10.sp,
          color = AppTheme.colors.textSecondary
        )
      }
    }
    if (mine) PreviewAvatar()
  }
}

/** 示例气泡旁边的圆头像占位:不带图片资源,免得缩放页依赖哪个角色有没有头像。 */
@Composable
private fun PreviewAvatar() {
  Box(
    Modifier
      .padding(horizontal = 8.dp)
      .size(40.dp)
      .clip(CircleShape)
      .background(AppTheme.colors.chatListDivider)
  )
}
