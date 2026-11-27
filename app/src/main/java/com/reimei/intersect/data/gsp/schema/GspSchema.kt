package com.reimei.intersect.data.gsp.schema

import com.reimei.intersect.data.time.JsonValue
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.strField

/**
 * 语义化版本号(`major.minor.patch`)。只做**比较与识别**,不猜语义:
 * 到底哪一段升号算破坏性变更,由 [GspSchema] 里的策略决定。
 *
 * 允许 `1.0`(缺段补零)与 `1.0.0`,不允许 `1.0.0.0`、`v1`、空串。
 */
data class SchemaVersion(val major: Int, val minor: Int, val patch: Int) :
  Comparable<SchemaVersion> {

  override fun compareTo(other: SchemaVersion): Int {
    if (major != other.major) return major.compareTo(other.major)
    if (minor != other.minor) return minor.compareTo(other.minor)
    return patch.compareTo(other.patch)
  }

  override fun toString(): String = "$major.$minor.$patch"

  companion object {
    private val PATTERN = Regex("""^(\d{1,4})\.(\d{1,4})(?:\.(\d{1,4}))?$""")

    fun parse(raw: String?): SchemaVersion? {
      val text = raw?.trim().orEmpty()
      val groups = PATTERN.matchEntire(text)?.groupValues ?: return null
      val major = groups[1].toIntOrNull() ?: return null
      val minor = groups[2].toIntOrNull() ?: return null
      val patch = groups[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
      return SchemaVersion(major, minor, patch)
    }
  }
}

/** 版本识别结果。**没有「未知 = 当成最新」这种分支**。 */
sealed class SchemaCheck {

  /** 版本就是当前版本,可以直接读。 */
  data class Supported(val version: SchemaVersion) : SchemaCheck()

  /** 旧版本且存在完整迁移链,读之前先迁移。 */
  data class NeedsMigration(
    val from: SchemaVersion,
    val to: SchemaVersion,
    val chain: List<MapMigration>,
  ) : SchemaCheck()

  /** 高于当前版本、大版本不同、或旧版本但没有迁移路径 —— 一律拒绝,不静默兼容。 */
  data class Unsupported(val version: String, val reason: String) : SchemaCheck()
}

/**
 * 一次迁移:把 [from] 版的根 JSON 文档改写成 [to] 版。
 * 实现必须是**纯函数**(不改入参、不写盘),这样迁移链能在单测里反复跑。
 */
interface MapMigration {
  val from: String
  val to: String

  fun migrate(root: JsonValue): JsonValue
}

/**
 * 规范版本策略。
 *
 * - 当前版本 [CURRENT] = `1.0.0`;
 * - 版本高于当前 → 拒绝(本端不认识新字段的语义);
 * - 版本等于当前 → [SchemaCheck.Supported];
 * - 版本低于当前且注册表里有完整迁移链 → [SchemaCheck.NeedsMigration](跨大版本也算,
 *   只要开发者显式写了那条迁移);
 * - 低于当前但没有迁移链 → 拒绝(假装能读最危险)。
 *
 * 兼容口径写在这里,不散落到仓储里:**新增字段必须可空/有默认值**(同版本内读),
 * **破坏性变更必须升版本号并补一条 [MapMigration]**。
 */
object GspSchema {

  const val CURRENT = "1.0.0"

  val CURRENT_VERSION = SchemaVersion(1, 0, 0)

  /** 迁移注册表。一期只有 1.0.0,所以是空的;二期升版本时在这里追加。 */
  val MIGRATIONS: List<MapMigration> = emptyList()

  fun check(raw: String?, migrations: List<MapMigration> = MIGRATIONS): SchemaCheck {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) {
      return SchemaCheck.Unsupported("", "根对象缺少 schemaVersion")
    }
    val version = SchemaVersion.parse(text)
      ?: return SchemaCheck.Unsupported(text, "不是合法的版本号(应为 major.minor.patch)")
    if (version > CURRENT_VERSION) {
      return SchemaCheck.Unsupported(text, "高于本端支持的版本 $CURRENT,需要升级应用")
    }
    if (version == CURRENT_VERSION) return SchemaCheck.Supported(version)
    // 旧版本:只有注册了完整迁移链才放行。大版本不同并不额外一票否决 ——
    // 迁移是开发者显式写出来的,写了就说明他知道怎么把旧结构改成新结构。
    val chain = GspMigrations.chain(version, CURRENT_VERSION, migrations)
      ?: return SchemaCheck.Unsupported(
        text,
        if (version.major != CURRENT_VERSION.major) {
          "大版本 ${version.major} 与当前大版本 ${CURRENT_VERSION.major} 不同,且没有迁移链"
        } else {
          "没有从 $version 到 $CURRENT_VERSION 的迁移链"
        },
      )
    return SchemaCheck.NeedsMigration(version, CURRENT_VERSION, chain)
  }
}

/**
 * 迁移链的查找与应用。
 *
 * 查找是贪心逐跳的:每一步都要找到 `from == 当前版本` 的迁移,跳过去继续;
 * 找不到就直接判「没有可用链路」(返回 null),**绝不跳版本硬读**。
 */
object GspMigrations {

  fun chain(
    from: SchemaVersion,
    to: SchemaVersion,
    migrations: List<MapMigration> = GspSchema.MIGRATIONS,
  ): List<MapMigration>? {
    if (from == to) return emptyList()
    if (from > to) return null
    var current = from
    val steps = mutableListOf<MapMigration>()
    var guard = 0
    while (current < to) {
      val step = migrations.firstOrNull { SchemaVersion.parse(it.from) == current } ?: return null
      val next = SchemaVersion.parse(step.to) ?: return null
      if (next <= current) return null // 环形/倒退的迁移实现直接判死,避免死循环
      steps += step
      current = next
      if (++guard > migrations.size + 1) return null
    }
    return if (current == to) steps else null
  }

  /** 依次应用迁移,并把根对象的 `schemaVersion` 改写成最后一跳的目标版本。 */
  fun applyChain(root: JsonValue, steps: List<MapMigration>): JsonValue {
    var current = root
    steps.forEach { current = it.migrate(current) }
    val target = steps.lastOrNull()?.to ?: (root.strField("schemaVersion") ?: GspSchema.CURRENT)
    return retag(current, target)
  }

  /** 只改根对象的版本字段,其余字段原样保留(未知字段也不丢)。 */
  fun retag(root: JsonValue, schemaVersion: String): JsonValue {
    val fields = (root as? JsonValue.Obj)?.fields ?: return root
    val updated = LinkedHashMap<String, JsonValue>()
    updated["schemaVersion"] = jstr(schemaVersion)
    fields.forEach { (key, value) -> if (key != "schemaVersion") updated[key] = value }
    return jobj(*updated.map { (k, v) -> k to v }.toTypedArray())
  }
}
