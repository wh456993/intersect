package com.reimei.intersect.data.world

import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.SceneConfig
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.strField

/**
 * P1 —— 前置模型给出的**状态提案**(不是事实,也不是写入)。
 *
 * 与 [PreModelEngine.Blueprint] 的区别:
 * - `Blueprint` 是**开局**世界(地点 / 物品 / 气象 / 纪元时间),只该用一次;
 * - 本类是**运行中**的一点点修正(换个说得通的地点、数值加减),每次只影响下一轮注入。
 *
 * 三个字段刻意做得很少:地点、生命增量、饥饿增量。天气也属于时间域(要写进虚拟时钟的
 * `TimeState`),那属于导演面板/时间权威的范围,不在这里顺手改。
 */
data class WorldProposal(
  /** 提案的地点;null = 不提。 */
  val location: String? = null,
  /** 生命增量(正负都行,应用时会被夹到 0..100)。 */
  val hpDelta: Int = 0,
  /** 饥饿增量(同上)。 */
  val hungerDelta: Int = 0,
) {
  /** 什么都没提:这种提案不该产生任何写操作。 */
  val isEmpty: Boolean get() = location == null && hpDelta == 0 && hungerDelta == 0
}

/** 提案的校验结论。 */
sealed class ProposalResult {
  /** 可以通过:带上清洗后的提案与被丢掉的字段说明(给日志用)。 */
  data class Ok(val proposal: WorldProposal, val warnings: List<String> = emptyList()) : ProposalResult()

  /** 整份提案都不能用(不是「部分字段有问题」)。 */
  data class Reject(val reason: String) : ProposalResult()
}

/**
 * P1 —— 提案的解析与**程序校验**(纯函数,可单测)。
 *
 * 这里的每一条规则都是「AI 不能自己成为事实」的具体化:
 * - **地点必须已经登记过**(空间管理器里存在的名字)。AI 说是「废弃医院」也不算数 ——
 *   没登记就不写,免得模型凭空给世界加一张地图(地图事实由 GSP 的第二阶段负责导入);
 * - 名称不许含阿拉伯数字:注入给模型的文本本来就不许带数字(见 [ContextInjector]);
 * - 名称长度受 [SceneConfig.FIELD_MAX_CHARS] 限制,一次注入不会因为一个长名字被撑爆;
 * - 数值增量单轮上限 [MAX_DELTA],防止一条回复把角色直接写死。
 */
object WorldProposalRules {

  /** 单轮允许的数值增量上限。 */
  const val MAX_DELTA = 40

  private val ARABIC_DIGITS = Regex("[0-9]")

  /**
   * 解析模型输出(纯函数)。
   *
   * 容忍 Markdown 围栏与前后废话:取第一个 `{` 到最后一个 `}`。结构不对返回 null。
   */
  fun parse(raw: String?): WorldProposal? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    val value = try {
      Json.parse(text.substring(start, end + 1))
    } catch (e: Exception) {
      return null
    }
    val location = value.strField("location")?.trim()?.takeIf { it.isNotEmpty() }
    val hp = value.intField("hpDelta") ?: value.intField("hp_delta") ?: 0
    val hunger = value.intField("hungerDelta") ?: value.intField("hunger_delta") ?: 0
    return WorldProposal(location = location, hpDelta = hp, hungerDelta = hunger)
  }

  /**
   * 校验提案。
   *
   * @param knownLocations 已经登记的空间名(空间管理器的拓扑)。空集合表示「一个地点都没登记」,
   *   这时任何地点提案都会被丢掉 —— 前置模型不能替用户建地图。
   */
  fun validate(raw: WorldProposal, knownLocations: Set<String>): ProposalResult {
    val warnings = mutableListOf<String>()

    val location = raw.location?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
      when {
        name.length > SceneConfig.FIELD_MAX_CHARS -> {
          warnings += "地点超过 ${SceneConfig.FIELD_MAX_CHARS} 个字,已忽略"
          null
        }

        ARABIC_DIGITS.containsMatchIn(name) -> {
          warnings += "地点含阿拉伯数字,已忽略"
          null
        }

        name !in knownLocations -> {
          warnings += "地点「$name」没有登记过,已忽略(AI 不直接生成地图事实)"
          null
        }

        else -> name
      }
    }

    val hpDelta = raw.hpDelta.coerceIn(-MAX_DELTA, MAX_DELTA).also {
      if (it != raw.hpDelta) warnings += "生命增量超过 ±$MAX_DELTA,已夹到 $it"
    }
    val hungerDelta = raw.hungerDelta.coerceIn(-MAX_DELTA, MAX_DELTA).also {
      if (it != raw.hungerDelta) warnings += "饥饿增量超过 ±$MAX_DELTA,已夹到 $it"
    }

    val cleaned = WorldProposal(location = location, hpDelta = hpDelta, hungerDelta = hungerDelta)
    if (cleaned.isEmpty) return ProposalResult.Reject("提案里没有可用的字段")
    return ProposalResult.Ok(cleaned, warnings)
  }
}
