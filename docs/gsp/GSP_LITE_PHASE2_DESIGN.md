# GSP-Lite 第二阶段 —— 地图数据导入:设计方案与任务拆分

> 本轮**只出设计**,不写实现代码。阶段一代码一行不改。
> 阶段一基线:`docs/gsp/GSP_LITE_PHASE1_SPEC.md`(规范 v1.0.0)、`data/gsp/`(2372 行,139 例测试)、
> `docs/gsp/GSP_LITE_PHASE1_DELIVERY.md`(交付报告)。

## 1. 阶段一复审结论(设计的起点)

### 1.1 可以直接复用的

| 组件 | 复用方式 |
|---|---|
| `MapData` / `Location` / `SpatialRelation` / `TravelConstraint` | 导入的**最终产物**,结构不改 |
| `DataSource`(`map_import` 已预留) | 导入数据的来源标记 |
| `Confidence` | AI 抽取结果的置信度载体 |
| `GspValidator` | 导入流水线的**最后一道门**,唯一判定「能不能落盘」 |
| `GspCodec` | 落盘编码;不改 |
| `MapRepository`(唯一读写入口 + 校验门禁 + Mutex) | 导入**只允许**通过 `createMap` / `updateMap` / `mutate` 提交 |
| `SceneConfig.FIELD_MAX_CHARS` | 名称/描述长度上限,导入期就要截断告警,别等校验期 |
| `ChatService.askOnce` | AI 语义补全走这一次性 prompt 通道,不新造网络层 |
| `BugLog` / `AppLog` | 导入过程的可观测性 |

### 1.2 阶段一留下的、二期必须先解决的三件事

1. **`getAllMaps` fail-fast**:一份坏文件让整表失败。导入器要列「有哪些地图可选」,这条会挡住它。
2. **`unreadable > 0` 时没有修复通道**:导入到一份已经丢过内容的地图上,`updateMap` 会被拒。
   二期需要一个显式的「以导入结果整份重建」语义(`replaceMap`),而不是绕过门禁。
3. **`MapRepositories.file` 每次新建实例**:导入是长任务,同一份地图可能被导入器与界面同时写,
   需要进程级单实例装配点。

### 1.3 阶段一明确不做、二期也仍然不做的

GeoJSON / KML / KMZ 的**几何语义计算**(JTS)、方向/距离自动推算、通行时间估算、寻路、
地图渲染、与 `data/world` 当前地点的实时同步。二期只解决「把外部数据变成一份合格的 GSP 文档」。

## 2. 总体架构:四段流水线

```
外部文件 ──(1 抽取 Extract)──> UnifiedMapData ──(2 补全 Enrich)──> UnifiedMapData'
                                                                    │
                                     (3 规范化 Normalize) <──────────┘
                                                    │
                                     (4 提交 Commit) ──> MapRepository ──> MapData(磁盘)
                                                    │
                                            GspValidator(唯一门禁)
```

**核心主张:`UnifiedMapData` 不是 `MapData`。**

`MapData` 是**已验证的正式事实**(能落盘、能被寻路信任);
`UnifiedMapData` 是**候选数据**(可能不完整、字段可能是 AI 猜的、可能带一堆告警)。
两者分开的意义在于:阶段一的「写严格」门禁不会被导入流程稀释 —— 候选数据再脏,
也得先过 §5 的规范化与 §6 的三道校验,才轮得到 `MapRepository` 看见它。

### 2.1 `UnifiedMapData`(新,`data/gsp/import/model/`)

```kotlin
/** 导入流水线内部的候选地图。字段与 MapData 同构,但每个值都带「从哪来」。 */
data class UnifiedMapData(
  val externalId: String,                       // 源文件的稳定标识(用于幂等)
  val name: String,
  val description: String?,
  val locations: List<CandidateLocation>,
  val relations: List<CandidateRelation>,
  val constraints: List<CandidateConstraint>,
  val origin: ImportOrigin,                     // 文件类型 + 文件名 + 大小 + hash
  val extractorWarnings: List<ImportIssue>,     // 抽取阶段的问题(程序侧)
  val enricherWarnings: List<ImportIssue>,      // 补全阶段的问题(AI 侧)
)
```

与原模型的差别(**每条都有理由,不是随手加的**):

| 差别 | 理由 |
|---|---|
| 每个实体都包一层 `Candidate*`,`value` 是 `MapData` 实体的**近似**(可空字段更多) | 导入期大量字段本来就不知道;直接构造 `Location` 会迫使抽取器编造 `id`、`source` 等必填项 |
| `Candidate*` 带 `provenance: Map<FieldName, FieldOrigin>` | 「这个名字是文件里写的,还是 AI 猜的?」必须在提交前看得见,否则用户没法判断该不该确认 |
| 没有 `schemaVersion` / `createdAt` / `updatedAt` | 这三个是**落盘期**由 `MapRepository` 生成的,导入期不该有;候选数据不是文档 |
| 带 `extract + enrich` 两段问题清单 | 阶段一已有 `GspValidationResult`,但那是「能不能写」的判定;导入还需要「抽不出来什么」的说明,两件事不能混 |

`FieldOrigin` 四值:`USER_FILE`(文件里明确写的)/ `PROGRAM_DERIVED`(程序推导,如父区域反推)/
`AI_INFERRED`(AI 语义补全)/ `DEFAULTED`(用了默认值 —— 提交前应当被用户看见)。
**`AI_INFERRED` 与 `DEFAULTED` 的数量直接进导入报告**,作为「这份地图有多少不是文件说的」的量化指标。

### 2.2 统一导入接口(新,`data/gsp/import/`)

```kotlin
/** 一个适配器只干一件事:把某种外部格式变成候选数据。不做校验、不落盘、不调 AI。 */
interface MapImporter<in S : ImportSource> {
  val format: ImportFormat            // GEOJSON / KML / GMAP_JSON / CSV / IMAGE / PDF
  val formatsVersion: String          // 适配器自身的版本(数据规范变了要能追溯)
  fun canHandle(source: S): Boolean
  suspend fun extract(source: S): ImportResult<UnifiedMapData>
}

/** 导入源:文件、图片、PDF 共用。 */
sealed interface ImportSource {
  data class Document(val file: ImportedFile, val hint: ImportHint?) : ImportSource
  data class Raster(val page: RasterPage, val hint: ImportHint?) : ImportSource
}

/** 导入结果:成功带数据与问题清单,失败带可定位原因(不让调用方靠 message 猜)。 */
sealed interface ImportResult<out T> {
  data class Ok<T>(val value: T, val issues: List<ImportIssue>) : ImportResult<T>
  data class Fail(val reason: ImportFailure, val issues: List<ImportIssue>) : ImportResult<Nothing>
}

data class ImportIssue(
  val severity: Severity,             // ERROR / WARNING / INFO
  val code: String,                   // 稳定错误码,如 IMAGE_NO_TEXT_LAYER
  val message: String,                // 给人看(中文,走 i18n)
  val location: String? = null,       // 哪个地点/哪一行
)

/** 编排器:抽取 → (可选)补全 → 规范化 → 校验 → 预览。**不落盘**。 */
interface MapImportPipeline {
  suspend fun prepare(
    source: ImportSource,
    options: ImportOptions,
  ): ImportResult<ImportPreview>

  /** 用户确认后才调用;内部只走 MapRepository。 */
  suspend fun commit(preview: ImportPreview, target: CommitTarget): Result<MapData>
}

data class ImportOptions(
  val aiEnrichment: Boolean = false,   // 出厂关闭,与 PreModelConfig 同一纪律
  val aiApiKeyId: String? = null,
  val overwriteExisting: Boolean = false,
  val dryRun: Boolean = true,          // 默认只出预览
)
```

分工是硬的:**`MapImporter` 不碰磁盘、不碰网络、不碰 AI**。这保证适配器可以纯函数式单测
(阶段一的 `GspCodec` / `GspValidator` 也是这么测的,一个 Context 都不用)。

### 2.3 `ImportPreview`(给用户看的确认界面数据)

```kotlin
data class ImportPreview(
  val candidate: UnifiedMapData,
  val validation: GspValidationResult,     // 阶段一的校验报告,原样复用
  val summary: ImportSummary,              // 地点/关系/限制各多少,AI 推断几项,默认值几项
  val conflicts: List<ImportConflict>,     // 与目标地图已有数据的冲突
  val commitTarget: CommitTarget,          // 新建 / 整份覆盖 / 合并
)
```

`ImportConflict` 三类:`ID_COLLISION`(同 id 不同内容)、`NAME_COLLISION`(同名不同 id)、
`REFERENCE_MISSING`(关系指向的地点在目标地图里不存在)。**冲突不自动解决**,一律让用户选
「保留现有的 / 用导入的 / 两个都要(改名)」。

## 3. 适配器规划

### 3.1 结构化格式(纯程序,无 AI)

| 适配器 | 输入 | 抽取内容 | 注意 |
|---|---|---|---|
| `GeoJsonImporter` | `.geojson` / `.json` | Point → `SpatialPosition`;Polygon → `Boundary`;`properties.name` → 名称;`properties` 其余键 → `metadata`(仅字符串值) | **只抽几何,不推关系**:GeoJSON 里没有「A 在 B 北边」这种语义。方向与距离一律留空 |
| `KmlImporter` | `.kml`(KMZ 在二期只解 ZIP 取第一个 `.kml`) | Placemark → 地点;`description` → 描述;LineString 只记成「轨迹」忽略 | 坐标顺序是 `lon,lat,alt`,写反是常见坑,要有测试钉住 |
| `GmapJsonImporter` | 本工程自研的简化 JSON | 全字段 | 用于「先把手工整理的表导进来」,也是图片/PDF 抽取器的人工兜底格式 |
| `CsvImporter` | `.csv`(带表头) | 每行一个地点;表头约定 `id,name,type,subtype,parent,lon,lat,desc` | 无表头直接失败,不做猜列 |

**统一纪律**:几何有就存几何,没有就**留 null**;绝不因为给了坐标就顺手算距离/方向
(阶段一规范 §4.2 的语义硬约束,二期不许破)。

### 3.2 图片(视觉)

二期的目标是**跑通通道**,不是追求识别率:

- **抽取方式**:图片 → AI 视觉(经 `ChatService.askOnce` 的多模态通道)→ 只输出
  「候选地点名 + 类型 + 图上大致相对位置(九宫格描述)」,**不要求像素坐标**。
- **不做**:OCR 文字重建地图、图例解析、比例尺换算、从图上算真实距离。
  图上量出来的像素距离**不是空间距离**,一律留空。
- **来源标记**:`DataSource(type = "ai_visual_extraction")`,`confidence.level` 最高 `medium` ——
  阶段一校验器已对「AI 来源 + high」发告警,这里主动不踩。
- **必须人工确认**:每个地点都要在预览里逐条勾选;默认全不勾(避免「一路确定」把幻觉写进地图)。

### 3.3 PDF(文本 + 视觉)

- **优先取文本层**:有文本层就抽文本,再走 AI 语义抽取(便宜、可复现);
- **没有文本层**:降级为「按页渲染成图片 → 走 3.2」,并在报告里明确写
  `IMAGE_NO_TEXT_LAYER` 告警 —— 用户要能看到「这份 PDF 是扫描件,识别全靠猜」;
- **不做**:版式还原、表格结构识别、坐标网格解析。

## 4. 职责边界(方案的核心,必须写死)

| 环节 | 谁做 | 允许产出 | 禁止 |
|---|---|---|---|
| 格式解析(解 ZIP、读 XML/JSON/CSV、解码图片) | **纯程序** | 候选地点/几何/名称/描述 | 推导语义关系、补默认值 |
| 几何与坐标处理(坐标系识别、字节级校验) | **纯程序** | `SpatialPosition` / `Boundary` | 坐标系换算、距离计算 |
| 语义抽取(从自由文本/图片里认出「这是什么地方」) | **AI(可选,默认关)** | 候选地点名、类型、候选关系、`AI_INFERRED` 标记 | 直接决定 id、直接写正式数据、给 `high` 置信度 |
| 规范化(去空白、长度截断、id 生成去重、单位统一到标准表) | **纯程序** | 结构合法的候选数据 | 补全缺失的数值(距离/坐标未知就留 null) |
| 质量校验(引用完整性、语义硬约束、版本) | **纯程序**(阶段一的 `GspValidator`) | `GspValidationResult` | 自动修正数据 |
| 提交(落盘、事务、并发) | **纯程序**(`MapRepository`) | `MapData` | 接受未过校验的数据 |
| 最终确认 | **用户** | 保留 / 修改 / 放弃 | 被跳过(AI 抽取项默认不勾选) |

三条不可让步的红线:

1. **AI 的产出永远进 `Candidate*`,永远打 `AI_INFERRED`**。要变成事实,先过用户确认,再过 `GspValidator`,
   再过 `MapRepository`。三道门,一道都不能省。
2. **未知就是 null**。导入器不许「补一个看起来合理的值」,校验器也不许把它变成 `unknown` 之外的任何值。
3. **导入不改正式状态直到 commit**。预览期间磁盘上零变化;`dryRun` 是默认值。

## 5. 规范化规则(程序侧,先定下来才写代码)

1. **id 生成**:优先用源文件里 ID 类字段;没有就用「名称 hash + 类型」,同图内重复时追加
   `_2`、`_3`(顺序稳定,不依赖 HashMap 迭代次序 —— 阶段一吃过这个亏)。
2. **名称**:去首尾空白;超 `SceneConfig.FIELD_MAX_CHARS` 截断并记 `WARNING`;
   含阿拉伯数字**不拦**(AI 提案才拦,那里是注入文本的约束;导入是人给的数据,拦了反而丢信息)。
3. **类型映射**:`forest` → `type=terrain, subtype=forest`;映射表显式写在代码里,不做模糊匹配。
4. **单位**:只接受阶段一 §4.7 的标准单位;其它单位**不猜量纲**,`spatialDistance = null` + 告警。
5. **引用**:关系/限制引用的地点必须在本候选集内;缺了**不自动创建**该地点,直接记 `REFERENCE_MISSING`。
6. **幂等**:同一文件导入两次,生成同一组 id(靠 §5.1 的稳定规则 + `externalId`),
   第二次走 `ID_COLLISION` 交给用户决定,不产生重复条目。

## 6. 校验三道门

| 门 | 时机 | 失败处理 |
|---|---|---|
| 抽取期自检 | 每个 `MapImporter` 返回前 | 整份失败:`ImportFailure.FORMAT` / `UNSUPPORTED` / `TOO_LARGE` |
| 预览期校验 | `prepare` 末尾,调阶段一 `GspValidator` | 出 `ERROR` 时预览仍返回(让用户看到错在哪),但 `commit` 拒绝 |
| 提交期校验 | `MapRepository` 内部 | 阶段一既有门禁,一字节不落盘 |

新增的错误码(导入域,不与阶段一冲突,前缀 `IMPORT_`):
`IMPORT_FILE_TOO_LARGE`、`IMPORT_FORMAT_UNSUPPORTED`、`IMPORT_EMPTY_MAP`、
`IMPORT_ID_GENERATION_EXHAUSTED`、`IMPORT_AI_UNAVAILABLE`、`IMPORT_PDF_NO_TEXT_LAYER`、
`IMPORT_IMAGE_NO_TEXT`、`IMPORT_CONFLICT_UNRESOLVED`。

## 7. 任务拆分

依赖关系:**T1 → T2/T3 → T4/T5 → T6 → T7 → T8**;T9/T10 可并行。

| 编号 | 任务 | 产出 | 验收标准 | 依赖 |
|---|---|---|---|---|
| P2-01 | 修 `getAllMaps` fail-fast | `MapRepository.getAllMapsDetailed()` 返回逐文件结果 | 一份坏文件不再让整表失败;有测试 | — |
| P2-02 | 进程级地图仓储装配点 | `MapRepositories.shared(context)` 单实例 | 同进程两次调用拿到同一实例;导入器与界面并发写不丢数据 | — |
| P2-03 | `replaceMap` 语义 | `MapRepository.replaceMap(map, allowLoss = true)` | 显式传入 `allowLoss` 才允许覆盖丢过内容的地图;默认仍拒绝 | P2-01 |
| P2-04 | 候选模型 + `FieldOrigin` | `data/gsp/import/model/` | 纯数据类,单测钉住「默认值不冒充文件值」 | — |
| P2-05 | 统一接口骨架 | `MapImporter` / `ImportSource` / `ImportResult` / `ImportIssue` / `ImportPreview` | 无实现,只有契约 + KDoc;`ImportIssue.code` 全部登记成常量 | P2-04 |
| P2-06 | `GmapJsonImporter` | 自研 JSON 适配器 | 全字段往返;坏结构给可定位失败 | P2-05 |
| P2-07 | `CsvImporter` | 带表头 CSV | 无表头失败;缺列降级为 null + 告警 | P2-05 |
| P2-08 | `GeoJsonImporter` | Point / Polygon | 坐标顺序、越界、非有限值三类边界有测试;**不推关系** | P2-05 |
| P2-09 | `KmlImporter` | Placemark(含 KMZ 解包) | `lon,lat` 顺序正确;KMZ 只取第一个 `.kml` | P2-08 |
| P2-10 | 规范化器 | `CandidateNormalizer`(纯函数) | id 稳定生成、长度截断、单位白名单、引用检查,每条规则一个测试 | P2-04 |
| P2-11 | 冲突检测 | `ConflictDetector`(纯函数) | 三类冲突各有正反例;不自动解决 | P2-10 |
| P2-12 | 导入编排器 | `DefaultMapImportPipeline` | 四段流水线串起来;`dryRun` 默认;`commit` 只走 `MapRepository` | P2-06..P2-11 |
| P2-13 | AI 语义补全(默认关) | `SemanticEnricher` | 关闭时零请求;失败降级为「不补全」;AI 产出全部 `AI_INFERRED` | P2-12、`ChatService.askOnce` |
| P2-14 | 图片适配器 | `ImageMapImporter` | 无 AI 时明确失败(`IMPORT_AI_UNAVAILABLE`);识别结果全部待确认 | P2-13 |
| P2-15 | PDF 适配器 | `PdfMapImporter` | 有文本层走文本;没有则降级 + `IMPORT_PDF_NO_TEXT_LAYER` | P2-14 |
| P2-16 | 导入界面 | 选文件 → 预览(统计 + 冲突 + 逐条勾选)→ 提交 | 未勾选的 AI 候选不进 commit;提交后地图可读 | P2-12 |
| P2-17 | 文档与测试报告 | `GSP_LITE_PHASE2_SPEC/DELIVERY/TEST` | 与代码一致;用例数如实 | 全部 |

**建议先做的三件(P2-01 / P2-02 / P2-03)都是阶段一欠下的技术债**,不做它们,导入器会在
「列地图失败」「并发写丢失」「坏地图无法重建」这三处踩坑。

## 8. 测试策略

- **适配器**:全部纯函数式,喂字符串/字节数组,不碰 Android、不碰网络。每类格式至少一条
  「真实样例文件的手抄内容」作为夹具,与阶段一 `GspFixtures.SAMPLE_JSON` 同一套路。
- **规范化 / 冲突检测**:纯函数,逐条规则正反例。
- **编排器**:注入假适配器与假 `ask`(阶段一 `GspMigrationEndToEndTest` 已示范注入空迁移表),
  不跑真实网络。
- **AI 补全**:只测「关闭时不发请求」「失败降级」「产出全部标记 `AI_INFERRED`」三条,不测识别质量。
- **图片 / PDF**:真机才有的解码能力(Android Bitmap / PdfRenderer)不放进 JVM 单测;
  用接口隔离成 `RasterPage` 抽象,单测只覆盖抽象层之上的逻辑。

## 9. 已知风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| AI 视觉识别幻觉,产出大量不存在的地点 | 用户被垃圾数据淹没 | 默认不勾选 + 置信度上限 medium + 逐条确认 |
| GeoJSON 体积大(几十万顶点) | OOM / 卡死 | 抽取期设顶点上限(`IMPORT_FILE_TOO_LARGE` 之外的独立阈值),超限只取边界简化点并告警 |
| 坐标系混用(WGS-84 与虚构平面坐标) | 距离全错 | 阶段一已是「两套坐标系互不换算」,导入器只如实存,决策留给用户 |
| 同一份地图被导入器与界面同时写 | 覆盖丢数据 | P2-02 进程级单实例 + 阶段一既有的 per-mapId Mutex |
| PDF/图片解码在低端机上慢 | 主线程卡顿 | 全流程 `Dispatchers.IO` + 进度回调;不做后台批处理(二期不需要) |

## 10. 本轮明确不做

- 地图渲染、地图编辑器 UI;寻路与通行时间;**与 `data/world` 当前地点的实时映射**;
- GeoJSON 的 JTS 几何计算(拓扑关系、包含判断、最短路径);
- 从图片/PDF 里自动推空间距离或通行时间;
- 批量导入(一次一个文件);
- 导入历史与撤销(只留 `metadata` 里的来源标记,便于人工追溯)。
