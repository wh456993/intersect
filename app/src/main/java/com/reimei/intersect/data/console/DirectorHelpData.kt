package com.reimei.intersect.data.console

/**
 * 一条指令说明(帮助表里的卡片/行)。
 *
 * 四个字段对应界面上一行的四块内容:指令名、语法模板、示例、一句话说明。
 * [example] 不是给人看的装饰:点一下那一行,填进输入框的就是它,所以它**必须**能被
 * [DirectorConsole.parse] 解析成功(单测 [com.reimei.intersect.data.console.DirectorHelpDataTest]
 * 对每一条都跑了一遍)。[syntax] 里的占位词(「分钟数」「地点名」)不能直接发出去,
 * 只用来告诉用户该把什么填进尖括号里。
 *
 * @property command 指令名,一行一个,给人看的分类标签
 * @property syntax 语法模板,尖括号是唯一的结构标记,里面是占位词
 * @property example 可以直接发出去的完整示例(点击这一行时填进输入框的文本)
 * @property description 一句话说明这条指令做什么
 */
data class CommandHelpItem(
  val command: String,
  val syntax: String,
  val example: String,
  val description: String,
)

/**
 * 指令帮助的数据源(纯数据,没有 Compose 依赖,可单测)。
 *
 * 覆盖 [DirectorConsole] 支持的全部伪指令。新增一种指令时**两处一起改**:这里加一行,
 * [DirectorConsole] 加一个分支;漏了这里只是帮助表里看不见,漏了解析器则示例解析不出来
 * (单测会拦住)。
 *
 * 顺序就是界面上的顺序:按用户最常用的排(时间 / 地点 / 物品在前,变量在后)。
 */
object DirectorHelpData {

  val items: List<CommandHelpItem> = listOf(
    CommandHelpItem(
      command = "时间推进",
      syntax = "<#分钟数>",
      example = "<#30>",
      description = "快进时间。数字后面可以跟 分钟 / 小时 / 天,如 <#2小时>",
    ),
    CommandHelpItem(
      command = "地点修改",
      syntax = "<*地点名>",
      example = "<*废弃医院>",
      description = "强制移动到指定地点",
    ),
    CommandHelpItem(
      command = "物品引用",
      syntax = "<[物品名]>",
      example = "<[急救包]>",
      description = "将物品加入上下文或从背包提取",
    ),
    CommandHelpItem(
      command = "角色调用",
      syntax = "<@, 角色名>",
      example = "<@, 商人>",
      description = "手动拉入NPC(预留)",
    ),
    CommandHelpItem(
      command = "数值变量",
      syntax = "<VN+数值=数量>",
      example = "<VN+数值=3>",
      description = "给变量记一个数,比如好感、天数",
    ),
    CommandHelpItem(
      command = "时间变量",
      syntax = "<VN+时间=物品>",
      example = "<VN+时间=2个面包>",
      description = "把一段时间或物品数量记进变量",
    ),
  )

  /** 按指令名查一条(界面不用,给测试与将来的过滤/搜索留的入口)。 */
  fun find(command: String): CommandHelpItem? = items.firstOrNull { it.command == command }
}
