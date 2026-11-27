# GSP-Lite 阶段一 测试报告

日期:2026-11-22 | 规范版本 `1.0.0` | 被测范围:`data/gsp/`(模型 / 序列化 / 校验 / 版本 / 存储 / 仓储)

## 1. 结论

| 项 | 结果 |
| --- | --- |
| `:app:testDebugUnitTest` | **651 例 / 0 失败 / 0 跳过**(其中 `data/gsp` 139 例) |
| `:app:assembleDebug` | **BUILD SUCCESSFUL**(`app-debug.apk`,`com.reimei.intersect.beta`) |
| 任务书验收用例 T01–T20 | **20/20 通过**(每个用例号对应 `GspAcceptanceTest` 里一个测试方法) |
| 真机 / instrumented 测试 | 未运行(本层无 UI、无入口;按项目约定 `androidTest` 需设备,不自动跑) |

复现命令:

```sh
sh gradlew :app:testDebugUnitTest :app:assembleDebug --offline
# 结果目录 app/build/test-results/testDebugUnitTest/TEST-com.reimei.intersect.data.gsp.*.xml
```

## 2. 测试分层

全部是**纯 JVM** 单测(`runBlocking` + JUnit4),没有 Robolectric、没有 MockK、没有真机依赖:

- 存储用 `InMemoryMapStorage`(与文件实现同一接口);
- 时钟用 `GspClock.fixed(...)`(断言「写进去再读出来完全一样」的前提);
- JSON 用项目自带 `data/time/MiniJson.kt`(`android.jar` 里的 `org.json` 在 JVM 单测中是空实现,用不了)。

| 层 | 测试类 | 例数 | 覆盖点 |
| --- | --- | --- | --- |
| 验收 | `GspAcceptanceTest` | 20 | T01–T20,逐条对应任务书用例 |
| 集成 | `GspRepositoryTest` | 26 | CRUD 边界、联动删除、并发写、失败不落盘、拒绝覆盖写、未注入迁移时拒绝 |
| 集成 | `GspMigrationEndToEndTest` | 7 | 预置 0.9.0 文件 + 注入迁移 → 读出 → 落盘为 1.0.0 → 脱离迁移表仍可读 |
| 单元 | `GspCodecTest` | 23 | 编解码、未知字段/枚举降级、坏输入、转义、非有限值拒绝 |
| 单元 | `GspValidatorTest` | 29 | 每条错误码正反例、`affectedIds` 口径、`unknown` 不改写、AI 高可信告警 |
| 单元 | `GspSchemaTest` | 15 | 版本解析/比较、`SchemaCheck` 四态、多跳链、缺口、倒退迁移 |
| 单元 | `GspStorageTest` | 11 | 文件名转义、目录穿越、原子写不留 `.tmp`、列表过滤 |
| 单元 | `GspTimeTest` | 8 | ISO-8601 生成/解析、偏移等价、真实日历校验 |

夹具:`GspFixtures.kt` —— 规范里的样例地图**原样**搬进测试,让「文档样例能读、能校验、能往返」
这件事本身成为一条测试。

## 3. 任务书用例对应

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

## 4. 迁移端到端(审查后补)

一期的迁移注册表是空的,正式代码走不到 `NeedsMigration` 这条路径。`GspRepositoryTest` 里已有两条
最小用例(经迁移读出后写回新版本 / 没有迁移链时拒绝),`GspMigrationEndToEndTest` 补齐分支细节:
预置一份 **0.9.0** 文件(字段名是 `constraints`、另带一个已废弃的 `legacyNote`),注入一条
`0.9.0 → 1.0.0` 迁移,把整条链路跑通:

| 断言 | 结果 |
| --- | --- |
| 旧文件在**未注入迁移**时被拒绝(`UnsupportedSchema`),磁盘不变 | 通过 |
| 注入了完整链 → `getMap` 成功,`constraints` 已变成 `travelConstraints` | 通过 |
| 迁移只在读路径发生:**只读不改盘**(磁盘仍是 0.9.0) | 通过 |
| 触发一次写入后落盘为 `1.0.0`,旧字段与废弃字段都不再出现 | 通过 |
| 再换一个**不带迁移表**的仓储读同一份文件,仍能读(已是当前版本) | 通过 |
| 链缺口(只有 0.8.0→0.9.0)时拒绝 | 通过 |
| 迁移实现是纯函数,重复跑结果一致 | 通过 |

## 5. 关键回归用例(审查修复项)

| 缺陷 | 钉住它的测试 |
| --- | --- |
| `NaN`/`Infinity` 穿透写入门禁,产出无法再解析的文件 | `GspValidatorTest`(非有限数值一律 error)+ `GspCodecTest`(`NaN 与 Infinity 写不进 JSON`) |
| 读-改-写静默删除解码失败的实体 | `GspRepositoryTest`(`读不出来实体的文档拒绝被覆盖写`、`整表结构错位同样拒绝覆盖写`) |
| 缺 `unit` 被默认补成 `km`(量纲被「洗白」) | `GspCodecTest`(`距离缺单位时保留数值但单位留空由校验拦下`)+ `GspRepositoryTest`(写入被校验拦下) |
| `AI_Inferred` 大小写绕过 AI 来源判定 | `GspValidatorTest`(AI 高可信告警的大小写用例) |
| 平面坐标 `x/y` 未校验 | `GspValidatorTest`(非负 + 有限)+ `GspCodecTest`(`平面坐标往返`) |
| 缩进输出键未转义可产出非法 JSON | `GspCodecTest`(`缩进输出会转义元数据键里的控制字符`) |

`CancellationException` 照常上抛这一条只有代码修正,没有专门用例:单测里构造「取消发生在 IO 中」
需要可控的挂起点,收益低于复杂度,留给二期的真机/协程测试。

## 6. 未覆盖与理由

1. **跨实例并发写**:`Mutex` 只在仓储实例内生效,跨实例最坏「后写覆盖先写」;
   测试只覆盖了**单实例** 20 并发写不丢更新。强一致需要把工厂改成进程内单例(见交付报告第 8 节)。
2. **目录 fsync**、**掉电一致性**:JVM 单测无法模拟,只能靠「唯一临时文件 + `rename`」的设计保证。
3. **文件系统异常**:`GspStorageTest` 覆盖了转义与目录穿越,但没覆盖「磁盘满 / 权限拒绝」这类真实 IO 故障
   (用 `InMemoryMapStorage` 注入抛异常可覆盖一部分,已用在 T19)。
4. **真机路径**:`GspStorage.of(context)` 需要 `Context`,单测不引入 Robolectric,因此真机私有目录读写未验证
   (本层不接线,风险为零)。
5. **无覆盖率数字**:本工程 kover 只接在 `ai-*` 模块,GSP 未接入,本报告只给用例级覆盖点。
6. **未接 UI**:因此没有 UI 测试,也没有真机截图核对。
