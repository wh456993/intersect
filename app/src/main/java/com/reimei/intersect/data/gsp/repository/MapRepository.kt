package com.reimei.intersect.data.gsp.repository

import com.reimei.intersect.data.gsp.model.ConstraintId
import com.reimei.intersect.data.gsp.model.Location
import com.reimei.intersect.data.gsp.model.LocationId
import com.reimei.intersect.data.gsp.model.MapData
import com.reimei.intersect.data.gsp.model.MapId
import com.reimei.intersect.data.gsp.model.RelationId
import com.reimei.intersect.data.gsp.model.SpatialRelation
import com.reimei.intersect.data.gsp.model.TravelConstraint
import com.reimei.intersect.data.gsp.serialization.GspDecoded

/**
 * 地图数据的唯一读写入口。**不依赖 UI、不依赖 AI、不依赖 Compose**:
 * 二期无论是地图页、AI 理解管线还是寻路引擎,都从这里取数据。
 *
 * 三条约定(全部有测试钉住):
 * 1. **异步**:所有方法都是 `suspend`,内部在 `Dispatchers.IO` 上跑,调用方用 `viewModelScope` 即可;
 * 2. **异常不吞**:失败一律 `Result.failure`(`GspException` 子类),不返回半成品、不静默降级;
 * 3. **写必有门禁**:任何写操作先跑 [com.reimei.intersect.data.gsp.validation.GspValidator],
 *    不通过就整体拒绝,磁盘上一个字节都不变。
 *
 * 变更类方法返回**整份更新后的地图**,这样调用方不需要再读一次就能刷新界面/缓存。
 */
interface MapRepository {

  // —— 地图 ——

  /** 新建;id 已存在时失败([com.reimei.intersect.data.gsp.GspException.MapAlreadyExists])。 */
  suspend fun createMap(map: MapData): Result<MapData>

  suspend fun getMap(mapId: MapId): Result<MapData>

  /**
   * 带解析报告的读取:除了数据,还能拿到**告警清单**与「读不出来的内容」处数。
   *
   * 需要它的场景:文档里有本端不认识/读不全的东西时,[getMap] 只能返回「看起来正常」的数据,
   * 告警只落在日志里;诊断、导入校对、以及「这份数据为什么不许写」都要看这里。
   * [GspDecoded.hasLoss] 为 true 的地图只读(任何写操作都会被拒)。
   */
  suspend fun getMapDetailed(mapId: MapId): Result<GspDecoded>

  suspend fun getAllMaps(): Result<List<MapData>>

  /** 整份覆盖(会重写 updatedAt)。 */
  suspend fun updateMap(map: MapData): Result<MapData>

  suspend fun deleteMap(mapId: MapId): Result<Unit>

  // —— 地点 ——

  suspend fun addLocation(mapId: MapId, location: Location): Result<MapData>

  suspend fun getLocation(mapId: MapId, locationId: LocationId): Result<Location>

  suspend fun updateLocation(mapId: MapId, location: Location): Result<MapData>

  /** 删地点会**联动**:指向它的空间关系与通行限制一起删掉,把它当上级的子地点改为无上级。 */
  suspend fun deleteLocation(mapId: MapId, locationId: LocationId): Result<MapData>

  // —— 空间关系 ——

  suspend fun addRelation(mapId: MapId, relation: SpatialRelation): Result<MapData>

  suspend fun getRelations(mapId: MapId): Result<List<SpatialRelation>>

  suspend fun deleteRelation(mapId: MapId, relationId: RelationId): Result<MapData>

  // —— 通行限制 ——

  suspend fun addTravelConstraint(mapId: MapId, constraint: TravelConstraint): Result<MapData>

  suspend fun getTravelConstraints(mapId: MapId): Result<List<TravelConstraint>>

  suspend fun deleteTravelConstraint(mapId: MapId, constraintId: ConstraintId): Result<MapData>
}
