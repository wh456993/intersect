package com.reimei.intersect.data.world

/**
 * 模块 2.4 —— 前置模型引擎:回合开始前先让模型把本轮的世界变化定下来。
 *
 * 只负责拼 prompt:模型回的 JSON 由 [TurnPipeline] 解析成程序侧的结构,
 * 也由它决定哪些字段能落成事实。
 *
 * 天气和时间由程序控制(时钟权威 + [WeatherRotation]),prompt 里明令禁止模型输出。
 * 初始化世界的那套入口(开局蓝图生成 / 运行中提案)目前没有任何 UI 调用方,已随死代码清理删除。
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
}
