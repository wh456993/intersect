package com.reimei.intersect.data.world

/**
 * 模块 2.3 —— 语义映射器(数值 → 自然语言词汇)。
 *
 * 只做一件事:把 [WorldState] 里的 Int 数值翻成中文词。所有函数都是纯函数,
 * 单测直接钉边界(见 `SemanticMapperTest`)。
 *
 * 为什么不允许在注入文本里留数字:模型看到 `hp: 20` 就会在台词里复述「你只剩二十点生命」,
 * 沉浸感立刻断掉(时间子系统那边同样的问题,见 `TimeRules`)。所以数值只进界面,
 * 进提示词的一律是词。
 */
object SemanticMapper {

  /** 生命值 → 词。边界按「越往下越危险」切,`hp = 20` 落在「濒死」 (需求给的例子)。 */
  fun hpWord(hp: Int): String = when {
    hp <= 0 -> "已逝"
    hp <= 20 -> "濒死"
    hp <= 40 -> "濒危"
    hp <= 60 -> "重伤"
    hp <= 80 -> "轻伤"
    else -> "康健"
  }

  /** 饥饿值 → 词。越大越饿,`hunger = 90` 落在「极度饥饿」 (需求给的例子)。 */
  fun hungerWord(hunger: Int): String = when {
    hunger <= 19 -> "饱足"
    hunger <= 49 -> "微饿"
    hunger <= 79 -> "饥饿"
    else -> "极度饥饿"
  }

  /** 由数值推导状态标签(去重、保序:先生命后饥饿)。 */
  fun tagsOf(hp: Int, hunger: Int): List<String> =
    listOf(hpWord(hp), hungerWord(hunger)).distinct()

  /** 地点词:空的当「未知之地」,不让注入里出现空字段。 */
  fun locationWord(location: String): String =
    location.trim().ifEmpty { "未知之地" }

  /** 气象词:未设定时说「未设定」而不是空串。 */
  fun weatherWord(weather: String): String =
    weather.trim().ifEmpty { "未设定" }

  /** 一句自然的身体状态描述(给注入用,不含数字)。 */
  fun vitalSentence(state: WorldState): String =
    "身体${hpWord(state.hp)},腹中${hungerWord(state.hunger)}"
}
