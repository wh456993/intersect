# GSP-Lite 阶段一 架构审查与适配报告(P1-01)

> 结论先行:**不引入新框架、不新增依赖、不动既有模块**。GSP-Lite 作为 `data/gsp/` 这一层新模块,
> 复用项目既有的序列化底座、文件存储习惯、协程与异常约定、JVM 单测设施。
> 与既有的 `data/world`(叙事空间)是**两层不同东西**,互不替代(见第 4 节)。

## 1. 现状盘点(动手前实际查过的)

| 关注点 | 项目现状 | 结论 |
| --- | --- | --- |
| DI | 没有 DI 框架。全是 `object` 单例 + 构造参数/`Context` 手工注入(`ItemStore`、`SpaceStore`、`MemoryPipeline` 都是这个套路) | GSP 也用 `object` 工厂 + 构造注入:`MapRepositories.file/inMemory` |
| 存储 | 三套并存:SharedPreferences + `org.json`(小份按角色数据)、`SQLiteOpenHelper`(`UsageDb`)、Room(检索向量)、私有目录文件(日志/备份/导出) | 地图是**整份文档**,用私有目录文件;不引 Room |
| 序列化 | 网络报文用 `org.json`;时间子系统另有一套**纯 Kotlin** MiniJson(`data/time/MiniJson.kt`) | GSP 复用 MiniJson(理由见第 3 节) |
| 协程 | `kotlinx.coroutines`,`Dispatchers.IO` + `withContext`;`viewModelScope` 用于页面 | 仓储全部 `suspend` + `withContext(Dispatchers.IO)` |
| 取消约定 | 协程取消照常上抛,不包成失败(`IndexBackfillWorker`、`MemoryPipeline`、`DevApiClient` 都有显式 `catch (CancellationException) { throw e }`) | GSP 同一约定(审查后补上) |
| 异常 | `Result<T>` + 自定义异常,失败一定带原因(`MemoryPipeline.executeBlockingSummary`) | GSP 用 `Result<T>` + `GspException` 密封类 |
| 单测 | JUnit4,跑 **JVM**(`app/src/test`);`android.jar` 里 `org.json` 是空实现 | 序列化/校验/仓储用纯 JVM 代码,真跑得起来(含真文件系统) |
| 日志 | `AppLog`(`INFO/WARN/ERROR` + 详细通道,未 init 时是空操作) | GSP 的解析告警走 `AppLog.warn`,`JVM` 单测里安全空转 |

## 2. 分层与依赖方向

```
repository/DefaultMapRepository  ← 唯一读写入口(Result + suspend + Mutex)
   ├── validation/GspValidator     纯函数:结构 + 引用 + 空间 + 语义
   ├── schema/GspSchema            版本识别 + 迁移链
   ├── serialization/GspCodec      模型 ↔ JSON(复用 data/time/MiniJson)
   └── storage/MapStorage          抽象;FileMapStorage(文件) / InMemoryMapStorage(测试)
model/                             纯数据类,不依赖上面任何一层
```

依赖**只向下**,没有回环:`model` 不认识 JSON,`storage` 不认识模型,
校验器不读盘、不写盘、不改入参。唯一的 `android.content.Context` 依赖在
`storage/GspStorage.of(context)` 这一处,所以整套逻辑在 JVM 单测里可以完整跑。

## 3. 逐项复用决策

| 需求 | 复用什么 | 为什么不用其它 |
| --- | --- | --- |
| JSON 编解码 | `data/time/MiniJson.kt`(`JsonValue`/`Json.parse`/`jobj`/`jstr`...) | `org.json` 在 JVM 单测里是空实现 → 往返一致性一行都测不到;引入 kotlinx.serialization/Gson 要加依赖 + 改 proguard(`app/build.gradle` 的 release 注释已说明这点),收益不够 |
| 存储 | 私有目录文件(`files/gsp/maps/`),与 `AppLog`/`BackupService` 同一棵目录树 | Room 要建表 + KSP + 迁移;地图是**整份文档**、几十上百 KB,放进 BLOB 字段违反「禁止大文件存数据库字段」,也失去单文件可读/可备份的好处。索引也用不上(按 mapId 定位 = 按文件名定位) |
| 时间格式 | `java.util.Calendar` + 手写解析 | minSdk 21 且未开脱糖,`java.time` 在 21/22 不存在;`SimpleDateFormat` 对 `X`(时区符)在旧 API 上支持不全 |
| 并发 | `kotlinx.coroutines.sync.Mutex` + `ConcurrentHashMap` | 不引 RxJava/锁框架;项目已在用协程 |
| 异常 | `Result<T>` + 密封异常 | 与 `MemoryPipeline` 的既有约定一致 |
| 测试 | JUnit4 + `java.nio.file.Files.createTempDirectory` | 仓储要验「真落盘 + 重启可读」,内存假实现做不到;不引 Robolectric |

## 4. 与既有 `data/world`(空间管理器)的边界

两层都叫「空间」,但**不是同一个东西**,刻意分开:

| | `data/world`(已有) | `data/gsp`(本期) |
| --- | --- | --- |
| 语义 | 叙事现场:当前在哪、跟着谁、随行几人 | 地图数据:地点拓扑、空间关系、通行限制 |
| 数据源 | 聊天/导演指令/前置模型实时产生 | 地图导入、人工标注、外部数据(二期) |
| 结构 | 平铺清单 `Space(id, name, followers, description)` | 有坐标/边界/距离/精度/来源/置信度的图 |
| 用途 | 注入 Prompt(不许出现数字) | 空间计算、寻路、通行会话(二期) |

所以 GSP **不去改** `WorldState.location` / `SpaceManager`;二期要不要把「当前地点」对到某个
`LocationId`,是那时候的设计问题(需要一层映射,而不是把两套模型合并)。

## 5. 关键设计取舍(都在代码 KDoc 里写了理由)

1. **一份地图一个文件** → 一次变更天然是一个事务;「校验不过整份拒绝」= 回滚,
   不需要额外的事务 API(T19 靠 `临时文件 + fsync + rename` 与「先校验后写」保证)。
2. **读取宽容、写入严格**:读时未知字段/未知枚举降级 + warning;写时校验器是门禁,
   error 一个都不写盘。**宽容不等于静默**:解析告警会并进校验报告并落日志。
3. **解析期丢过实体就拒绝覆盖写**:读-改-写会把读不出来的实体抹掉,那是不可恢复的静默数据丢失,
   宁可报错让人修文件。
4. **未知版本一律拒绝**:静默兼容的代价是二期拿到一份自己误解的数据去算路。
5. **`getAllMaps` 刻意 fail-fast**:任何一份坏文件就让整个调用失败并点名是哪张,
   不悄悄跳过(跳过等于让上层以为「这张图不存在了」)。这是有意选择,已写进 KDoc。
6. **ID 强类型**(`MapId`/`LocationId`/`RelationId`/`ConstraintId` 四个 `@JvmInline value class`):
   编译期就挡住「把地点 id 当地图 id 传」。

## 6. 对既有工程的影响

- 新增目录只有 `data/gsp/`、`docs/gsp/`、测试目录 `app/src/test/.../data/gsp/`。
- **没有改动任何既有源文件**,没有新增依赖,没有数据库变更,APK 体积不变(纯 Kotlin 代码,无资源)。
- 运行期新增的唯一副作用:首次写入时创建 `files/gsp/maps/` 目录;解析告警写 `AppLog`。
- 未接任何 UI/会话链路,因此不影响现有功能(全量单测 651 例通过,见测试报告与交付报告)。
