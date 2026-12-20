package com.reimei.intersect.ui.usage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reimei.intersect.data.ModelNames
import com.reimei.intersect.data.ModelPrice
import com.reimei.intersect.data.PriceConfig
import com.reimei.intersect.data.Pricing
import com.reimei.intersect.i18n.Text
import com.reimei.intersect.ui.UsageFmt
import com.reimei.intersect.ui.theme.AppTheme
import com.reimei.intersect.ui.usage.components.UsageSheetShell

/**
 * 旧口径的两个面板:导出结果弹窗 + 「单价(旧口径兼容)」。
 *
 * 它们**不是**阶段 4 的新界面,而是保留的既有功能:
 * - 导出仍然产出原来那份 `UsageSnapshot` 结构的 JSON(唯一还读 `cost: Double` 的链路);
 * - 单价面板仍然写 v1 的兼容列,阶段 3 的价格规则体系与它并行存在。
 *
 * 阶段 4 只是把入口从页面顶部挪进设置面板,行为一个字没改。
 */

/** 一次导出的结果:成功给路径与字节数,失败给原因。 */
internal data class ExportOutcome(val path: String?, val bytes: Long = 0L, val error: String? = null)

/**
 * 导出结果弹窗。
 *
 * 路径必须原样展示:导出到哪儿取决于应用有没有拿到全部文件权限,
 * 用户得知道该去哪个目录找,也要能一键复制去别的 App 里用。
 */
@Composable
internal fun UsageExportDialog(outcome: ExportOutcome, onDismiss: () -> Unit) {
  val clipboard = LocalClipboardManager.current
  val ok = outcome.path != null
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Box(
      Modifier
        .fillMaxSize()
        .background(Color(0x66000000))
        .clickable(onClick = onDismiss),
      contentAlignment = Alignment.Center
    ) {
      Column(
        Modifier
          .fillMaxWidth(0.86f)
          .clip(RoundedCornerShape(16.dp))
          .background(AppTheme.colors.listItem)
          .clickable(enabled = false) {}
          .padding(horizontal = 16.dp, vertical = 16.dp)
      ) {
        Text(
          if (ok) "已保存到本地" else "保存失败",
          fontSize = 15.sp,
          fontWeight = FontWeight.Medium,
          color = AppTheme.colors.textPrimary
        )
        Spacer(Modifier.height(8.dp))
        if (ok) {
          Spacer(Modifier.height(10.dp))
          Text(
            outcome.path.orEmpty(),
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(AppTheme.colors.background)
              .padding(horizontal = 10.dp, vertical = 9.dp),
            fontSize = 11.sp,
            color = AppTheme.colors.textPrimary
          )
          Spacer(Modifier.height(6.dp))
          Text(
            "${outcome.bytes} 字节",
            fontSize = 10.sp,
            color = AppTheme.colors.textSecondary
          )
        } else {
          Text(
            outcome.error.orEmpty(),
            fontSize = 12.sp,
            color = AppTheme.colors.badge
          )
        }
        Spacer(Modifier.height(12.dp))
        Row {
          Box(
            Modifier
              .weight(1f)
              .clip(RoundedCornerShape(10.dp))
              .background(AppTheme.colors.background)
              .clickable(onClick = onDismiss)
              .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center
          ) {
            Text("关闭", fontSize = 13.sp, color = AppTheme.colors.textPrimary)
          }
          if (ok) {
            Spacer(Modifier.width(10.dp))
            Box(
              Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(AppTheme.colors.iconCurrent)
                .clickable {
                  clipboard.setText(AnnotatedString(outcome.path.orEmpty()))
                  onDismiss()
                }
                .padding(vertical = 11.dp),
              contentAlignment = Alignment.Center
            ) {
              Text(
                "复制路径",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AppTheme.colors.listItem
              )
            }
          }
        }
      }
    }
  }
}

/**
 * 「单价(旧口径兼容)」面板:每百万 token 三项单价 + 美元汇率。
 *
 * 保留原因见文件头。新统计页的任何数字都不读它折算出的 `cost`。
 */
@Composable
internal fun UsageLegacyPriceSheet(
  config: PriceConfig,
  models: List<String>,
  onDismiss: () -> Unit,
  onSave: (config: PriceConfig, recompute: Boolean) -> Unit
) {
  // 汇率与每个模型的三项单价先写成文本再解析:输入过程中 "2." 这种中间态要能打出来
  var rateText by remember { mutableStateOf(UsageFmt.numberText(config.usdToCny)) }
  var drafts by remember {
    mutableStateOf(
      models.associateWith { name ->
        val price = config.priceOf(name)
        PriceDraft(
          UsageFmt.numberText(price.input),
          UsageFmt.numberText(price.cacheRead),
          UsageFmt.numberText(price.output)
        )
      }
    )
  }
  var recompute by remember { mutableStateOf(true) }
  val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.40f).dp

  fun draftOf(name: String): PriceDraft = drafts[name] ?: PriceDraft("0", "0", "0")

  UsageSheetShell(
    title = "单价(旧口径兼容)",
    subtitle = "每百万 token 的参考价;新统计页按阶段 3 的价格规则算钱,不读这里的折算",
    onDismiss = onDismiss,
  ) {
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("美元汇率", Modifier.width(72.dp), fontSize = 12.sp, color = AppTheme.colors.textPrimary)
      Text("1$ =", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
      Spacer(Modifier.width(6.dp))
      PriceField(
        value = rateText,
        onValueChange = { rateText = it },
        modifier = Modifier.width(70.dp)
      )
      Spacer(Modifier.width(6.dp))
      Text("元", fontSize = 12.sp, color = AppTheme.colors.textSecondary)
    }
    Spacer(Modifier.height(10.dp))
    LazyColumn(Modifier.heightIn(max = maxListHeight)) {
      items(models, key = { it }) { name ->
        val draft = draftOf(name)
        val currency = config.priceOf(name).currency
        Column(Modifier.padding(bottom = 12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              // 单价按模型 ID 存,这里显示好认的名字
              ModelNames.display(name),
              Modifier.weight(1f),
              fontSize = 12.sp,
              color = AppTheme.colors.textPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              if (currency == Pricing.CURRENCY_USD) "$/百万" else "¥/百万",
              fontSize = 10.sp,
              color = AppTheme.colors.textSecondary
            )
          }
          Spacer(Modifier.height(4.dp))
          Row {
            LabeledPriceField("输入", draft.input, Modifier.weight(1f)) {
              drafts = drafts + (name to draft.copy(input = it))
            }
            Spacer(Modifier.width(8.dp))
            LabeledPriceField("缓存读", draft.cacheRead, Modifier.weight(1f)) {
              drafts = drafts + (name to draft.copy(cacheRead = it))
            }
            Spacer(Modifier.width(8.dp))
            LabeledPriceField("输出", draft.output, Modifier.weight(1f)) {
              drafts = drafts + (name to draft.copy(output = it))
            }
          }
        }
      }
    }
    Spacer(Modifier.height(6.dp))
    Row(
      Modifier
        .fillMaxWidth()
        .clickable { recompute = !recompute }
        .padding(vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      CheckBox(checked = recompute, onCheckedChange = { recompute = it })
      Spacer(Modifier.width(8.dp))
      Text("保存时按现价重算历史费用", fontSize = 11.sp, color = AppTheme.colors.textSecondary)
    }
    Spacer(Modifier.height(10.dp))
    Row {
      Box(
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(10.dp))
          .background(AppTheme.colors.background)
          .clickable(onClick = onDismiss)
          .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
      ) {
        Text("取消", fontSize = 14.sp, color = AppTheme.colors.textPrimary)
      }
      Spacer(Modifier.width(10.dp))
      Box(
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(10.dp))
          .background(AppTheme.colors.iconCurrent)
          .clickable {
            var next = config.copy(
              usdToCny = UsageFmt.parseNumber(rateText).takeIf { it > 0.0 }
                ?: Pricing.DEFAULT_USD_TO_CNY
            )
            models.forEach { name ->
              val draft = draftOf(name)
              val old = config.priceOf(name)
              next = next.withPrice(
                name,
                ModelPrice(
                  input = UsageFmt.parseNumber(draft.input),
                  cacheRead = UsageFmt.parseNumber(draft.cacheRead),
                  output = UsageFmt.parseNumber(draft.output),
                  currency = old.currency
                )
              )
            }
            onSave(next, recompute)
          }
          .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
      ) {
        Text("保存", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AppTheme.colors.listItem)
      }
    }
  }
}

private data class PriceDraft(val input: String, val cacheRead: String, val output: String)

@Composable
private fun LabeledPriceField(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  onValueChange: (String) -> Unit
) {
  Column(modifier) {
    Text(label, fontSize = 10.sp, color = AppTheme.colors.textSecondary)
    Spacer(Modifier.height(2.dp))
    PriceField(value = value, onValueChange = onValueChange)
  }
}

@Composable
private fun PriceField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  Box(
    modifier
      .clip(RoundedCornerShape(6.dp))
      .background(AppTheme.colors.background)
      .padding(horizontal = 8.dp, vertical = 6.dp)
  ) {
    BasicTextField(
      value = value,
      onValueChange = { input ->
        // 只放行数字与一个小数点:单价框里输中文没有意义
        if (input.count { it == '.' } <= 1 && input.all { it.isDigit() || it == '.' }) {
          onValueChange(input)
        }
      },
      modifier = Modifier.fillMaxWidth(),
      textStyle = TextStyle(fontSize = 13.sp, color = AppTheme.colors.textPrimary),
      singleLine = true,
      cursorBrush = SolidColor(AppTheme.colors.iconCurrent),
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Decimal,
        imeAction = ImeAction.Done
      )
    )
  }
}

/** 自绘勾选框:只需要一个小方框,不引 Material 的 Checkbox(它在暗色下对比度偏低)。 */
@Composable
private fun CheckBox(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
  Box(
    Modifier
      .size(18.dp)
      .clip(RoundedCornerShape(4.dp))
      .background(if (checked) AppTheme.colors.iconCurrent else AppTheme.colors.chatListDivider)
      .clickable { onCheckedChange(!checked) },
    contentAlignment = Alignment.Center
  ) {
    if (checked) Text("✓", fontSize = 11.sp, color = AppTheme.colors.listItem)
  }
}
