package com.reimei.intersect.data.gsp.storage

import com.reimei.intersect.data.gsp.model.MapId

/**
 * 地图文档存储的抽象。
 *
 * 只负责「一份地图 = 一段 JSON 文本」的存放与取出,**不认识模型**:
 * 序列化在 [com.reimei.intersect.data.gsp.serialization.GspCodec],校验在
 * [com.reimei.intersect.data.gsp.validation.GspValidator],分层干净才不会出现
 * 「存储层偷偷补了个默认值」这种事。
 *
 * 之所以做成接口:单测要能用内存实现跑事务/隔离逻辑,真机上才落到文件系统;
 * 二期换成 Room 或者云同步时,仓储层一行都不用改。
 */
interface MapStorage {

  /** 现有全部地图 id。顺序不保证,调用方自己排。 */
  fun listMapIds(): List<MapId>

  /** 读一份文档;不存在返回 `null`(与「读失败抛异常」区分开)。 */
  fun read(mapId: MapId): String?

  /** 整份写入(实现必须保证**原子**:要么是旧内容,要么是新内容,不能是半截)。 */
  fun write(mapId: MapId, json: String)

  /** 删除;返回「是否真的删掉了一份」。 */
  fun delete(mapId: MapId): Boolean

  fun exists(mapId: MapId): Boolean
}
