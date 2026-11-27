package com.reimei.intersect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reimei.intersect.data.world.Space
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.theme.AppTheme

/**
 * 空间管理器页:顶部是「当前在哪」,中间是空间拓扑清单,底部固定一个「添加空间」。
 *
 * 三件事都能在这里做(对应模块 2.2 的两个能力 + 拓扑维护):
 * - 点任意一行 → 把那个空间设为当前地点([com.reimei.intersect.data.world.SpaceManager.changeLocation]);
 * - 行内「− / +」→ 改这个空间的随行人数([com.reimei.intersect.data.world.SpaceManager.updateFollowers]);
 * - 「删除」→ 从清单里移除(**不动当前地点**:与 [com.reimei.intersect.data.world.SpaceManager.remove]
 *   同一个语义,当前空间被删掉时只是「当前地点不再对应任何已登记空间」)。
 *
 * 当前地点用的是 [currentName] 而不是 `spaces.firstOrNull { it.current }`:当前地点由世界状态
 * ([com.reimei.intersect.data.world.WorldStore])持有,可能指向一个还没登记进清单的名字
 * (导演指令 `<*废弃医院>` 第一次出现时就是这样,那边会自动登记,这边也不需要假装它不存在)。
 */
@Composable
fun SpaceManagerPage(
  modifier: Modifier = Modifier,
  spaces: List<Space>,
  currentName: String,
  onBack: () -> Unit,
  onAdd: () -> Unit,
  onSelect: (Space) -> Unit,
  onFollowers: (Space, Int) -> Unit,
  onDelete: (Space) -> Unit,
) {
  BackHandler { onBack() }

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    TitleBar(title = "空间管理器", onBack = onBack)
    CurrentLocationBar(currentName)
    Box(
      Modifier
        .weight(1f)
        .fillMaxWidth()
    ) {
      if (spaces.isEmpty()) {
        EmptySpaceHint()
      } else {
        LazyColumn(
          Modifier.fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
        ) {
          items(spaces, key = { it.id }) { space ->
            SpaceRow(
              space = space,
              isCurrent = space.name == currentName,
              onSelect = { onSelect(space) },
              onFollowers = { delta -> onFollowers(space, delta) },
              onDelete = { onDelete(space) },
            )
            Spacer(Modifier.height(8.dp))
          }
        }
      }
    }
    AddSpaceButton(onClick = onAdd)
  }
}

/** 顶部的「当前地点」:世界状态里的那个名字,为空时明说还没定。 */
@Composable
private fun CurrentLocationBar(currentName: String) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(AppTheme.colors.listItem)
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text("当前地点", fontSize = 14.sp, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.width(12.dp))
    Text(
      currentName.ifBlank { "还没有设定" },
      Modifier.weight(1f),
      fontSize = 15.sp,
      color = AppTheme.colors.textPrimary,
      textAlign = TextAlign.End,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun EmptySpaceHint() {
  Column(
    Modifier
      .fillMaxSize()
      .padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center
  ) {
    Text("还没有登记空间", fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    Spacer(Modifier.height(8.dp))
    Text(
      "对话里用 <*地点名> 改地点时会自动登记,也可以在这里先建好",
      fontSize = 12.sp,
      color = AppTheme.colors.textSecondary,
      textAlign = TextAlign.Center
    )
  }
}

@Composable
private fun SpaceRow(
  space: Space,
  isCurrent: Boolean,
  onSelect: () -> Unit,
  onFollowers: (Int) -> Unit,
  onDelete: () -> Unit,
) {
  var confirmDelete by remember { mutableStateOf(false) }

  Row(
    Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      // 整行可点:点一下就把这里设为当前地点(与清单里的「当前」标记同一件事)
      .background(AppTheme.colors.listItem)
      .clickable(onClick = onSelect)
      .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          space.name,
          fontSize = 16.sp,
          color = AppTheme.colors.textPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (isCurrent) {
          Spacer(Modifier.width(6.dp))
          Text(
            "当前",
            Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(AppTheme.colors.iconCurrent)
              .padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.sp,
            color = AppTheme.colors.listItem
          )
        }
      }
      if (space.description.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
          space.description,
          fontSize = 12.sp,
          color = AppTheme.colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
      Spacer(Modifier.height(6.dp))
      FollowersStepper(followers = space.followers, onStep = onFollowers)
    }
    Spacer(Modifier.width(8.dp))
    Text(
      "删除",
      Modifier
        .clickable { confirmDelete = true }
        .padding(horizontal = 8.dp, vertical = 4.dp),
      fontSize = 13.sp,
      color = AppTheme.colors.more
    )
  }

  if (confirmDelete) {
    AlertDialog(
      onDismissRequest = { confirmDelete = false },
      title = { Text("删除这个空间?", color = AppTheme.colors.textPrimary, fontSize = 16.sp) },
      text = {
        Text(
          "只把它从清单里移除,当前地点不会跟着改;要换地点点清单里的另一行。",
          fontSize = 13.sp,
          color = AppTheme.colors.textSecondary
        )
      },
      confirmButton = {
        Text(
          "删除",
          Modifier
            .clickable {
              confirmDelete = false
              onDelete()
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
          fontSize = 15.sp,
          color = AppTheme.colors.badge
        )
      },
      dismissButton = {
        Text(
          "取消",
          Modifier
            .clickable { confirmDelete = false }
            .padding(horizontal = 8.dp, vertical = 4.dp),
          fontSize = 15.sp,
          color = AppTheme.colors.textSecondary
        )
      }
    )
  }
}

/** 随行人数步进器:数字只进界面,注入给模型的文字不带阿拉伯数字。 */
@Composable
private fun FollowersStepper(followers: Int, onStep: (Int) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text("随行", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.width(8.dp))
    StepButton("−", enabled = followers > 0) { onStep(-1) }
    Text(
      "$followers 人",
      Modifier.width(44.dp),
      fontSize = 13.sp,
      color = AppTheme.colors.textPrimary,
      textAlign = TextAlign.Center
    )
    StepButton("+", enabled = true) { onStep(1) }
  }
}

@Composable
private fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
  Box(
    Modifier
      .size(24.dp)
      .clip(CircleShape)
      .background(AppTheme.colors.textFieldBackground)
      .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
    contentAlignment = Alignment.Center
  ) {
    Text(
      label,
      fontSize = 14.sp,
      color = if (enabled) AppTheme.colors.textPrimary else AppTheme.colors.more
    )
  }
}

@Composable
private fun AddSpaceButton(onClick: () -> Unit) {
  Box(
    Modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = 12.dp, vertical = 12.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(AppTheme.colors.iconCurrent)
      .clickable(onClick = onClick)
      .padding(vertical = 13.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      "添加空间",
      fontSize = 16.sp,
      fontWeight = FontWeight.Medium,
      color = AppTheme.colors.listItem
    )
  }
}

/**
 * 添加空间页:名称 + 描述,随行人数默认零(进清单后用行内「− / +」改)。
 *
 * 名称必填:它是「当前地点」与导演指令 `<*地点名>` 的匹配依据。
 *
 * [onSave] 返回 false 表示**没存进去**(典型是已有同名空间):此时页面不关,就在名称下方标一句,
 * 否则用户只会看到「点完成什么都没发生」。
 */
@Composable
fun AddSpacePage(
  modifier: Modifier = Modifier,
  onBack: () -> Unit,
  onSave: (name: String, description: String) -> Boolean,
) {
  BackHandler { onBack() }

  var name by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }
  val trimmedName = name.trim()
  val canSave = trimmedName.isNotEmpty()

  Column(
    modifier
      .fillMaxSize()
      .blockTouchesThrough()
      .background(AppTheme.colors.background)
  ) {
    EditTopBar(
      title = "添加空间",
      actionText = "完成",
      actionEnabled = canSave,
      onBack = onBack,
      onAction = {
        if (!canSave) return@EditTopBar
        error = if (onSave(trimmedName, description.trim())) null else "已有同名空间"
      }
    )

    Column(
      Modifier
        .fillMaxSize()
        .imePadding()
        .verticalScroll(rememberScrollState())
    ) {
      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(AppTheme.colors.listItem)
      ) {
        SpaceNameField(value = name, onValueChange = {
          name = it
          // 改了名字就把上一次的错误提示收起来
          error = null
        })
        if (error != null) {
          Text(
            error!!,
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            fontSize = 12.sp,
            color = AppTheme.colors.badge
          )
        }
        SpaceFormDivider()
        SpaceDescriptionField(value = description, onValueChange = { description = it })
      }
    }
  }
}

@Composable
private fun SpaceNameField(value: String, onValueChange: (String) -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text("名称", Modifier.width(64.dp), fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      modifier = Modifier.weight(1f),
      textStyle = TextStyle(
        fontSize = 16.sp,
        color = AppTheme.colors.textPrimary,
        textAlign = TextAlign.End
      ),
      singleLine = true,
      cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
    )
  }
}

@Composable
private fun SpaceDescriptionField(value: String, onValueChange: (String) -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 12.dp)
  ) {
    Text("描述", fontSize = 16.sp, color = AppTheme.colors.textPrimary)
    Spacer(Modifier.height(8.dp))
    Box(
      Modifier
        .fillMaxWidth()
        .heightIn(min = 96.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(AppTheme.colors.textFieldBackground)
        .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
      if (value.isEmpty()) {
        Text("可留空,记一句这个空间的样子", fontSize = 14.sp, color = AppTheme.colors.more)
      }
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontSize = 14.sp, color = AppTheme.colors.textPrimary),
        cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default)
      )
    }
  }
}

@Composable
private fun SpaceFormDivider() {
  Box(
    Modifier
      .fillMaxWidth()
      .padding(start = 16.dp)
      .height(1.dp)
      .background(AppTheme.colors.chatListDivider)
  )
}
