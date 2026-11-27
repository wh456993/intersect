package com.reimei.intersect.data.gsp

import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.validation.GspValidationResult

/**
 * GSP-Lite 的全部失败类型。
 *
 * 为什么用密封异常而不是自己造一个 `Either`:本工程既有的约定就是「`Result<T>` + 异常」
 * (见 `MemoryPipeline.executeBlockingSummary`),错误信息给人看、也给日志看,
 * 不需要额外的包装类型。
 *
 * 每一条都带**可定位的信息**(哪个地图、哪个实体、校验错在哪几条),
 * 因为二期导入地图时,「失败了」这三个字毫无用处。
 */
sealed class GspException(message: String, cause: Throwable? = null) : Exception(message, cause) {

  /** 地图不存在(读、改、删都可能)。 */
  class MapNotFound(val mapId: MapId) : GspException("地图不存在:$mapId")

  /** 建地图时 id 已被占用。 */
  class MapAlreadyExists(val mapId: MapId) : GspException("地图已存在:$mapId")

  class LocationNotFound(val mapId: MapId, val locationId: LocationId) :
    GspException("地点不存在:$mapId/$locationId")

  class RelationNotFound(val mapId: MapId, val relationId: RelationId) :
    GspException("空间关系不存在:$mapId/$relationId")

  class ConstraintNotFound(val mapId: MapId, val constraintId: ConstraintId) :
    GspException("通行限制不存在:$mapId/$constraintId")

  /** 写入前校验未通过:完整报告在 [validation] 里,一个字节都没落盘。 */
  class Invalid(val validation: GspValidationResult) : GspException(
    "数据校验未通过:" + validation.errors.joinToString(";") { "${it.code}(${it.affectedId ?: "-"})" }
  )

  /** schemaVersion 不认识(过高、过低且没有迁移路径、或根本不是版本号)。 */
  class UnsupportedSchema(val version: String, val reason: String) :
    GspException("不支持的规范版本 '$version':$reason")

  /** JSON 本身坏了或缺必填字段。 */
  class Format(val detail: String, cause: Throwable? = null) :
    GspException("GSP JSON 解析失败:$detail", cause)

  /** 底层存储(文件系统)失败:读写异常、磁盘满等。 */
  class Storage(val detail: String, cause: Throwable? = null) :
    GspException("GSP 存储失败:$detail", cause)
}
