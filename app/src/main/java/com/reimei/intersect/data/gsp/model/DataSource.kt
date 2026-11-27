package com.reimei.intersect.data.gsp.model

/**
 * 数据来源。**刻意不是枚举**:一期就要求「支持扩展」,二期会有导入器、视觉识别、人工标注等多种来源,
 * 一旦写成枚举,每加一个来源就得改规范版本号。
 *
 * 取值用 [DataSourceTypes] 里的常量,校验器对**未知类型只给 warning**(扩展是合法的),
 * 对**空类型给 error**(没有来源就无法判断可信度)。
 *
 * 注意:AI 推断类来源(`ai_inferred` / `ai_visual_extraction`)必须原样保留,
 * 不许被「修」成 `program_calculated`——AI 结果不构成确定地图事实。
 */
data class DataSource(val type: String) {
  companion object {
    fun mapImport() = DataSource(DataSourceTypes.MAP_IMPORT)
    fun manual() = DataSource(DataSourceTypes.MANUAL)
    fun estimated() = DataSource(DataSourceTypes.ESTIMATED)
  }
}

object DataSourceTypes {
  const val MAP_IMPORT = "map_import"
  const val MANUAL = "manual"
  const val GAME_DATA = "game_data"
  const val PROGRAM_CALCULATED = "program_calculated"
  const val AI_VISUAL_EXTRACTION = "ai_visual_extraction"
  const val AI_INFERRED = "ai_inferred"
  const val ESTIMATED = "estimated"

  /** 一期认识的来源;不在这里的字符串仍可保存,只在校验时给 warning。 */
  val KNOWN = listOf(
    MAP_IMPORT,
    MANUAL,
    GAME_DATA,
    PROGRAM_CALCULATED,
    AI_VISUAL_EXTRACTION,
    AI_INFERRED,
    ESTIMATED,
  )

  /** 由 AI 推断得到的来源:不允许直接充当「高可信确定事实」。 */
  val AI = listOf(AI_INFERRED, AI_VISUAL_EXTRACTION)

  /** 规范化:大小写与首尾空白不影响判断(`AI_Inferred` 必须和 `ai_inferred` 同义)。 */
  fun canonical(type: String): String = type.trim().lowercase()

  fun isAi(type: String): Boolean = canonical(type) in AI

  fun isKnown(type: String): Boolean = canonical(type) in KNOWN
}
