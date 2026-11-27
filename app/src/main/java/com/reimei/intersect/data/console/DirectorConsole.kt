package com.reimei.intersect.data.console

/**
 * 模块 3.1 —— 导演指令(尖括号语法)的语义单元。
 *
 * 与 [com.reimei.intersect.data.time.DirectorCommand] 的区别:那个是**剧情时钟**的写入指令
 * (`/time align|advance|set`,要过权限与事务);这个来自**聊天输入框**,是导演随手打的一句
 * `<...>`,改的是世界状态(时间快进 / 引用物品 / 换地点 / 调角色 / 变量计算),
 * 被拦截后不进网络、只在本地生效。
 */
sealed class ConsoleCommand {

  /** 给 System 通知用的中文描述(不带方括号,由调用方套 `[导演模式:...]`)。 */
  abstract fun describe(): String

  /** 快进时间:`快进时间 <#30>` / `<#2小时>`。 */
  data class AdvanceTime(val minutes: Int) : ConsoleCommand() {
    override fun describe(): String = "时间快进 ${minutes} 分钟"
  }

  /** 引用物品:`引用物品 <[手电筒]>`。 */
  data class ReferenceItem(val name: String) : ConsoleCommand() {
    override fun describe(): String = "引用物品 ${name}"
  }

  /** 修改地点:`修改地点:<*废弃医院>`。 */
  data class ChangeLocation(val name: String) : ConsoleCommand() {
    override fun describe(): String = "地点变更为${name}"
  }

  /** 手动调用角色:`手动调用角色:<@, 林医生>`(预留能力,先把语法与路由留出来)。 */
  data class InvokeCharacter(val name: String) : ConsoleCommand() {
    override fun describe(): String = "手动调用角色 ${name}(预留)"
  }

  /** 变量计算:`<VN+数值=3>` / `<VN+时间=2个面包>`。 */
  data class VarUpdate(
    val name: String,
    val unit: VarUnit,
    val value: String,
    val item: String = "",
  ) : ConsoleCommand() {
    override fun describe(): String = when (unit) {
      // value 本身已经是「2个面包」这种带量词的写法,别再拼一次量词
      VarUnit.NUMBER -> "变量 ${name} 增加 ${value}"
      VarUnit.TIME -> "变量 ${name} 记录 ${value}"
    }
  }

  /** 变量计算的两种单位。 */
  enum class VarUnit { NUMBER, TIME }
}

/**
 * 模块 3.1 —— 指令语法解析(**纯函数**,可单测)。
 *
 * 语法总表(尖括号是唯一的结构标记,一个输入里**只能有一对**):
 *
 * | 输入 | 结果 |
 * |---|---|
 * | `快进时间 <#30>` / `<#2小时>` | [ConsoleCommand.AdvanceTime] |
 * | `引用物品 <[手电筒]>` | [ConsoleCommand.ReferenceItem] |
 * | `修改地点:<*废弃医院>` | [ConsoleCommand.ChangeLocation] |
 * | `手动调用角色:<@, 林医生>` | [ConsoleCommand.InvokeCharacter] |
 * | `<VN+数值=3>` | [ConsoleCommand.VarUpdate] (NUMBER) |
 * | `<VN+时间=2个面包>` | [ConsoleCommand.VarUpdate] (TIME) |
 *
 * 非法输入一律返回 **null**,调用方据此把它当普通消息处理(而不是猜):
 * - 括号不匹配(`<#30` / `#30>` / `<a><b>`);
 * - 尖括号内容为空(`<>`);
 * - 标记不认识(`<xyz>`);
 * - 数量/时长不是合法数字(`<#很久以后>`);
 * - 整句为空或只有空白。
 *
 * 尖括号**前面**的文字(如「快进时间」)只是给人看的提示,不参与判定:标记本身已经决定了语义,
 * 所以 `快进时间 <#30>` 与 `<#30>` 等价。
 */
object DirectorConsole {

  /** 时间快进的上限:一天。防止 `<#99999>` 把时钟推到不可用的地方。 */
  const val MAX_ADVANCE_MINUTES = 24 * 60

  /** System 通知的前缀(需求给的样例:`[导演模式:地点变更为废弃医院]`)。 */
  const val NOTICE_PREFIX = "[导演模式:"

  /**
   * 解析一条输入。
   *
   * @return 解析成功返回指令,任何不合法的输入返回 null。
   */
  fun parse(input: String?): ConsoleCommand? {
    val raw = input?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val body = bracketBody(raw) ?: return null
    return when {
      body.startsWith("#") -> advanceTime(body.substring(1))
      body.startsWith("[") -> referenceItem(body)
      body.startsWith("*") -> changeLocation(body.substring(1))
      body.startsWith("@") -> invokeCharacter(body.substring(1))
      else -> varUpdate(body)
    }
  }

  /** 把指令描成 System 通知文案,如 `[导演模式:地点变更为废弃医院]`。 */
  fun notice(command: ConsoleCommand): String = "$NOTICE_PREFIX${command.describe()}]"

  /**
   * 取出唯一一对尖括号里的内容。
   *
   * 不合法(0 对、多对、嵌套、<> 内为空、跨行)一律 null。
   */
  fun bracketBody(raw: String): String? {
    val open = raw.indexOf('<')
    val close = raw.indexOf('>')
    if (open < 0 || close < 0) return null
    if (raw.count { it == '<' } != 1 || raw.count { it == '>' } != 1) return null
    if (close <= open) return null
    val body = raw.substring(open + 1, close).trim()
    if (body.isEmpty()) return null
    // 尖括号内不许再有结构字符(否则 `<[a]<b>>` 这种半吊子输入会被误解)
    if (body.any { it == '<' || it == '>' }) return null
    if (body.contains('\n') || body.contains('\r')) return null
    return body
  }

  /**
   * `#30` / `#30分` / `#30分钟` / `#2小时` / `#2h` / `#1天` → 分钟数。
   *
   * 不在 1..[MAX_ADVANCE_MINUTES] 之间返回 null(0 与负数没有意义,回退走 1.3 的路子)。
   */
  fun advanceTime(text: String): ConsoleCommand.AdvanceTime? {
    val token = text.filterNot { it.isWhitespace() }
    if (token.isEmpty()) return null
    val number: Int
    val unitMinutes: Int
    val digitEnd = token.indexOfFirst { !it.isDigit() }
    if (digitEnd == 0) return null
    if (digitEnd < 0) {
      // 只有数字:默认按分钟算
      number = token.toIntOrNull() ?: return null
      unitMinutes = 1
    } else {
      number = token.substring(0, digitEnd).toIntOrNull() ?: return null
      unitMinutes = when (token.substring(digitEnd)) {
        "分", "分钟", "min", "m" -> 1
        "时", "小时", "h", "H" -> 60
        "天", "日", "d", "D" -> 24 * 60
        else -> return null
      }
    }
    if (number <= 0) return null
    val minutes = number * unitMinutes
    if (minutes > MAX_ADVANCE_MINUTES) return null
    return ConsoleCommand.AdvanceTime(minutes)
  }

  /** `<[手电筒]>` → 引用物品;方括号内为空或没有方括号返回 null。 */
  fun referenceItem(body: String): ConsoleCommand.ReferenceItem? {
    if (!body.endsWith("]")) return null
    val name = body.substring(1, body.length - 1).trim()
    if (name.isEmpty()) return null
    return ConsoleCommand.ReferenceItem(name)
  }

  /** `<*废弃医院>` → 改地点。 */
  fun changeLocation(name: String): ConsoleCommand.ChangeLocation? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    return ConsoleCommand.ChangeLocation(trimmed)
  }

  /** `<@, 林医生>` → 手动调用角色(预留)。前导逗号(半角/全角)与空格都吃掉。 */
  fun invokeCharacter(name: String): ConsoleCommand.InvokeCharacter? {
    val trimmed = name.trim().trimStart(',', '\uFF0C', ':', '\uFF1A').trim()
    if (trimmed.isEmpty()) return null
    return ConsoleCommand.InvokeCharacter(trimmed)
  }

  /**
   * 变量计算:`VN+数值=3` / `VN+时间=2个面包`。
   *
   * 变量名认中文、字母、下划线与数字(不能以 `#`、`*`、`@`、`[` 开头 —— 那些是别的指令的标记)。
   */
  fun varUpdate(body: String): ConsoleCommand.VarUpdate? {
    val plus = body.indexOf('+')
    if (plus <= 0) return null
    val name = body.substring(0, plus).trim()
    if (!isValidVarName(name)) return null
    val rest = body.substring(plus + 1)
    val eq = rest.indexOf('=')
    if (eq <= 0) return null
    val unitToken = rest.substring(0, eq).trim()
    val value = rest.substring(eq + 1).trim()
    if (value.isEmpty()) return null
    return when (unitToken) {
      "数值" -> ConsoleCommand.VarUpdate(name, ConsoleCommand.VarUnit.NUMBER, value)
      "时间" -> {
        val item = extractItemName(value)
        ConsoleCommand.VarUpdate(name, ConsoleCommand.VarUnit.TIME, value, item)
      }

      else -> null
    }
  }

  /** 变量名的合法字符首字符必须是字母或下划线(避开 `#` `*` `@` `[` 与纯数字),其余可以是中文/字母/数字/下划线。 */
  fun isValidVarName(name: String): Boolean {
    if (name.isEmpty()) return false
    val head = name.first()
    if (!(head.isLetter() || head == '_')) return false
    return name.all { it.isLetterOrDigit() || it == '_' }
  }

  /** `2个面包` → `面包`:`个` / `件` / `张` 这类量词后面才是物品名。 */
  private fun extractItemName(value: String): String {
    val index = value.indexOfFirst { it == '个' || it == '件' || it == '张' || it == '瓶' || it == '块' }
    if (index < 0 || index == value.lastIndex) return value
    return value.substring(index + 1).trim()
  }
}
