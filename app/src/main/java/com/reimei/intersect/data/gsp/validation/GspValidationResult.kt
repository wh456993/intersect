package com.reimei.intersect.data.gsp.validation

/** 一条校验问题。[affectedId] 指向出问题的实体 id(地图级问题为地图 id 或 null)。 */
data class GspIssue(
  val code: String,
  val message: String,
  val affectedId: String? = null,
) {
  override fun toString(): String = if (affectedId == null) "[$code] $message" else "[$code] $affectedId: $message"
}

/**
 * 校验报告 —— 契约要求的四个输出全在这里。
 *
 * - [valid]:只有 [errors] 为空才算通过;warning 不阻断写入。
 * - [affectedIds]:**出问题的实体 id**(只取 errors 的),便于二期导入时定位到具体地点。
 *
 * warning 与 error 的分界线是「会不会让二期算错」:
 * 未知来源类型、未知交通方式、少于三个顶点的边界都只是**数据不完整**,不影响结构,
 * 记 warning;而重复 id、指向不存在的地点、负距离、`exact` 却上下界不等,会直接算错,记 error。
 */
data class GspValidationResult(
  val errors: List<GspIssue> = emptyList(),
  val warnings: List<GspIssue> = emptyList(),
) {
  val valid: Boolean get() = errors.isEmpty()

  val affectedIds: List<String> get() = errors.mapNotNull { it.affectedId }.distinct()

  val hasWarnings: Boolean get() = warnings.isNotEmpty()

  fun summary(): String = buildString {
    append(if (valid) "校验通过" else "校验未通过")
    append("(错误 ${errors.size} / 警告 ${warnings.size})")
    errors.take(5).forEach { append("\n  ✗ ").append(it) }
    warnings.take(5).forEach { append("\n  ! ").append(it) }
  }

  companion object {
    val OK = GspValidationResult()
  }
}
