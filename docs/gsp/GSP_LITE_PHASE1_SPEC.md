# GSP-Lite 阶段一 数据规范 v1.0.0

> 适用范围:Intersect 空间数据底座(一期)。实现代码在 `app/src/main/java/com/reimei/intersect/data/gsp/`。
> 规范版本常量:`GspSchema.CURRENT = "1.0.0"`。

## 1. 范围

**做**:可序列化、可校验、可持久化、带版本管理的空间数据底座 —— 数据模型、JSON 编解码、校验、文件持久化、CRUD 仓储、版本识别与迁移钩子。

**不做(仅预留接口)**:GeoJSON / KML / KMZ 导入、图片 AI 视觉识别、PDF 提取、OCR、地图自动转换、JTS 几何计算、方向/距离自动计算、通行时间估算、模型前置调用、通行会话、世界时钟、UI、时间倍速控制。

## 2. 文档与存储布局

- 一份地图 = **一个 JSON 文档**(UTF-8,`camelCase`),整份读、整份写。
- 落盘位置:`<应用私有目录>/files/gsp/maps/<escaped mapId>.json`
  (常量:`GspStorage.DIR = "gsp/maps"`)。
- 文件名转义:`[A-Za-z0-9-_]` 之外的字符一律转成 `#XXXX`(四位十六进制 UTF-16 码元),
  因此 mapId 里出现 `/`、空格、中文、`..` 都不会逃出目录。
- 临时文件:每次写入都用 `createTempFile` 生成的唯一 `.tmp`,
  写完 `fsync` 后 `rename` 覆盖正式文件(原子替换)。

## 3. 根对象 MapData

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `schemaVersion` | string | 是 | 规范版本,`major.minor.patch`;缺失或不认识即拒绝加载 |
| `mapId` | string | 是 | 地图唯一 id(模型侧强类型 `MapId`) |
| `name` | string | 是 | 名称(空串能存,校验给 warning) |
| `description` | string? | 否 | 描述 |
| `createdAt` | string | 是 | ISO-8601 UTC,如 `2026-11-22T00:00:00Z` |
| `updatedAt` | string | 是 | 同上;每次写操作由仓储重写 |
| `locations` | Location[] | 否(默认空) | 地点集合 |
| `relations` | SpatialRelation[] | 否(默认空) | 空间关系集合 |
| `travelConstraints` | TravelConstraint[] | 否(默认空) | 通行限制集合 |
| `metadata` | object(string→string) | 否(默认空) | 扩展元数据;一期只接受字符串值 |

## 4. 实体

### 4.1 Location

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | string | 是 | 地图内唯一(模型侧 `LocationId`) |
| `name` | string | 是 | 名称 |
| `aliases` | string[] | 否 | 别名 |
| `type` | enum | 否(默认 `other`) | `region` / `terrain` / `poi` / `settlement` / `facility` / `other` |
| `subtype` | string? | 否 | 细分,自由文本(如 `forest` / `military_base`),加细分不用升版本 |
| `parentId` | string? | 否 | 上级区域;必须指向本图内存在的地点,且不能指向自己 |
| `description` | string? | 否 | 描述 |
| `position` | SpatialPosition? | 否 | **不强制带坐标**;没有就是 `null` |
| `boundary` | Boundary? | 否 | **不强制带边界** |
| `source` | DataSource | 是 | 数据来源 |
| `confidence` | Confidence | 否(默认 unknown) | 置信度 |

### 4.2 SpatialRelation(纯空间关系)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `relationId` | string | 是 | 唯一(模型侧 `RelationId`) |
| `fromLocationId` / `toLocationId` | string | 是 | 必须指向本图内存在的地点 |
| `direction` | enum | 否(默认 `unknown`) | `north` / `northeast` / `east` / `southeast` / `south` / `southwest` / `west` / `northwest` / `same_area` / `unknown` |
| `spatialDistance` | DistanceRange? | 否 | **纯空间距离**;`null` = 完全不知道有多远 |
| `source` | DataSource | 是 | 数据来源 |
| `confidence` | Confidence | 否 | 置信度 |

语义硬约束:

1. **空间距离 ≠ 路线距离,也不等于通行时间**。关系里只存空间距离;通行时间一期不存。
2. 方向未知时**不会**去算方向,距离未知时**不会**去估距离。
3. `unknown` 不等价于 `same_area`。

### 4.3 TravelConstraint(通行限制)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `constraintId` | string | 是 | 唯一(模型侧 `ConstraintId`) |
| `fromLocationId` / `toLocationId` | string | 是 | 必须指向本图内存在的地点 |
| `mode` | string | 否(默认 `other`) | 可扩展;初始取值 `walking` / `vehicle` / `aircraft` / `boat` / `other` |
| `availability` | enum | 否(默认 `unknown`) | `available` / `unavailable` / `unknown` |
| `reason` | string? | 否 | 原因 |
| `source` | DataSource | 是 | 数据来源 |
| `confidence` | Confidence | 否 | 置信度 |

语义硬约束:**没有通行信息就是 `unknown`**,不会自动变成 `available`,更不会变成 `unavailable`;
`unknown` 也不会被二期寻路当成「可走」。

### 4.4 DistanceRange

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `min` | number | 是 | 下界,非负、有限 |
| `max` | number | 是 | 上界,≥ `min`、有限 |
| `unit` | string | 是 | 标准单位标识,见 4.7 |
| `accuracy` | enum | 否(默认 `unknown`) | `exact` / `approximate` / `range` / `unknown` |

精度与区间必须自洽:`exact` 要求 `min == max`(否则是 error);`range` 而 `min == max` 只是 warning。

### 4.5 SpatialPosition / Boundary

`SpatialPosition` 五个字段全可空,两套坐标系互不换算:

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `latitude` / `longitude` | number? | WGS-84,纬度 ±90 / 经度 ±180 |
| `x` / `y` | number? | 虚构地图平面坐标,非负 |
| `projection` | string? | 平面坐标的含义(如 `screen_1920x1080`) |

`Boundary`:`points`(SpatialPosition[])+ `description`(string?)。顶点少于 3 个只是 warning,
**不会自动补点**。

### 4.6 DataSource / Confidence

`DataSource`:`{ "type": string }`。已知类型:`map_import` / `manual` / `game_data` /
`program_calculated` / `ai_visual_extraction` / `ai_inferred` / `estimated`;
其它字符串可存(扩展合法,校验给 warning),空串是 error。

`Confidence`:`level`(`high` / `medium` / `low` / `unknown`)+ `score`(0~1,可空)+ `reasoning`(可空)。

`ai_inferred` / `ai_visual_extraction` 配 `high` 时给 warning:**AI 推断结果不构成确定地图事实**。

### 4.7 标准距离单位

`mm` / `cm` / `m` / `km` / `mi` / `yd` / `ft` / `nmi`。
其它单位是 error(量纲不明无法比较);大小写与首尾空白不影响判定,但**原值原样保存**。

## 5. JSON 编码约定

1. UTF-8,`camelCase`,字段顺序固定:`schemaVersion, mapId, name, description, createdAt,
   updatedAt, locations, relations, travelConstraints, metadata`。
2. 时间一律 ISO-8601 UTC(`...Z`),解析也接受 `±HH:MM`;月/日按真实日历校验(拒绝 `02-30`)。
3. 可空字段**显式写 `null`**(便于人读,也便于工具按字段对齐)。
4. 数字:整数值写成 `5` 而不是 `5.0`;**禁止 NaN / Infinity**(写不进去,会在序列化层直接报错)。
5. 未知字段:忽略,并记一条 warning;不会导致解析失败。
6. 未知枚举值:退化成各自的 `unknown` / `other`,并记 warning。
7. 结构坏(不是合法 JSON、根不是 object、缺 `mapId`):抛 `GspException.Format`。
8. 落盘用两格缩进的多行 JSON(便于人工排查),解析与缩进无关。

## 6. 校验规则与错误码

输出:`GspValidationResult(valid, errors, warnings, affectedIds)`。
`valid` 只取决于 `errors` 是否为空;`affectedIds` 是**出 error 的实体 id**(去重)。

### 基础字段

| 错误码 | 级别 | 触发条件 |
| --- | --- | --- |
| `MAP_ID_REQUIRED` | error | mapId 为空 |
| `MAP_NAME_MISSING` | warning | 名称为空 |
| `SCHEMA_VERSION_UNSUPPORTED` | error | 版本缺失 / 非法 / 高于当前 / 旧且无迁移链 |
| `SCHEMA_MIGRATION_PENDING` | warning | 旧版本但存在迁移链 |
| `TIMESTAMP_INVALID` | error | `createdAt` / `updatedAt` 不是合法 ISO-8601 |
| `TIMESTAMP_ORDER` | warning | `updatedAt` 早于 `createdAt`(时钟回拨) |
| `LOCATION_ID_REQUIRED` / `RELATION_ID_REQUIRED` / `CONSTRAINT_ID_REQUIRED` | error | 主键为空 |
| `SOURCE_REQUIRED` | error | `source.type` 为空 |
| `SOURCE_UNKNOWN_TYPE` | warning | 来源类型不在已知列表(可扩展) |
| `CONFIDENCE_SCORE_RANGE` | warning | 打分不在 0~1 |
| `CONFIDENCE_SCORE_NOT_FINITE` | error | 打分是 NaN/Infinity |
| `METADATA_KEY_BLANK` | warning | 元数据有空键 |

### 引用完整性

| 错误码 | 级别 | 触发条件 |
| --- | --- | --- |
| `LOCATION_ID_DUPLICATE` | error | 地点 id 重复 |
| `RELATION_ID_DUPLICATE` / `CONSTRAINT_ID_DUPLICATE` | error | 关系 / 限制 id 重复 |
| `LOCATION_PARENT_UNKNOWN` / `LOCATION_PARENT_SELF` | error | 上级不存在 / 指向自己 |
| `RELATION_REF_UNKNOWN` / `CONSTRAINT_REF_UNKNOWN` | error | 引用的地点不存在 |
| `RELATION_SELF` | warning | 关系起终点是同一地点 |
| `RELATION_DUPLICATE` / `CONSTRAINT_DUPLICATE` | warning | 同一对地点、同一方向/方式重复登记 |

### 空间与数值

| 错误码 | 级别 | 触发条件 |
| --- | --- | --- |
| `LOCATION_POSITION_RANGE` | error | 纬度/经度越界、平面坐标为负、坐标含 NaN/Infinity |
| `LOCATION_BOUNDARY_TOO_FEW_POINTS` | warning | 边界顶点 1~2 个 |
| `DISTANCE_NEGATIVE` | error | 距离为负 |
| `DISTANCE_RANGE_INVERTED` | error | `min > max` |
| `DISTANCE_NOT_FINITE` | error | 距离含 NaN/Infinity |
| `DISTANCE_UNIT_UNKNOWN` | error | 单位不在标准表 |
| `DISTANCE_EXACT_IMPLAUSIBLE` | error | `accuracy = exact` 但 `min != max` |
| `DISTANCE_RANGE_SINGLE` | warning | `accuracy = range` 但 `min == max` |
| `LOCATION_TYPE_VAGUE` | warning | `type = other` 且没有 subtype |

### 语义

| 错误码 | 级别 | 触发条件 |
| --- | --- | --- |
| `AI_SOURCE_HIGH_CONFIDENCE` | warning | AI 来源 + `level = high` |
| `SAME_AREA_WITH_DISTANCE` | warning | `direction = same_area` 却记了非零距离 |
| `SPATIAL_NOT_ROUTE_DISTANCE` | warning | 同一对地点既有通行限制又有精确空间距离(提醒别当行程距离用) |
| `DISTANCE_MISSING` | warning | 空间关系没有距离信息 |
| `CONSTRAINT_MODE_REQUIRED` | error | 通行方式为空 |
| `CONSTRAINT_MODE_UNKNOWN` | warning | 通行方式不在初始取值里(可扩展) |
| `CONSTRAINT_SELF_BLOCKED` | warning | 把地点自己标成不可到达 |
| `DECODE_WARNING` | warning | 解析期退化提示(未知字段/未知枚举/跳过实体等) |
| `DROP` 类(计入 `droppedEntities`) | — | 实体缺主键被整条跳过;**出现时仓储拒绝覆盖写** |

校验器**只报告不修正**:不补坐标、不补距离、不把 `unknown` 改成已知、不改重复 id。

## 7. 版本策略

- 当前版本 `1.0.0`;**根对象必须携带 `schemaVersion`**。
- 版本高于当前 → 拒绝(本端不认识新字段语义)。
- 版本等于当前 → 直接读。
- 版本低于当前且注册表里有**完整迁移链** → 先迁移再读(可跨大版本,只要显式写了迁移)。
- 版本低于当前且没有迁移链 → 拒绝。**任何情况下都不静默兼容未知版本。**
- 同版本内的兼容规则:**新增字段必须可空或有默认值**;破坏性变更必须升版本号并补一条
  `MapMigration`(`from` / `to` / `migrate(root): root`,纯函数)。
- 迁移链查找是贪心逐跳,缺任何一跳就判「无可用链路」;倒退/环形的迁移实现直接判死。

## 8. 样例(与任务书一致)

```json
{
  "schemaVersion": "1.0.0",
  "mapId": "game_world_001",
  "name": "测试游戏地图",
  "description": "GSP-Lite 测试地图",
  "createdAt": "2026-11-22T00:00:00Z",
  "updatedAt": "2026-11-22T00:00:00Z",
  "locations": [
    {
      "id": "forest", "name": "森林", "aliases": ["北部森林"],
      "type": "terrain", "subtype": "forest", "parentId": null,
      "description": "大型森林区域", "position": null, "boundary": null,
      "source": { "type": "map_import" },
      "confidence": { "level": "high", "score": null }
    },
    {
      "id": "military_base", "name": "军事基地", "aliases": [],
      "type": "facility", "subtype": "military_base", "parentId": null,
      "description": "军事设施区域", "position": null, "boundary": null,
      "source": { "type": "map_import" },
      "confidence": { "level": "high", "score": null }
    }
  ],
  "relations": [
    {
      "relationId": "relation_001",
      "fromLocationId": "military_base", "toLocationId": "forest",
      "direction": "north",
      "spatialDistance": { "min": 5, "max": 8, "unit": "km", "accuracy": "range" },
      "source": { "type": "estimated" },
      "confidence": { "level": "medium", "score": null }
    }
  ],
  "travelConstraints": [
    {
      "constraintId": "constraint_001",
      "fromLocationId": "military_base", "toLocationId": "forest",
      "mode": "walking", "availability": "available", "reason": null,
      "source": { "type": "manual" },
      "confidence": { "level": "medium", "score": null }
    }
  ],
  "metadata": {}
}
```

这份样例是测试夹具(`GspFixtures.SAMPLE_JSON`)的一部分:
`解码结果 == 手写模型`、`校验零错误零警告`、`往返一致` 三条都是断言。
