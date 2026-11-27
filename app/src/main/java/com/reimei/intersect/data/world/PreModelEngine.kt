package com.reimei.intersect.data.world

import com.reimei.intersect.data.BugLog
import com.reimei.intersect.data.Item
import com.reimei.intersect.data.clock.TimeMath
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.SceneCalendar
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.objField
import com.reimei.intersect.data.time.strField

/**
 * 模块 2.4 —— 前置模型引擎:开局面板之前先让模型把「世界初始状态」定下来。
 *
 * 流程:强约束 prompt(Temperature = [TEMPERATURE]) → 模型回 JSON → [parse] 成 [Blueprint]
 * → 调用方把地点/物品/纪元时间分别灌进 [SpaceManager] / [ItemManager] /
 * [com.reimei.intersect.data.clock.ClockAuthority] / [WorldState]。
 *
 * 失败处理按需求:**降级,不崩**。网络没回、JSON 坏掉、字段缺失都只记一条 [BugLog] 并返回
 * 带 `degraded = true` 的默认状态 —— 初始化失败不该把用户挡在聊天门外。
 *
 * 解析用纯 Kotlin 的 [Json](不用 `org.json`,JVM 单测里它是空实现),所以 [parse] 可以被单测直接钉。
 */
object PreModelEngine {

  /** 强约束采样温度:低温度让模型老实按 JSON 结构输出。 */
  const val TEMPERATURE = 0.2

  fun turnPrompt(meta: String, state: TurnState, locations: List<String>, message: String, character: String): String = buildString {
    append("[回合前置分析]\n只输出完整 JSON 对象,无变化输出 {}。判断本轮行为、任务变化及好感关系;用户括号内明确指示优先,但不得违反世界规则。天气和时间由程序控制,禁止输出。\n")
    append("角色设定:\n").append(character)
    append("\n行为规则:\n").append(com.reimei.intersect.data.ChatService.BEHAVIOR_RULES)
    append("\n上轮元数据:\n").append(meta)
    append("\n当前任务及状态:\n").append(state)
    append("\n已登记地点:").append(locations.joinToString("、"))
    append("\n用户本轮消息:\n").append(message)
    append("\n字段仅允许 complete、skip (已有活动任务ID数组), actions (对象数组,每项 action 和 target), location, hpDelta, addTags, removeTags, affinityDelta (角色ID到整数增量)。行为代码仅限 ")
    append(TurnPipeline.durations.keys.joinToString(", "))
    append("。数值增量范围 -40 到 40,地点只能使用已登记地点,标签仅限饥饿、失血、中毒、重病,不要输出其他字段。")
  }

  fun turnStateText(state: TurnState): String = buildString {
    append("【本轮任务与关系】\n标签:").append(state.tags.joinToString("、"))
    append("\n任务:\n").append(state.tasks.joinToString("\n") { "${it.id}: ${it.action} → ${it.target} (${it.status}, 剩余${it.remainingMinutes}分钟)" })
  }

  /** prompt 里的标记(与时间注入那套方括号约定一致)。 */
  const val HEADER = "[初始化世界]"

  /**
   * 解析出来的初始世界。
   *
   * [timeMillis] 是纪元时间(毫秒,UTC 基准);模型只给年月日时分,[parse] 负责换算。
   * [degraded] 为 true 表示这是降级出来的默认值(解析失败)。
   */
  data class Blueprint(
    val location: String,
    val items: List<Item>,
    val weather: String,
    val eraName: String,
    val timeMillis: Long,
    val degraded: Boolean = false,
  ) {
    /** 有没有拿到一个像样的开局(地点非空就算)。 */
    val usable: Boolean get() = !degraded && location.isNotBlank()

    companion object {
      /** 降级默认值:地点空(界面显示「未知之地」)、没有物品、气象未设定、时刻用当前时间。 */
      fun degraded(now: Long): Blueprint = Blueprint(
        location = "",
        items = emptyList(),
        weather = "",
        eraName = "",
        timeMillis = now,
        degraded = true,
      )
    }
  }

  /**
   * 强约束 prompt(纯函数,要求地点、物品和纪元时间,只许输出 JSON)。
   */
  fun prompt(initialPrompt: String): String = buildString {
    append(HEADER)
    append('\n').append("下面是一段角色扮演的开局设定。请只输出一个 JSON 对象,不要输出任何解释、")
    append('\n').append("不要用 Markdown 代码块,不要加注释。")
    append("\n\n").append("开局设定:")
    append('\n').append(initialPrompt.trim())
    append("\n\n").append("输出格式(字段名必须一致,缺项就用空串或空数组):")
    append('\n').append(
      """{"location":"初始地点","eraName":"纪法名,公元就留空",""" +
        """"time":{"year":2026,"month":5,"day":6,"hour":8,"minute":22},""" +
        """"items":[{"name":"物品名","description":"一句话简介","status":"初始状态"}]}"""
    )
    append("\n\n").append("要求:")
    append('\n').append("1. 只输出 JSON,不要多余文字;")
    append('\n').append("2. 地点与物品名必须具体,不要写「某地」;")
    append('\n').append("3. 物品数量不超过十件;")
    append('\n').append("4. 时间必须落在合法范围内(月 1-12,日 1-31,时 0-23,分 0-59)。")
  }

  /**
   * 解析模型的输出(纯函数)。
   *
   * 容忍一层 Markdown 代码块围栏与前后废话:取第一个 `{` 到最后一个 `}` 之间的内容。
   * 结构不对/字段缺失/时间越界一律返回 null,由 [generate] 走降级。
   */
  fun parse(raw: String?, now: Long): Blueprint? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val value = try {
      Json.parse(text.substring(start, end + 1))
    } catch (e: IllegalArgumentException) {
      return null
    } catch (e: Exception) {
      return null
    }

    val location = value.strField("location")?.trim().orEmpty()
    if ((value as? JsonValue.Obj)?.keys()?.contains("weather") == true) return null
    val weather = ""
    val eraName = value.strField("eraName")?.trim().orEmpty()

    val time = value.objField("time")
    val year = time.intField("year") ?: return null
    val month = time.intField("month") ?: return null
    val day = time.intField("day") ?: return null
    val hour = time.intField("hour") ?: 0
    val minute = time.intField("minute") ?: 0
    if (month !in 1..12) return null
    if (day !in 1..SceneCalendar.daysInMonth(year, month)) return null
    if (hour !in 0..23 || minute !in 0..59) return null
    val timeMillis = SceneCalendar.daysFromCivil(year, month, day).toLong() * TimeMath.MILLIS_PER_DAY +
      (hour * 60L + minute) * TimeMath.MILLIS_PER_MINUTE

    val items = value.objField("items")?.arrItems().orEmpty().mapIndexedNotNull { index, node ->
      val name = node.strField("name")?.trim().orEmpty()
      if (name.isEmpty()) return@mapIndexedNotNull null
      Item(
        id = "pre_item_$index",
        name = name,
        description = node.strField("description")?.trim().orEmpty(),
        status = node.strField("status")?.trim().orEmpty(),
      )
    }

    return Blueprint(
      location = location,
      items = items,
      weather = weather,
      eraName = eraName,
      timeMillis = timeMillis,
      degraded = false,
    )
  }

  /**
   * 发请求 → 解析 → 得到初始世界。
   *
   * [ask] 是「发一次请求拿回一段文本」的挂起函数(由调用方接上真实网络层,单测里可以塞假的)。
   * **任何失败都降级**(记 [BugLog] 后返回 `degraded = true` 的默认值):按需求,初始化环节
   * 不抛异常、不挡聊天。
   */
  suspend fun generate(
    initialPrompt: String,
    now: Long,
    ask: suspend (prompt: String) -> String?,
  ): Result<Blueprint> {
    val text = try {
      ask(prompt(initialPrompt))
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      BugLog.log("预处理", e)
      null
    }
    if (text.isNullOrBlank()) {
      BugLog.log("预处理", "前置模型没有返回内容,降级为默认初始状态")
      return Result.success(Blueprint.degraded(now))
    }
    val blueprint = parse(text, now)
    if (blueprint == null) {
      BugLog.log("预处理", "前置模型输出无法解析,降级为默认初始状态")
      return Result.success(Blueprint.degraded(now))
    }
    return Result.success(blueprint)
  }

  /**
   * 把 [Blueprint] 灌进三个管理器(纯函数式的「装配」,不碰磁盘)。
   *
   * 返回装配好的管理器与世界状态;[Blueprint.degraded] 时也用同一套流程(空地点、无物品)。
   */
  fun apply(
    blueprint: Blueprint,
    timeState: com.reimei.intersect.data.clock.TimeState,
  ): Triple<ItemManager, SpaceManager, WorldState> {
    val items = ItemManager(blueprint.items)
    val spaces = SpaceManager().apply {
      if (blueprint.location.isNotBlank()) changeLocation(blueprint.location)
    }
    val world = WorldState.initial(
      timeState = timeState.withEra(blueprint.eraName),
      location = blueprint.location,
    )
    return Triple(items, spaces, world)
  }

  // ── P1:运行中的状态提案(每轮分析 / 智能触发) ──

  /** 提案 prompt 的标记(与 [HEADER] 同一套方括号约定)。 */
  const val PROPOSAL_HEADER = "[世界状态提案]"

  /**
   * 每轮分析的 prompt(纯函数,单测钉住「只许输出 JSON、地点只能从清单里选」)。
   *
   * 为什么把已登记的地点写进 prompt:模型自己编的地名程序侧一律不认
   * (见 [WorldProposalRules.validate]),先告诉它可选范围,能少一次无效提案。
   */
  fun proposalPrompt(recent: String, knownLocations: List<String>): String = buildString {
    append(PROPOSAL_HEADER)
    append('\n').append("下面是最近一段对话。请判断世界状态**是否需要变化**,只输出一个 JSON 对象,")
    append('\n').append("不要输出解释、不要用 Markdown 代码块。")
    append("\n\n").append("最近对话:")
    // 取**尾部**:最近几轮才是判断依据,取开头等于让模型看着几百轮前的旧场景做判断
    append('\n').append(recent.trim().takeLast(MAX_PROPOSAL_CONTEXT_CHARS))
    append("\n\n").append("已登记的地点(地点只能从这里选,没有合适的就留空):")
    append('\n').append(if (knownLocations.isEmpty()) "(暂无)" else knownLocations.joinToString("、"))
    append("\n\n").append("输出格式:")
    append('\n').append("""{"location":"","hpDelta":0,"hungerDelta":0}""")
    append("\n\n").append("要求:")
    append('\n').append("1. 没有变化就原样输出空串与 0;")
    append('\n').append("2. 地点只能取上面清单里的名字,不许自己造;")
    append('\n').append("3. 数值增量必须是整数,单轮绝对值不超过 ${WorldProposalRules.MAX_DELTA};")
    append('\n').append("4. 不要输出天气或时间(那两样由导演面板管)。")
  }

  /** 提案上下文最多带多少字符:对话再长也只取尾部一段,免得把请求撑爆。 */
  const val MAX_PROPOSAL_CONTEXT_CHARS = 1_200

  /**
   * 跑一次状态提案(运行中)。
   *
   * **任何失败都返回 null**(网络没回、JSON 坏掉、字段缺失):调用方据此什么都不做 ——
   * 前置模型失败绝不影响主模型的聊天,也不写任何正式状态。
   *
   * 返回的 [WorldProposal] 仍然只是**提案**,必须再经 [WorldProposalRules.validate] 才轮得到提交。
   */
  suspend fun propose(
    recent: String,
    knownLocations: List<String>,
    ask: suspend (prompt: String) -> String?,
  ): WorldProposal? {
    val text = try {
      ask(proposalPrompt(recent, knownLocations))
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      BugLog.log("前置模型", e)
      null
    }
    if (text.isNullOrBlank()) {
      BugLog.log("前置模型", "没有返回内容,本轮不做状态提案")
      return null
    }
    val proposal = WorldProposalRules.parse(text)
    if (proposal == null) {
      BugLog.log("前置模型", "输出无法解析,本轮不做状态提案")
    }
    return proposal
  }
}
