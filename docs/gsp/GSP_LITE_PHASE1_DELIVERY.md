# GSP-Lite 阶段一 交付报告

日期:2026-11-22 | 规范版本 `1.0.0` | 分支:当前工作区 | 构建:`sh gradlew :app:testDebugUnitTest :app:assembleDebug --offline` → **BUILD SUCCESSFUL**

## 1. 完成项(P0 清单逐条)

| 编号 | 任务 | 状态 | 落点 |
| --- | --- | --- | --- |
| P1-01 | 现有项目架构审查 | 完成 | `docs/gsp/GSP_LITE_PHASE1_ARCH.md`(DI/存储/序列化/协程/异常/测试六项现状 + 复用决策表) |
| P1-02 | 数据规范定义 | 完成 | `docs/gsp/GSP_LITE_PHASE1_SPEC.md`(字段表 + 枚举 + 编码约定 + 错误码表 + 版本策略) |
| P1-03 | Kotlin 数据模型 | 完成 | `data/gsp/model/` 9 个文件:`MapData`、`Location`、`SpatialRelation`、`TravelConstraint`、`DataSource`、`Confidence`、`DistanceRange`、`SpatialPosition`(含 `Boundary`)。ID 强类型:`MapId`/`LocationId`/`RelationId`/`ConstraintId` |
| P1-04 | JSON 序列化/反序列化 | 完成 | `data/gsp/serialization/GspCodec.kt`:encode(单行/缩进)、decode(宽容 + 告警)、往返自检 `verifyRoundTrip` |
| P1-05 | 数据完整性校验 | 完成 | `data/gsp/validation/GspValidator.kt` + `GspValidationResult.kt`:`valid/errors/warnings/affectedIds` |
| P1-06 | 数据持久化 | 完成 | `data/gsp/storage/`:接口 + `FileMapStorage`(原子写)+ `InMemoryMapStorage` + `GspStorage.of(context)` |
| P1-07 | 地图数据管理接口 | 完成 | `data/gsp/repository/MapRepository.kt`(15 个方法)+ `DefaultMapRepository.kt` + 工厂 `MapRepositories` |
| P1-08 | Schema 版本管理 | 完成 | `data/gsp/schema/GspSchema.kt`:`SchemaVersion` 比较、`SchemaCheck`、`MapMigration` 接口、迁移链查找与应用 |
| P1-09 | 单元 + 集成测试 | 完成 | `app/src/test/java/com/reimei/intersect/data/gsp/` 9 个文件、**139 例**;T01–T20 全覆盖;报告见 `docs/gsp/GSP_LITE_PHASE1_TEST.md` |
| P1-10 | 文档 & 验收交付 | 完成 | 数据规范 + 架构审查 + 测试报告 + 本报告 |

## 2. 未完成项 / 明确排除

- **真机验证未做**:本层无 UI、无页面入口,一期不接任何链路;构建(`assembleDebug`)通过即可交付,
  未在设备上启动应用做冒烟(按本项目既有约定,改数据层不做截图验证)。
- **地图导入、GIS 计算、寻路、通行会话、UI、时间倍速**等按任务书要求**未实现**(只留数据结构与接口)。
- **未与 `data/world` 打通**:叙事用的「当前地点」(`WorldState.location`)与 GSP 的 `LocationId`
  之间没有映射层,这是二期设计问题(见架构报告第 4 节)。
- **未知字段不保留**:解析时忽略且不落回(换取「写入确定性」)。若二期需要「原样保真转发外部文档」,
  得在模型上加扩展字段容器,不在本期范围。

## 3. 新增文件

主源码(`app/src/main/java/com/reimei/intersect/`):

| 文件 | 行数 | 职责 |
| --- | --- | --- |
| `data/gsp/GspException.kt` | 53 | 密封异常族(未找到 / 已存在 / 校验失败 / 版本不支持 / 格式错 / 存储错) |
| `data/gsp/GspTime.kt` | 105 | ISO-8601 UTC 生成与解析(真实日历校验)+ `GspClock` 时钟抽象 |
| `data/gsp/model/MapData.kt` | 68 | 聚合根 + `MapId` |
| `data/gsp/model/Location.kt` | 45 | 地点 + `LocationType` + `LocationId` |
| `data/gsp/model/SpatialRelation.kt` | 46 | 空间关系 + `Direction` + `RelationId` |
| `data/gsp/model/TravelConstraint.kt` | 61 | 通行限制 + `Availability` + `TravelModes` + `ConstraintId` |
| `data/gsp/model/DataSource.kt` | 51 | 来源(可扩展字符串)+ 已知/ AI 判定 |
| `data/gsp/model/Confidence.kt` | 35 | 置信度 + `ConfidenceLevel` |
| `data/gsp/model/DistanceRange.kt` | 71 | 距离区间 + 精度 + 标准单位表 |
| `data/gsp/model/SpatialPosition.kt` | 52 | 坐标 + 边界 |
| `data/gsp/schema/GspSchema.kt` | 158 | 版本策略 + 迁移链 |
| `data/gsp/serialization/GspCodec.kt` | ~600 | JSON 编解码 + 缩进输出 + 往返自检 |
| `data/gsp/validation/GspValidationResult.kt` | 43 | 校验报告 |
| `data/gsp/validation/GspValidator.kt` | ~380 | 四组校验规则 |
| `data/gsp/storage/MapStorage.kt` | 32 | 存储抽象 |
| `data/gsp/storage/FileMapStorage.kt` | ~160 | 文件实现(原子写)+ 内存实现 |
| `data/gsp/storage/GspStorage.kt` | 34 | 真机装配点(唯一 Context 依赖) |
| `data/gsp/repository/MapRepository.kt` | 67 | 仓储接口 |
| `data/gsp/repository/DefaultMapRepository.kt` | ~300 | 仓储实现 + 工厂 |

测试(`app/src/test/java/com/reimei/intersect/data/gsp/`):`GspFixtures.kt`(样例夹具)、
`GspAcceptanceTest.kt`(T01–T20,20)、`GspRepositoryTest.kt`(26)、`GspMigrationEndToEndTest.kt`(7)、
`GspValidatorTest.kt`(29)、`GspCodecTest.kt`(23)、`GspSchemaTest.kt`(15)、`GspStorageTest.kt`(11)、
`GspTimeTest.kt`(8)。

文档:`docs/gsp/GSP_LITE_PHASE1_SPEC.md`(数据规范)、`GSP_LITE_PHASE1_ARCH.md`(架构审查)、
`GSP_LITE_PHASE1_TEST.md`(测试报告)、`GSP_LITE_PHASE1_DELIVERY.md`(本报告)。

## 4. 修改的既有文件

**无。** 没有改动 `MainViewModel`、UI、`ChatService`、`data/world`、`build.gradle` 等任何既有文件。

## 5. 新增依赖 / 数据库变更 / 业务影响

- 新增依赖:**无**(复用 `data/time/MiniJson.kt`、`AppLog`、`kotlinx.coroutines`)。
- 数据库变更:**无**(不用 Room / SQLite;地图存私有目录文件)。
- 业务影响:**当前为零**(未接线,不影响任何现有功能与界面)。
  运行期唯一副作用:首次写入创建 `files/gsp/maps/`;解析告警写入 `AppLog`(`GspRepo` tag)。
- 磁盘占用:每张地图一个 JSON 文件(缩进格式,便于人工排查)。

## 6. 测试结果

全量:`:app:testDebugUnitTest` → **651 例 / 0 失败 / 0 跳过**(基线 512 例 + 本期新增 139 例);
`:app:assembleDebug` → BUILD SUCCESSFUL。逐层说明与未覆盖项见 `docs/gsp/GSP_LITE_PHASE1_TEST.md`。

任务书用例逐条对应(`GspAcceptanceTest`,每个用例号就是一个测试方法):

| 用例 | 测试方法 | 覆盖点 | 结果 |
| --- | --- | --- | --- |
| T01 | `t01_create_map_object` | `MapData.create` 默认值与版本号 | 通过 |
| T02 | `t02_create_location_object` | 地点可不带坐标/边界(不补 `(0,0)`) | 通过 |
| T03 | `t03_create_spatial_relation` | 关系字段与距离区间 | 通过 |
| T04 | `t04_create_travel_constraint` | 无通行信息默认 `unknown` | 通过 |
| T05 | `t05_json_serialization` | 关键片段存在、整数距离写成 `5` | 通过 |
| T06 | `t06_json_deserialization` | 规范样例解码 == 手写模型 | 通过 |
| T07 | `t07_json_round_trip` | 往返相等 + 二次往返字节稳定 | 通过 |
| T08 | `t08_duplicate_location_id_rejected` | 重复 Location id → 拒绝(`LOCATION_ID_DUPLICATE`) | 通过 |
| T09 | `t09_invalid_location_reference_rejected` | 引用不存在地点 → 拒绝(`RELATION_REF_UNKNOWN`) | 通过 |
| T10 | `t10_negative_distance_rejected` | 负距离 → 拒绝(`DISTANCE_NEGATIVE`) | 通过 |
| T11 | `t11_unknown_distance_saved` | `null` 距离与 `accuracy=unknown` 原样保存(不补 0) | 通过 |
| T12 | `t12_unknown_availability_saved` | `unknown` 通行状态与未知 `mode` 原样保存 | 通过 |
| T13 | `t13_map_write` | 落盘存在 + 返回值一致 | 通过 |
| T14 | `t14_map_read` | 单读 / 列表读 / 单地点读 | 通过 |
| T15 | `t15_map_update` | 改名生效、`updatedAt` 重写、`createdAt` 保留 | 通过 |
| T16 | `t16_map_delete` | 删除后读不到、文件消失、重复删除报 `MapNotFound` | 通过 |
| T17 | `t17_data_survives_restart` | 新建 storage + repository 实例(模拟重启)后仍可读 | 通过 |
| T18 | `t18_unknown_schema_version_detected` | `2.0.0` → `UnsupportedSchema`,不静默兼容 | 通过 |
| T19 | `t19_failed_transaction_leaves_no_partial_write` | 校验失败 / 写盘抛异常两种情形下磁盘**逐字节不变** | 通过 |
| T20 | `t20_multi_map_isolation` | 两张地图互不污染、列表有序 | 通过 |

编号之外的补充覆盖(见其余 6 个测试类):

- 序列化:`GspCodecTest` 23 例 —— 未知字段/未知枚举降级并告警、距离缺 `min/max` 判为「无距离信息」、
  缺 `unit` 保留数值但单位留空交给校验器拦、坏 JSON/根不是对象/缺 mapId 抛 `Format`、转义往返、
  坐标与边界往返、metadata 类型过滤、`NaN/Infinity` 拒绝写出、单位大小写原样保留。
- 校验:`GspValidatorTest` 29 例 —— 每条错误码的正反例、`affectedIds` 口径、`unknown` 不改写、
  AI 高可信告警(含大小写绕过)、空间距离 ≠ 路线距离提示、非有限数值一律 error、平面坐标非负、校验器纯函数性。
- 版本:`GspSchemaTest` 15 例 —— 版本解析/比较、四种 `SchemaCheck`、多跳链、缺口、倒退迁移、`applyChain`/`retag`。
- 存储:`GspStorageTest` 11 例 —— 文件名转义与反解、`../` 攻击仍落在根目录、覆盖写不留 `.tmp`、列表过滤。
- 仓储:`GspRepositoryTest` 26 例 —— CRUD 边界、删地点联动清关系并置空子地点上级、20 条并发写不丢更新、
  坏 JSON/地图 id 不一致报 `Format`、**读不出实体的文档拒绝被覆盖写**、未知字段不阻塞读写、
  `getAllMaps` 点名失败。
- 迁移:`GspMigrationEndToEndTest` 7 例 —— 见 `docs/gsp/GSP_LITE_PHASE1_TEST.md` 第 4 节。
- 时间:`GspTimeTest` 8 例 —— epoch 零点、偏移等价、往返、非法输入、真实日历(拒绝 `02-30`)。

## 7. 代码审查(BUILD 后自查)发现并修复的问题

| 级别 | 问题 | 修复 |
| --- | --- | --- |
| HIGH | `NaN`/`Infinity` 能穿透校验并写出**无法再解析**的地图文件(一次写入毁掉整张图) | 校验器新增 `DISTANCE_NOT_FINITE` / `CONFIDENCE_SCORE_NOT_FINITE` / 坐标非有限检查(均为 error);序列化层对非有限值直接抛 `Format` |
| HIGH | 读-改-写会**静默删除**解析失败的实体(解码告警在仓储层被丢弃) | `GspCodec.decodeMapValueDetailed` 统计 `droppedEntities`;仓储一旦发现丢过实体就拒绝覆盖写并报错;告警并入校验报告 + `AppLog` |
| MEDIUM | `rename` 失败时「先删目标再改名」会把地图弄丢 | 改为:失败时**保留**唯一临时文件并在错误信息里给出路径,绝不删目标 |
| MEDIUM | 临时文件名固定 → 跨实例并发写可能 rename 出半截文件 | 改用 `File.createTempFile` 唯一临时文件 |
| MEDIUM | `CancellationException` 被包成存储失败(违反项目取消约定) | 显式上抛 |
| MEDIUM | 缺 `unit` 时默认补 `km`(量纲错误被「洗白」) | 与缺 `min/max` 一致:判为「无距离信息」并告警 |
| MEDIUM | 平面坐标 `x/y` 未校验(与 KDoc 承诺不符) | 补非负与有限检查 |
| MEDIUM | AI 来源判断按字节相等,`AI_Inferred` 可绕过 | `DataSourceTypes.canonical/isKnown/isAi` 规范化判定 |
| MEDIUM | 迁移分支零覆盖 | 新增 `GspMigrationEndToEndTest`(7 例):预置 0.9.0 文件 + 注入迁移 → 读出 → 落盘为 1.0.0 → 脱离迁移表仍可读,并覆盖「只读不改盘」「链缺口拒绝」「迁移纯函数」 |
| LOW | 缩进输出的 **键** 未转义控制字符(可产出非法 JSON) | 键改用 MiniJson 的转义写入 |
| LOW | 缺 `schemaVersion` 时静默兜底 | 解析层加告警(仓储层仍然拒绝) |
| LOW | 校验器忽略仓储注入的迁移表 | `validate(map, decodeWarnings, migrations)` |
| LOW | `GspTime` 不校验月份天数 | 真实日历校验 |
| LOW | `locks` 只增不减、`filesOf` 会把 `.tmp` 打进备份、`delete` 里的死 try/catch | 逐条修掉 |

## 8. 已知问题与限额

1. **跨实例并发写**:`Mutex` 只在仓储实例内生效(`MapRepositories.file` 每次新建实例)。
   跨实例同时写同一张地图时,最坏是「后写覆盖先写」的丢更新 —— 不会出现半截文件(唯一临时文件 + 原子 rename 兜底)。
   如果二期要强一致,把 `MapRepositories.file` 改成进程内单例即可(一行改动)。
2. **目录 fsync 未做**:rename 后没有对父目录 `fsync`,极端掉电场景下目录项可能回退(内容文件仍在)。
3. **`getAllMaps` fail-fast**:一份坏文件会让列表整体失败(有意选择,见 KDoc);一期没有「逐文件降级 + 告警列表」的返回类型。
4. **解析告警默认不可见**:`getMap` / `getAllMaps` 返回 `Result<MapData>`,告警只进 `AppLog`;
   要拿到告警与「读不出来的处数」得用 `getMapDetailed()`(返回 `GspDecoded`)。二期 UI 展示需自己选接口。
5. **未知字段不保留**:解码时忽略,写回时不存在(见第 2 节)。
6. **`metadata` 只支持扁平字符串**:嵌套结构留给下一版规范。
7. **边界不做几何校验**:不查自交、不算面积、不算包含(不做 JTS,符合一期排除项)。
8. **未接 UI / 未真机验证**(见第 2 节)。

## 9. 建议的下一步(二期)

1. 用 `Location.position` / `boundary` 承接 GeoJSON / KML 导入(导入器只负责「外部格式 → `MapData`」,
   校验与落盘复用本层)。
2. AI 地图理解产出统一走 `DataSource(ai_inferred)` + 低/中置信度,写入前必过校验器;
   `AI_SOURCE_HIGH_CONFIDENCE` 升格为 error 的时机由二期产品策略定。
3. 寻路/空间计算只读 `SpatialRelation.spatialDistance`,路线距离与通行时间另建实体(不要复用 `DistanceRange`)。
4. 若地图规模继续增长,再评估「按实体分表(Room)+ 文档缓存」;现在的文件方案在几十张地图量级没有压力。
