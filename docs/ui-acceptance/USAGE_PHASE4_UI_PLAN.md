# 消费统计 UI 阶段 4 - 页面结构与组件拆分方案

日期:2026-11-29 | 依据:`消费统计 UI 视觉参考规范 v1.0` + `docs/pricing/PRICING_PHASE3_DELIVERY.md`
状态:P4-A 历史交付记录见 §10;P4-B 实现与审查修复见 §12。最终文案变更后重新执行编译、全量单测和 assemble,均成功。

> §1–§11 是方案与 P4-A 当时的历史记录,其中绝对行号、文件行数、测试数量、空壳及预留任务均只代表当时,不是当前代码或 P4-B 验收结果;当前情况以 §12 和源码为准。

---

## 1. 现状核查结论(读代码后的事实)

| 项 | 事实 |
| --- | --- |
| 入口 | `ui/ShellPage.kt:215` → `UsagePage(onBack, keyGroupName, windowName)`;名称解析只传了「API KEY 名」和「会话对方名」,**没有角色名解析器、没有服务商名解析器** |
| 架构 | 没有 ViewModel.`UsagePage`(1791 行单文件)在 composable 内 `remember` + `LaunchedEffect` 直接查库,一次筛选查回整页 |
| 数据口径 | 页面用的是阶段 1/2 的 `UsageStats.kt`(`UsageSnapshot` / `cost: Double` / `PriceConfig` 汇率折算);阶段 3 的 `UsageAnalytics`(7 维切片、`BigDecimal` 分币种、coverage、records 分页、recomputed)**在 `ui/` 下 0 调用点** |
| 阶段 3 价格层 | `PriceRuleStore` / `OfficialPresets`(官方预设、峰谷时段、`PricePeriod`)同样 0 个 UI 调用点;现有 `PriceSheet` 只有「每百万 token × 3 项单价 + 美元汇率」 |
| 主题 | `AppTheme.colors` 23 个令牌;**没有 Typography**,字号全项目内联 sp(UsagePage 集中在 9-17sp);形状 `AppShapes` small 3 / medium 10 / large 18 |
| 可复用组件 | `UsageChart.kt`:`internal UsageLineChart`(折线,无点击)、`internal UsageBarChart`(柱状,支持点选);`UsageFormat.kt`:`internal UsageFmt`(金额只吃 `Double` 人民币);`UsagePage.kt` 内 `private`:卡片壳 `UsageCard` / `CardTitle` / `InfoChip` / `RowDivider` / `SettingsRow` / `SegmentedControl` / `UsageSheetShell` |
| Tab 组件 | M2 `TabRow` / M3 `SegmentedButton` 全项目 0 引用;`Widgets.kt:123 TabBar` 是**底部导航**;`MemoryPage.kt:291 MemoryLayerTabs` 是现有「页签行 + 短底线」样式的唯一实现(private) |
| 图标 | `res/drawable` 40 个矢量里**没有齿轮/设置图标** |
| 服务商维度 | `provider_id` 存的是 URL host(`UsageProviders.idOf`,如 `api.deepseek.com`);显示名在 `PriceRuleConfig.providers: Map<String, String>`,查不到就原样显示 host |
| 基线 | `:app:testDebugUnitTest` 87 个测试类 / **745 例全绿**(2026-11-29 实测) |

## 2. 规范 → 现状缺口(逐条)

1. 五入口导航:不存在,现在是单页长滚动.
2. 时间范围「今日/本周/本月/累计」:`UsageRange` 只有 `All` 与 `lastDays(n)`(`presetDays` 仅用于显示),没有自然日/周/月锚点.
3. 多币种不相加:页面金额来自 `cost: Double`(折算后),阶段 3 的 `estimatedByCurrency: Map<String, BigDecimal>` 没被用上.
4. 未估算 ≠ 0:`coverage()` / `pricingStatusCounts()` 没接 UI,页面把未估算混进 `cost`.
5. 饼图/环形图:不存在,只有自绘折线 + 柱状.
6. 折线图点击取值:`UsageLineChart` 无 `pointerInput`;`UsageBarChart` 有.
7. 明细页:`UsageAnalytics.records()` 缺 `latency_ms` / `status` / `is_stream` / `cache_write_tokens` / `reasoning_tokens` 列,也不支持维度筛选与未计量事件.
8. 角色卡维度:`character_id` UI 层无名称解析;历史行 `character_id` 可能为空(v3 迁移只回填了 `chat_window_id`).
9. 价格配置页:规范要求的「官方预设 / 我的价格规则 / 峰谷时段 / 历史结算」全部缺失(P4-B).
10. 排行 → 详情:现在没有任何详情页,只有展开/收起.

## 3. 目标页面结构

```
┌──────────────────────────────────────┐
│ ‹  消费统计                       ⚙ │  ← 右侧「设置」改为入口(原「保存」导出移进设置面板)
├──────────────────────────────────────┤
│ 总览   角色卡   API   趋势   明细     │  ← 横向可滚动页签,短底线,选中主色
├──────────────────────────────────────┤
│ 时间范围  [今日][本周][本月][累计] 更多...│  ← 默认四档,「更多」开底部面板(近 7/30/90 天、自定义区间)
├──────────────────────────────────────┤
│ (当前 Tab 的 LazyColumn 内容)         │
└──────────────────────────────────────┘
```

- 页签切换只换内容,顶部 header 与时间范围固定;**筛选状态提升到 `UsagePage` 容器**,详情以底部面板呈现 ⇒ 返回后筛选不丢(规范 10.6).
- 各 Tab 的查询按 `(tab, range, 子筛选)` 懒加载,切回已加载过的 Tab 走内存缓存(规范 10.7),不做一次性全量加载.
- 导航为 `UsageRoute`(Tabs / Settings / Price).**P4-A 只实现 Tabs 与 Settings**,Price 路由与 `UsagePriceHost` 占位先落位,入口参数在 P4-A 传 null(不出现假入口),P4-B 只填实现、不改容器.

### 3.1 总览 Tab

1. 核心区(第一视觉焦点):总 Token 大字号 + 「估算费用」按币种分行(`¥ 12.80` / `$ 1.90` 各一行),再一行「未估算 N 条 · 未计量 M 条」弱化文字.
2. 三格构成:输入(未缓存) / 缓存命中 / 输出,紧凑一行,数量 + 占比.
3. Token 消耗趋势:折线,输入/输出双序列,**点击数据点显示数值与日期**.
4. Token 构成:环形图 + 图例(缓存命中 / 缓存未命中(输入) / 输出,名称 + 数量 + 占比).
5. 消耗排行:角色卡 / 模型 两个子切换,紧凑列表(名称 + Token + 占比条 + 估算费用分币种),点行进详情面板.
6. 辅助信息(弱化,放页尾,按决策 3 保留):连续天数、活跃记录曲线、前台采样时长.

### 3.2 角色卡 Tab

- 顶部 `[Token][费用]` 口径切换 + 排序(高→低 / 低→高);列表按 `UsageDimensionV3.Character` 切片,`character_id` 为空归入「未知角色(历史数据)」,不伪造归属.
- 点行进详情底部面板:总量 / 估算费用(分币种) / 输入输出构成 / 使用趋势 / 模型排行 / API 配置分布 —— 全部用同一 range 的切片查询(**同一套 `slices()` + 维度过滤参数**),不再单独写 SQL.

### 3.3 API Tab(两级)

- 第一层:服务商列表(`Provider`)→ 展开/进入该服务商下的 API 配置(`ApiConfig`)列表.
- 第二层:选中配置后看模型列表(`Model`)与模型角色分布(`ModelRole`),每行 Token / 估算费用 / 占比.
- 名称解析:`provider_id` 走 `PriceRuleStore.load().providers`,查不到原样显示 host;`key_group_id` 走调用方传入的解析器(沿用现有约定).

### 3.4 趋势 Tab

- Token 折线(输入/输出/缓存命中可切换)+ 费用折线(按单一币种,币种可切)+ 每日/每周柱状图(复用柱状图组件)+ Token 构成环形图.
- 横轴随 range 自适应(日/周粒度);**单点只显示摘要卡 + 单点值,不画整条曲线**;无数据显示空状态文案.
- 长时间范围:折线点数超过阈值时按周聚合,不做横向滚动(竖屏优先,避免溢出).

### 3.5 明细 Tab

- 两个独立分段:`已计量 / 未计量`(后者读 `usage_unmetered_events`,显示状态与原因).**未计量事件不参与 Token 排序与 Token 汇总,也不混进同一列表**.
- 排序:`时间 / Token / 费用`;筛选:服务商 / 模型 / 角色卡 / 模型角色(次级筛选面板,复用同一 `range`).
- 已计量每条:模型名 + 时间 / 输入·输出·缓存命中 / 缓存写入 / 推理 token / 费用(原币种)/ 状态标签(未估算原因)/ 前置模型 + 延迟 + 是否流式.
- 点行进请求详情面板:状态、模型角色、规则/时段标签、原始结算 vs 现价重算并排(有重算才显示).P4-A 只展示,不提供重算按钮.
- 分页:每页 100,滚到底加载下一页.

### 3.6 设置面板(右上角 ⚙)

- 价格配置入口:P4-A 预留位置但 `onOpenPrice == null` 时不渲染(见 §3 导航说明).
- 显示口径说明(按币种分行、不换算、未估算不为 0)、数据覆盖与未计量说明(条数按状态拆).
- 导出 JSON(保留现功能,含筛选与 range;导出结构不变,仍走 `UsageExport.build` + `UsageSnapshot`).
- 旧的「模型单价/汇率」面板作为「单价(旧口径兼容)」保留入口,不删除(它仍在写 v1 兼容列).

## 4. 组件拆分清单

```
ui/usage/
├── UsagePage.kt               容器:header + 页签 + 时间范围 + 筛选状态 + 路由/面板分发(428 行)
├── UsageState.kt              UsageTab / UsageRoute / UsageRankMode / UsageDetailSegment /
│                              UsageCache(纯逻辑,可 JVM 单测)(158 行)
├── UsageOverviewTab.kt        总览(含页尾旧卡片)(462 行)
├── UsageCharacterTab.kt       角色卡列表 + 详情面板(336 行)
├── UsageApiTab.kt             服务商 → 配置 → 模型 两级(255 行)
├── UsageTrendTab.kt           趋势(308 行)
├── UsageDetailTab.kt          明细(已计量 / 未计量)+ 请求详情面板(418 行)
├── UsageSettingsSheet.kt      设置面板(导出/口径/覆盖说明/价格入口占位)(207 行)
├── UsageLegacyPanels.kt       旧「单价(旧口径兼容)」面板 + 导出结果弹窗(原样迁移,376 行)
├── UsagePriceHost.kt          P4-B 预留:P4-A 为空实现(不渲染任何内容)(21 行)
└── components/
    ├── UsageCardShell.kt      UsageCard / CardTitle / InfoChip / RowDivider / SettingsRow(从 UsagePage 提升为 internal)
    ├── UsageTabRow.kt         页签行(照 MemoryLayerTabs 视觉,新写成通用组件)
    ├── UsageSegmented.kt      SegmentedControl 提升为 internal
    ├── UsageTimeFilter.kt     四档 chip + 更多面板
    ├── UsageSheetShell.kt     底部面板壳(internal)
    ├── UsageLineChart.kt      折线(多序列 + 点击取点)
    ├── UsageBarChart.kt       柱状(逻辑照搬现有实现)
    ├── UsagePieChart.kt       环形图(新,Canvas,点击选中分段)
    ├── UsagePalette.kt        数据类别 → 颜色 的唯一映射表
    ├── UsageRankList.kt       排行紧凑列表
    ├── UsageRecordItem.kt     明细条目(已计量 / 未计量两种形态)
    ├── UsageStatusChip.kt     未估算/未计量/正常 状态标签
    ├── UsageEmptyState.kt     空 / 单点 / 未估算 / 未计量 四种状态
    └── UsageQuery.kt          rememberUsageData(loading + value + 重试),5 个 Tab 共用
```

- 删除 `ui/UsageChart.kt`(内容迁入 `components/`,原文件里两个函数迁走后无残留);`ui/UsagePage.kt` 整体重写为容器;`ui/UsageFormat.kt` 保留位置,新增重载.
- 颜色映射集中在一处:`缓存命中 = accent`,`输入 = lerp(accent, background, .45f)`,`输出 = lerp(accent, background, .72f)`(实色而非 alpha,保证深色下对比度),同一类别跨页面同色.
- 不新增 Typography 令牌(P4-A 不扩主题体系),字号沿用内联 sp,但集中在 `UsagePalette`/组件的常量里,不在各 Tab 散写.

## 5. 数据层最小扩展(向后兼容,不动既有口径)

| # | 改动 | 兼容性 |
| --- | --- | --- |
| 1 | `UsageRange` 新增 `presetLabel: String? = null` + 工厂 `today()` / `thisWeek()` / `thisMonth()`;`label` 取值顺序 `presetLabel ?: 旧逻辑` | 纯加字段 + 加函数;`All` / `lastDays()` 行为与文案不变 |
| 2 | `UsageAnalytics.slices()` 新增可选 `filter: UsageSliceFilter? = null`(角色卡/服务商/配置/模型/模型角色等值过滤,参数绑定) | 默认 null ⇒ 现有 SQL 与结果完全一致 |
| 3 | `UsageAnalytics.records()` SELECT 增补 `latency_ms` / `status` / `is_stream` / `cache_write_tokens` / `reasoning_tokens`;新增 `filter` 与 `sort` 两个默认参数;`UsageRecord` 加同名字段(全部带默认值) | 老列顺序不动,新列只追加;新增字段带默认值,构造点不破 |
| 4 | `UsageUnmetered.page(context, range, limit, offset)` | 与 `recent()` 并存,`recent` 不改 |
| 5 | 新文件 `data/UsageActivity.kt`:`UsageActivity.load(context, range)` → streak / foregroundSamples / activeDayIndexes(旧卡片数据源,只读,避免为页尾三张卡去跑整份 `UsageSnapshot` 的 6 条聚合) | 纯新增;`UsageQueries.load` 保持原样(导出仍用它) |
| 6 | 新文件 `data/UsageTrend.kt`:纯函数把「日期 × 币种 × token」折成日/周桶(分币种、不跨币种相加),并给单点判定 | 纯新增;不复用也不改 `UsageBuckets`(它还吃 `cost: Double`) |
| 7 | `UsageFmt` 新增 `money(amount: BigDecimal, currency: String)` / `moneyCompact(...)` / `unestimatedNote(count, ...)`;旧的 `money(Double, PriceConfig)` 不动 | 新重载与旧函数共存,旧面板/导出继续用旧口径 |

以上全部是「加列 / 加默认参数 / 加函数」,不修改任何现有函数语义 ⇒ 既有 745 例测试不受影响.

## 6. 价格配置页(P4-B,规范第 8 节)

- 官方预设:`PriceRuleStore.presets(context)` 列 `price_presets.json` 的条目(服务商/模型/高峰·空闲单价/`verified_on`);操作只有「应用」「复制为用户规则」「恢复官方」,结果文案用 `PresetApplication.result`(`SKIPPED_USER_MODIFIED` 时明确说明不覆盖).
- 我的价格规则:列出 `PriceRuleConfig.rulesOf*`,编辑项 = 模型匹配 / 模型角色 / 生效期 / 时区 / baseRate 三项 / 峰谷时段.
- 峰谷时段:周几多选 + 起止时间(分钟粒度)列表,新增/删除档位;跨午夜用 `end <= start` 表示,界面直接写「次日」;保存走 `PriceRuleStore.saveUserRule`.
- 历史结算:`recomputed(range)` 显示「原始合计 vs 现价重算合计」并排(仅同币种比较);「按现价重算」先 `UsageRecompute.preview` 给条数,再 `run`;文案明确「不修改原始结算结果」.
- 所有写操作后 `PriceRuleStore.invalidate()`.

> P4-A 只做其中「历史重算结果展示」(只读,见 §10),重算操作与所有价格编辑留 P4-B.

## 7. 空状态与状态标签(规范 9.3)

| 场景 | 展示 |
| --- | --- |
| 无任何流水 | 「还没有消耗记录」+ 清除筛选(若在筛选中) |
| 只有 1 个数据点 | 摘要卡 + 单点数值,不画曲线 |
| 未估算 | 「未估算 N 条:无匹配价格 / 规则冲突 / 时区非法 / 计算异常」逐状态计数 |
| 未计量 | 「未计量 M 条:未返回 Usage / 请求失败 / 已取消 / 无法计量」 |
| 金额缺失 | 显示「未估算」,不显示 0.00 |
| 原始币种缺失(历史行) | 币种显示「未知」,金额区不参与任何合计 |

## 8. 分期与交付物

- **P4-A(本轮)**:§5 数据层扩展 + `ui/usage/` 五个 Tab + 设置面板 + 折线/柱状/环形图 + 多币种 + 未计量分段 + 重算结果展示 + 组件拆分 + 单元测试.
- **P4-B(下一轮)**:`UsagePricePage`(官方预设 / 我的规则 / 峰谷 / 历史结算与重算操作).
- 每轮交付:编译 + `testDebugUnitTest` + `assembleDebug` 结果与失败细节;组件拆分清单;交互说明.
- 截图/视觉:**本轮不启动 App、不装 APK、不物理上屏**(`vscreen` 在本机不可用:抓帧目录 EACCES),视觉验收由用户在真机完成,不在报告里宣称已通过.

---

## 9. 决策记录(定稿,2026-11-29)

方案原则上通过,以下为正式决策,后续实施按此执行.

### 决策 1:分期

采用 P4-A / P4-B 两批实施.

- **P4-A**:必要的数据层扩展;五 Tab 页面容器;总览、角色卡、API、趋势、明细;设置面板;折线图、柱状图、环形图;多币种展示;未计量事件展示;历史重算结果展示.
- **P4-B**:官方价格预设 UI;我的价格规则管理;DeepSeek 峰谷规则配置;历史结算管理及重算操作 UI.
- P4-A 必须为 P4-B **预留页面结构、导航和接口**,不得重复重构.

### 决策 2:金额口径

采用阶段 3 口径:**按币种分行,不换算**.

- 不同币种不相加.
- 不再使用旧版人民币折算结果作为统一金额.
- 未估算费用不得显示为零.
- 历史数据缺失的原始币种标记为未知.
- 保留原结算与现价重算的区分.

### 决策 3:旧卡片

活跃记录、前台采样时长、连续天数**保留**在总览页尾部,降低视觉权重.范围分析、配置详情并入新 Tab.统计设置并入设置面板.删除旧版重复入口.

### 决策 4:未计量事件

明细页采用两个独立分段:**已计量 / 未计量**.未计量事件不得伪装成正常 Token 流水,不参与 Token 排序和 Token 汇总.总览页同时展示未计量事件数量.

### 决策 5:关键技术要求

- 以阶段 3 `UsageAnalytics` / `PriceRuleStore` / `OfficialPresets` 为数据源.
- 禁止继续使用旧版单一 `cost: Double` 作为新统计页面的统一费用口径.
- 多币种金额使用 `BigDecimal` 展示和聚合.
- 分币种查询,不进行隐式汇率折算.
- 未计量状态与未估算状态严格区分.
- 明细页补充 `latency` / `status` / `is_stream` / `cache_write_tokens` / `reasoning_tokens` 等已有字段.
- 五 Tab 采用统一容器及状态管理,避免继续把业务逻辑集中在单个 `UsagePage.kt`.
- 图表必须使用真实数据,支持交互和空状态.
- 保持现有 Intersect 主题风格.

### 决策 6:验收限制

本轮不启动 App、不安装 APK、不进行物理设备上屏.交付项:编译成功;单元测试全部通过;`assembleDebug` 成功;数据层兼容性测试;页面组件拆分清单;测试及构建报告.真机视觉验收由用户完成,不得宣称已通过.

### 决策 7:执行要求

1. 先把上述决策同步至 `docs/ui-acceptance/USAGE_PHASE4_UI_PLAN.md`(已完成,见本节)。
2. 然后提交 P4-A 最终实施清单(§10),确认「数据查询 / 状态管理 / 页面结构 / 兼容性设计」四项后再修改代码。
3. 不得擅自扩大 P4-A 范围(价格编辑、峰谷配置、重算触发一律留 P4-B)。
4. 不得删除已确认保留的旧卡片(连续天数 / 活跃记录 / 前台采样时长)。

---

## 10. P4-A 实施清单(已开工并完成)

### 10.0 当前进度(2026-11-29 实测,全部完成)

| 项 | 状态 | 证据 |
| --- | --- | --- |
| §5 数据层扩展(7 项) | **已完成** | `data/UsageStats.kt`(`presetLabel` + `today/thisWeek/thisMonth`)、`data/UsageAnalytics.kt`(`slices(filter)` / `records` 追加 5 列 + `filter` + `sort` / `recomputed` / `coverage`)、`data/UsageUnmetered.kt`(`page`)、`data/UsageActivity.kt`、`data/UsageTrend.kt`、`ui/UsageFormat.kt`(`BigDecimal` 分币种 `money` / `moneyAxis` / `unestimated` / `unmetered`) |
| 基础组件(§4 中 14 个) | **已完成** | `ui/usage/components/`:`UsageCardShell`(UsageCard / CardTitle / InfoChip / RowDivider / SettingsRow / UsageKeyValue)、`UsageTabRow`、`UsageSegmented`、`UsageTimeFilter`、`UsageSheetShell`、`UsageLineChart`(带 `onSelect`)、`UsageBarChart`、`UsagePieChart`、`UsagePalette`、`UsageRankList`、`UsageRecordItem`、`UsageEmptyState`(`UsageSinglePointCard`)、`UsageStatusChip`(含状态文字映射)、`UsageQuery` |
| 状态骨架 | **已完成** | `ui/usage/UsageState.kt`:`UsageTab` / `UsageRoute` / `UsageRankMode` / `UsageValueSort` / `UsageRankDimension` / `UsageDetailSegment` / `UsageUiState`(子筛选、趋势指标与粒度、明细排序与分页、refresh) / `UsageCache` / `UsagePoints`;`UsageCacheTest` 10 例 |
| 五个 Tab / 容器重写 / 设置面板 / `UsagePriceHost` | **已完成** | `ui/UsagePage.kt` 重写为容器(428 行);`ui/usage/UsageOverviewTab.kt`(462)、`UsageCharacterTab.kt`(336)、`UsageApiTab.kt`(255)、`UsageTrendTab.kt`(308)、`UsageDetailTab.kt`(418)、`UsageSettingsSheet.kt`(207)、`UsageLegacyPanels.kt`(376)、`UsagePriceHost.kt`(21) |
| 旧 `ui/UsageChart.kt` | **已删除** | 新页面统一用 `ui/usage/components/` 下的图表组件,全仓已无引用 |
| 编译基线 | **通过** | `:app:compileDebugKotlin` BUILD SUCCESSFUL |
| 单测基线 | **通过** | `:app:testDebugUnitTest --rerun-tasks` BUILD SUCCESSFUL;92 个测试类 / **786 例全绿**(0 失败 0 错误 0 跳过) |
| `assembleDebug` | **通过** | 产物 `app/build/outputs/apk/debug/app-debug.apk` |
| 中英文文案 | **已完成** | `i18n/EnStrings.kt` 补齐消费统计页全部静态标签与带变量句子(整句表 + 规则表);`EnStringsPatternsTest` 新增 4 个用例覆盖五 Tab 文案;清掉 `恢复` / `重试` / `默认` 三处重复 key |
| 真机 DB 兼容用例 | **未执行** | 需装机,违反本轮验收限制;见 §10.5 说明 |
| 真机视觉验收 | **未执行** | 由用户完成,本轮不声称通过 |

本轮**只补 UI**:§5 数据层除既有扩展外未再改动;`ShellPage.kt` / `UsageQueries` / `UsageBuckets` / `UsageExport` / `UsageStats` 既有函数体均未触碰。

### 10.1 数据查询:页面区块 → 接口一对一映射

| 页面区块 | 数据接口(阶段 3 为源) | 备注 |
| --- | --- | --- |
| 总览 · 核心区(总 Token + 分币种金额 + 未估算/未计量) | `UsageAnalytics.totals(context, range)` | `byCurrency: Map<String, BigDecimal>` 一行一币种;`unestimatedRequests` / `unmeteredCount` 单独一行 |
| 总览 · 三格构成 | `totals()` 的 `prompt/cached/completion` | 未缓存 = `prompt - cached`(与 v1 `TokenSplit` 同口径) |
| 总览 · 趋势折线 | `UsageAnalytics.slices(context, Day, range)` | 每天一个切片,`promptTokens` / `completionTokens` 双序列;日期 → `UsageDays.civilDayIndex` |
| 总览 · 环形图 | `totals()` 三格 | 三类别固定,占比用 `UsageFmt.percent` |
| 总览 · 排行(角色卡 / 模型) | `slices(context, Character / Model, range)` | 名称:角色走 `characterName` 解析器,模型走 `ModelNames.display` |
| 总览 · 页尾旧卡片 | 新增 `UsageActivity.load(context, range)` | 连续天数 / 前台采样时长 / 活跃记录曲线;不显示任何金额 |
| 角色卡 · 列表 | `slices(context, Character, range)` | 空 key → 「未知角色(历史数据)」 |
| 角色卡 · 详情 | `slices(..., filter = UsageSliceFilter(characterId = id))` 分别取 Model / ApiConfig / Day / 总量 | 同 range,复用同一 SQL 构造,不再单独写 SQL |
| API · 一层 | `slices(context, Provider, range)` | host → `PriceRuleStore.load().providers[id] ?: host` |
| API · 二层 | `slices(context, ApiConfig, range, filter(providerId))` | 名称走 `keyGroupName` |
| API · 三层 | `slices(context, Model, range, filter(apiConfigId))` + `slices(ModelRole, ...)` | |
| 趋势 · 折线/柱状 | `slices(context, Day, range)` + `data/UsageTrend.kt` 分桶 | 费用折线取 `estimatedByCurrency`,币种可切;无换算 |
| 明细 · 已计量 | `UsageAnalytics.records(context, range, limit, offset, filter, sort)` | 新增列:`latency_ms` / `status` / `is_stream` / `cache_write_tokens` / `reasoning_tokens` |
| 明细 · 未计量 | `UsageUnmetered.page(context, range, limit, offset)` | 独立列表,无 token 列,不参与排序/汇总 |
| 明细 · 请求详情 | 已读出的 `UsageRecord` + `recomputedAmountText/Currency/At` | 原始结算与重算并排;无重算则整块不显示 |
| 设置 · 覆盖说明 | `coverage(context, range)` + `pricingStatusCounts` / `meteringStatusCounts` | 逐状态计数,不用一个笼统比例代替 |
| 设置 · 重算结果展示 | `recomputed(context, range)`(`StoredRecompute`) | 只读;按币种分行比较,跨币种不比较 |
| 设置 · 导出 | `UsageQueries.load` + `UsageExport.build` | **导出结构不变**,继续用旧 `UsageSnapshot`;这是唯一保留旧 `cost: Double` 的链路,且仅用于导出文件 |

#### 10.1.1 补充定稿(未在数据层额外增加接口)

| 项 | 做法 |
| --- | --- |
| 角色卡名称 | `UsagePage` 新增默认参数 `characterName: (String) -> String = windowName`——`ShellPage` 现有 `windowName` 已经是 `contacts.firstOrNull { it.id == id }?.name` 解析器;**`ShellPage` 不改**。若真机上发现 `character_id` 与 contact id 不同源,只改 `ShellPage` 那一行 |
| 服务商名称 | 页面内部 `PriceRuleStore.load(context).providers[providerId] ?: providerId`(查不到就原样显示 host,不编造) |
| 未计量条数 | `UsageTotals.unmeteredEvents`(源头 `UsageUnmetered.counts(range)`);总览只显示「未计量 M 条」一行,不进任何 Token/金额合计 |
| 明细金额 | 显示 `UsageRecord.amountText` + `currency`(原币种);`pricingStatus` 非 `estimated` 时显示「未估算」+ 状态标签,**不显示 0.00**;`currency` 空白 → 「未知」 |
| 重算对照 | 只用 `recomputedAmountText` / `recomputedCurrency` / `recomputedAt`;`recomputedAt == 0` 时整块不渲染 |

金额约束:除「导出」外,新页面**任何位置都不读 `UsageSnapshot.cost` / `DayUsage.cost`**;聚合与展示全程 `BigDecimal`.

### 10.2 状态管理

已落地(`ui/usage/UsageState.kt`,与实际代码一致):

```kotlin
enum class UsageTab(val label: String) { Overview("总览"), Character("角色卡"), Api("API"), Trend("趋势"), Detail("明细") }
enum class UsageRoute { Tabs, Settings, Price }            // Price 留给 P4-B
enum class UsageRankMode(val label: String) { Tokens("Token"), Cost("费用") }
enum class UsageValueSort(val label: String) { Desc("高→低"), Asc("低→高") }
enum class UsageDetailSegment(val label: String) { Metered("已计量"), Unmetered("未计量") }

data class UsageUiState(
  val tab: UsageTab = UsageTab.Overview,
  val range: UsageRange = UsageRange.thisMonth(),
  val rankMode: UsageRankMode = UsageRankMode.Tokens,
  val valueSort: UsageValueSort = UsageValueSort.Desc,
  val segment: UsageDetailSegment = UsageDetailSegment.Metered,
  val filter: UsageSliceFilter = UsageSliceFilter(),
  val refresh: Int = 0,
)

class UsageCache { fun key(tab, range, suffix, refresh): String; fun <T> get(...); fun put(...); fun clear() }
object UsagePoints { fun days(slices: List<UsageSlice>): List<UsageDayPoint> }
```

本轮在**同一文件**内补字段(不改已有字段名,不引入 ViewModel):

```kotlin
// 新增到 UsageUiState(均带默认值)
val characterKey: String? = null,     // 角色卡 Tab 选中项(空 = 未知角色那行的 key)
val providerKey: String? = null,      // API Tab 一层选中
val apiConfigKey: String? = null,     // API Tab 二层选中
val trendGrain: UsageTrendGrain = UsageTrendGrain.Day,
val trendMetric: UsageTrendMetric = TrendMetric.Tokens,   // 页内枚举:Token / 费用
val trendCurrency: String? = null,    // 费用折线/柱状选中的单一币种(不换算)
val sort: UsageRecordSort = UsageRecordSort.Time,          // 明细排序(数据层枚举)
val detailPages: Int = 1,             // 明细已加载页数(切 Tab 不回到第一页)
val notice: String? = null,           // 面板顶部提示(导出完成 / 价格已保存等)
```

- 查询统一走 `components/UsageQuery.kt` 的 `rememberUsageData(key, cache, load)`:`LaunchedEffect(key)` → `withContext(Dispatchers.IO)` → `loading/value` 三态,失败不崩(`UsageAnalytics` 本身已 runCatching 返回空).5 个 Tab 各自一句,不再在 composable 里堆查询代码.
- 懒加载 + 缓存:`UsageCache`(纯 Kotlin,容器内 `remember`)按 `(tab, range, 子筛选, refresh)` 存已加载结果;`range` / `refresh` / 子筛选变 ⇒ 键不同 ⇒ 自然重查;Tab 内二级选择(选中某个角色卡)存容器,不复位.缓存键规则写 JVM 单测(`UsageCacheTest`,待写).
- 子筛选(角色卡选中项、服务商/配置展开项、明细 filter/sort/segment/已加载页数)保存在容器,切 Tab 不丢;详情一律底部面板(`BackHandler` 先关面板再退出页面).
- `shell` 层面无新依赖:不引入 ViewModel / 不引入导航库,沿用项目现有「composable + remember」风格(与 `MemoryPage` / `SettingsPage` 一致).

### 10.3 页面结构(落地顺序)

1. `UsagePage.kt` 重写为容器:header(返回 + 标题 + ⚙)、`UsageTabRow`、`UsageTimeFilter`、`when (route/tab)` 分发、面板宿主.
2. `UsageOverviewTab.kt` → 核心区 / 三格 / 折线 / 环形 / 排行 / 页尾旧卡片.
3. `UsageCharacterTab.kt`、`UsageApiTab.kt`(两级展开)、`UsageTrendTab.kt`.
4. `UsageDetailTab.kt`(分段 + 分页 + 筛选面板 + 请求详情).
5. `UsageSettingsSheet.kt`(口径说明 / 覆盖计数 / 导出 / 旧单价面板入口 / `onOpenPrice == null` 时隐藏价格入口).
6. `UsagePriceHost.kt` 空实现 + `UsageRoute.Price` 路由占位 ⇒ P4-B 只改这两个点.
7. `ShellPage.kt` **不改**:`UsagePage` 新增默认参数 `characterName = windowName`(现有 `windowName` 就是 `contacts` 名称解析),`keyGroupName` 沿用;`providerName` 在页面内部从 `PriceRuleStore.load()` 取.

### 10.4 兼容性设计

| 风险点 | 处理 |
| --- | --- |
| 既有 745 例测试 | 数据层全部走「加字段(带默认值)/ 加默认参数 / 加新函数」;不改 `UsageQueries`、`UsageBuckets`、`UsageExport`、`UsageStats` 的任何函数体 |
| 数据库 schema | **不动 schema、不加迁移**(v3 已有全部所需列);只读查询 |
| `records()` 列顺序 | 老列顺序不变,新列追加到末尾;`getString/getInt` 索引逐列核对,单测覆盖字段映射 |
| `UsageRange` 语义 | `label` 取值顺序 `presetLabel ?: (presetDays -> "近 N 天" ?: "全部时间")`;`All.label == "全部时间"` 由测试钉住 |
| 旧卡片数据源 | `UsageQueries.load` 保持原样(导出用);新增 `UsageActivity.load` 只为页尾三卡,不改旧函数 |
| 旧金额口径 | `UsageFmt.money(Double, PriceConfig)` 与 `PriceSheet` 完整保留(仍写 v1 兼容列);新页面不调用它 |
| 未估算/未计量混淆 | 金额只取 `PricingStatus.isEstimated` 的桶;`unknown` 与空白币种不计入任何合计,单测钉住 |
| 空/异常数据 | 所有查询 `runCatching` 返回空,界面出空状态;币种缺失显示「未知」 |
| i18n | 新增中文文案同步补 `EnStrings`(项目约定:源码中文即 key),漏译只回退中文,不影响编译 |

### 10.5 测试清单(JVM 单测,不装机)

| 测试文件 | 覆盖点 | 状态 |
| --- | --- | --- |
| `data/UsageRangePresetTest.kt` | `today/thisWeek/thisMonth` 边界(周一/月首/跨年)、`presetLabel` 与旧 `label` 兼容、`All.label == "全部时间"` | **已有** |
| `data/UsageTrendTest.kt` | 日/周分桶、跨月跨年、分币种不跨币种相加、单点判定、空输入 | **已有** |
| `ui/UsageFmtMoneyTest.kt` | `BigDecimal` 分币种格式、极小金额不塌成 `0.00`、`0` 与「未估算」文案区分、超长金额缩写 | **已有** |
| `data/UsageSliceFilterCompatTest.kt` | 过滤条件与参数绑定(纯函数部分)、默认 null 时 WHERE 与旧版一致 | **已有** |
| `data/UsageAggregatorTest.kt` / `data/UsageCoverageTest.kt` | 老式行(空币种 / `unknown` / 未估算)不进金额;`totals` 与旧字段语义不变;覆盖计数 | **已有** |
| `ui/usage/UsageCacheTest.kt` | 缓存键 `(tab, range, 子筛选, refresh)`、range/refresh 变更不命中、二次进入不重查、只改显示字段不重查、`UsagePoints` 折线点转换 | **已有(10 例)** |
| `i18n/EnStringsPatternsTest.kt`(新增 4 例) | 消费统计页运行时拼出来的句子(`已按现价重算 N 条...` / `存在 N 种币种...` / `共 N 个角色...` / `筛选 N` / `未知 <0.01` / `缓存命中 已选` ...)、短标签、`{0}` 模板、设置面板四行口径说明整段 | **已有** |
| 既有测试类 | 全量回归 | **已有基线:92 类 / 786 例全绿** |

数据层兼容性测试(交付项之一)分两层:1 JVM 契约测试 = 上表 + 既有全量;2 真机 DB 兼容用例 `app/src/androidTest/.../UsageCompatDbTest.kt` 等**本轮未执行**(需装机,违反验收限制),只在此注明,不声称通过.

### 10.6 交付物

1. 编译 + `:app:testDebugUnitTest` + `:app:assembleDebug` 的输出(成功/失败与失败细节).
2. 组件拆分清单(实际文件列表,与 §4 逐项对应,含删除 `ui/UsageChart.kt`).
3. 测试报告(用例数、新增用例名、全量通过数).
4. 说明哪些是 P4-B 预留位.

### 10.6.1 P4-A 交付报告(2026-11-29)

**编译 / 构建**

| 命令 | 结果 |
| --- | --- |
| `:app:compileDebugKotlin` | BUILD SUCCESSFUL |
| `:app:testDebugUnitTest --rerun-tasks` | BUILD SUCCESSFUL,3m40s,27 tasks executed |
| `:app:assembleDebug` | BUILD SUCCESSFUL,产物 `app/build/outputs/apk/debug/app-debug.apk`(33,374,100 字节) |

**测试**

- 全量:92 个测试类 / **786 例**,失败 0、错误 0、跳过 0。
- 消费统计相关用例分布:`UsageAggregatorTest` 8、`UsageCoverageTest` 8、`UsageDaysTest` 8、`UsageMigrationTest` 14、`UsageMigrationV3Test` 9、`UsagePricingSnapshotTest` 8、`UsageRangePresetTest` 6、`UsageRecomputeTest` 11、`UsageSliceFilterCompatTest` 6、`UsageTrendTest` 7、`UsageWriterTest` 13、`UsageFmtMoneyTest` 6、`UsageCacheTest` 10、`StreamingUsageTest` 15、`PreModelUsageTest` 7、`MemoryUsageTest` 8。
- 本轮新增/扩展的用例:
  - `ui/usage/UsageCacheTest.kt`(新建,10 例):缓存键稳定性、range / refresh / 子筛选后缀区分、二次进入不重查、只改显示字段不重查、`UsagePoints` 折线点转换。
  - `i18n/EnStringsPatternsTest.kt`(+4 例):`消费统计页拼出来的句子都会翻译`、`消费统计页的短标签都有英文`、`消费统计页把模板先翻好再填变量`、`消费统计页的设置面板口径说明整段翻译`;同时修订既有的 `消费统计页带数字的句子靠规则翻译`(去掉已改为模板的那条断言)。

**未执行项**

- `androidTest` 真机 DB 兼容用例(需装机)——**未执行**,不声称通过。
- 真机视觉验收(五 Tab 上屏观感、图表交互、底部面板动画)——**未执行**,由用户完成。

**P4-B 预留位**

| 预留位 | 当前位置 | P4-B 要做的事 |
| --- | --- | --- |
| `UsageRoute.Price` 路由 | `ui/UsagePage.kt` 的 `when(route)` 分支已指向 `UsagePriceHost()` | 填实页面内容 |
| `UsagePriceHost` 空壳 | `ui/usage/UsagePriceHost.kt`(21 行,当前不渲染任何内容) | 官方预设 / 我的规则 / 峰谷时段编辑 |
| 设置面板价格入口 | `UsageSettingsSheet.kt` 的 `SettingsRow("价格规则与预设", onClick = onOpenPrice)`;`onOpenPrice == null` 时整行不渲染 | 把 `UsagePage` 传的 `null` 换成 `{ route = UsageRoute.Price }` |
| 历史重算入口 | `UsageSettingsSheet.kt`「历史重算结果」卡片只读展示;文案已写明「重算入口在阶段 4-B 的价格配置页提供」 | 接入重算触发与对比 |
| 请求详情「按现价重算」按钮 | `UsageDetailTab.kt` 只展示原始结算与 `recomputed_*` 结果 | 提供单条重算动作 |

### 10.7 范围边界(不做)

- 不写任何价格规则 / 预设 / 峰谷编辑 UI,不触发重算(P4-B).
- 不改数据库 schema、不加迁移、不改 `chat` 相关代码.
- 不改导出 JSON 结构、不改原有「单价(旧口径兼容)」面板行为.
- 不新增主题令牌体系、不引入图表库或导航库.
- 不启动 App、不安装、不截图、不做视觉断言.

---

## 11. 本轮待确认点(确认后立即开工 P4-A)

| # | 待确认 | 定稿内容 |
| --- | --- | --- |
| 1 | 数据查询 | 完全按 §10.1 / §10.1.1:总览 / 角色卡 / API / 趋势 / 明细 / 设置每块对应一个阶段 3 接口;**不新增数据层接口**(除 §5 已完成那批),`ShellPage` 不改,未计量与未估算分开计 |
| 2 | 状态管理 | 按 §10.2:`UsageUiState` 在现有文件上补 9 个字段(全带默认值),查询走 `rememberUsageData`,`UsageCache` 键 = `(tab, range, 子筛选, refresh)`;不引入 ViewModel / 导航库 |
| 3 | 页面结构 | 按 §10.3 七个文件落地:`UsagePage` 重写为容器 + 五个 Tab + 设置面板 + `UsagePriceHost` 空壳;页尾三张旧卡片保留(决策 3);`UsageRoute.Price` 路由占位但入口为 `null` 时不渲染 |
| 4 | 兼容性 | 按 §10.4:不动 schema、不改旧函数体、导出仍走 `UsageSnapshot`、`PriceSheet` / `UsageFmt.money(Double)` 完整保留、老列下标一个不动;新增单测 = `UsageCacheTest`,其余复用已有 6 个 P4 测试文件 |

开工后不会修改的范围:P4-B 的价格预设 / 我的规则 / 峰谷 / 重算操作 UI;数据库 schema;`chat` 相关代码;导出 JSON 结构;主题令牌体系。

---

## 12. P4-B 实施清单与交付报告(2026-12-06)

价格配置的三个分段及区间批量重算已接入;请求详情的单条重算不做。P4-A 五 Tab 的历史记录保留,本节记录 P4-B 实现、审查修复及最终验证。

### 12.0 P4-A 预留位落实表

| 预留位(P4-A 交付时的位置) | P4-B 落实 | 证据 |
| --- | --- | --- |
| `UsageRoute.Price` 路由分支 | 分支从 `UsagePriceHost()`(空壳无参)改为传入 `range` / `onNotice` / `onChanged` | `ui/UsagePage.kt`:`UsageRoute.Price -> UsagePriceHost(range = state.range, onNotice = {...}, onChanged = {...})` |
| `UsagePriceHost` 空壳(21 行,不渲染内容) | 填实为页面宿主:分段切换、三个区块与面板分派 | `ui/usage/UsagePriceHost.kt` |
| 设置面板价格入口 `onOpenPrice = null` | 改为 `{ route = UsageRoute.Price }`,设置面板里那行「价格规则与预设」从此可见 | `ui/UsagePage.kt` |
| 设置面板「历史重算结果」只读卡片 + 文案「重算入口在阶段 4-B 的价格配置页提供」 | 入口已通:价格页「历史结算」分段里提供预览 / 执行 / 清除 / 查看重算记录 | `ui/usage/UsagePriceHost.kt`、`UsagePriceSheets.kt` |
| 请求详情「按现价重算」按钮(P4-A 只展示 `recomputed_*`) | **本轮不做**(见 §12.5 边界):历史重算是按区间批量执行,单条重算留待后续 | — |

### 12.1 交付文件

新增:

以下行数是早期交付记录,不是当前绝对行数。

| 文件 | 旧记录行数 | 作用 |
| --- | --- | --- |
| `data/pricing/PriceRuleDraft.kt` | 522 | 草稿层:`RateDraft` / `PeriodDraft` / `HolidayDraft` / `RuleDraft`、`PriceDates`、`PriceText`、`RuleDraftCodec`(文本 → 规则)、`PriceRuleDiff`(新旧差异文案) |
| `data/UsageSettlement.kt` | 310 | 历史结算**只读**查询:`SettlementRow`(事实 + 原始结算 + 完整价格快照 + 重算结果)、`SettlementFilter`、`SettlementTotals`、`SettlementMath`(差额与按币种合计) |
| `data/UsageRecomputeLog.kt` | 133 | 重算执行记录:SharedPreferences 存最近 20 次(时间 / 范围 / 扫描·估算·未估算·写入条数 / 规则分布 / 未估算原因),**不改 DB、不加迁移** |
| `ui/usage/UsagePriceState.kt` | 217 | 价格页纯逻辑(可 JVM 单测):分段枚举、预设处境判定、规则视图、金额/差额/快照文案、分页偏移 |
| `ui/usage/UsagePriceSections.kt` | 533 | 三个区块的 UI:官方预设列表、我的规则列表、历史结算(合计卡 + 筛选 + 记录行 + 加载更多) |
| `ui/usage/UsagePriceSheets.kt` | 731 | 六个面板:规则编辑器(含时段 / 节假日窗口编辑)、差异确认、重算预览/结果、清除确认、重算记录 |

修改:

| 文件 | 改动 |
| --- | --- |
| `data/pricing/PriceRule.kt` | 新增 `enabled: Boolean = true`(停用 = 匹配阶段跳过,数据保留) |
| `data/pricing/PriceRuleJson.kt` | 编解码 `enabled`;旧配置缺字段默认 `true` |
| `data/pricing/PriceRuleMatcher.kt` | `applies()` 首行过滤停用规则 |
| `data/pricing/PriceRuleConfig.kt` | `sameContent()` 纳入 `enabled`,停用官方规则算「用户改过」,官方更新不会把它悄悄打开 |
| `data/UsageRecompute.kt` | 抽出 `RECOMPUTED_COLUMNS` / `RecomputeWrite` / `writeOf`(可测的五列写入);`run()` 写执行记录;`stored()` 概览 |
| `ui/usage/UsagePriceHost.kt` | 空壳 → 页面宿主 |
| `ui/UsagePage.kt` | 价格路由接线(2 处) |
| `i18n/EnStrings.kt` | 补充价格页静态文案和动态句式的英文映射;覆盖完整性仍需最终测试核实 |
| `docs/ui-acceptance/USAGE_PHASE4_UI_PLAN.md` | 本节 |

### 12.2 功能清单

**官方预设**

- 一行一份预设:显示名、服务商、模型、`来源 URL`、`核实日期`、`生效日期`、版本、计价单位与币种、默认档四项单价、峰谷时段(无时段时写「固定价格 · 全天同一档」)。
- 四种互斥处境:`未应用` / `已应用` / `有新版本` / `已被你修改`。**「已被修改」优先于「有新版本」**——否则用户会以为点一下就能对回官方价,实际按设计不会覆盖。
- 四个动作:应用、复制为我的规则(默认 ID 为 `user:<presetId>`,冲突时追加数字后缀,副本默认停用)、修改(打开规则编辑器并预置 `userModified = true`)、恢复默认。全部复用 `OfficialPresets.apply / copyToUser / resetToOfficial`,结果文案直接用 `PresetApplication.message`(`SKIPPED_USER_MODIFIED` 时说清「保留你的配置」)。
- 与本地配置的差异列表来自 `OfficialPresets.diff`。

**我的规则**

- 列表按「官方规则在前 → 模型名 → id」稳定排序;每行显示范围(服务商 / 配置 / 角色)、来源、类型 + 时区、四项单价摘要、时段与节假日窗口计数、生效期、`enabled` 状态。
- 单条规则的结构问题(负价 / 时段重叠 / 时区非法 / 生效期倒置)直接显示在行上,来自 `PriceRuleValidator.issues`,不在 UI 里另写一套判断。
- 动作:新增、编辑、删除、启停(启停即 `upsert(rule.copy(enabled = ...))`,不删数据)。
- 顶部冲突区列出「同一优先级下两条规则抢同一次请求」,只统计启用的规则。

**规则编辑器**

- 匹配范围:服务商 id / API 配置 id / 模型(通配)/ 模型角色(任意、主模型、记忆、修复、前置、控制台、诊断)。
- 计价:币种(大写归一)+ 计价单位 token;改这两项时同步到每条时段与节假日的单价(它们的币种/单位必须与规则一致)。
- 默认档:四项独立单价(输入 / 缓存命中 / 缓存未命中 / 输出),命中与未命中留空即沿用输入价,提示里写明。
- 规则类型:`固定` / `时段` / `多档` / `缓存差异`。
- 时区:IANA 文本 + 四个常用时区快捷 chip;非法 ID 由校验层报错,不退回 GMT。
- **高级时段**:星期多选(不选 = 每天)、起止时间(分钟粒度)、按「结束早于开始 = 跨午夜」判 `wrapsMidnight`,界面直接写「次日」并给一行解释;时段可增删改,单条时段的问题就地显示。
- **节假日窗口**:名称、起止日期(闭区间,必须真实存在,`2026-02-30` 被拒)、四项单价、增删改。
- 生效期:两侧留空 = 一直有效;失效日期含当天,落库转次日零点。
- 保存先由 `RuleDraftCodec.build` 校验(解析问题 + `PriceRuleValidator` 结构问题);有差异时展示 `PriceRuleDiff.describe` 并确认后 `upsert`,无差异时直接保存。

**历史结算**

- 顶部合计卡:按币种分行给「原始合计 / 重算合计」,附「区间内 N 条 · 未估算 M 条」;未知币种单独提示且**不参与合计**。
- 筛选:`全部` / `已重算` / `未重算` / `未估算`;每次增加 20 条,最多显示最近 500 条,超限提示缩小区间。
- 每条记录:模型、角色、token 明细、时间、原始结算金额与状态;展开后看价格快照(规则 id + 版本、来源、档位、本地时间 + 时区、四项单价与计价单位、官方预设版本)与重算结果。
- 差额只在**同币种**且两侧金额都解析得出时给数,其余明确写「未重算 / 重算也算不出来 / 币种不同,不比较」。
- 重算三步:预览(只算不写,给扫描/估算/未估算条数与未估算原因分布)→ 确认执行(`UsageRecompute.run` → 写 `recomputed_*` 五列 + 记执行记录)→ 结果摘要;另有「清除重算结果」二次确认(只清 `recomputed_*` 五列)与「重算记录」面板。

### 12.3 金额与边界不变项

| 约束 | 落实方式 |
| --- | --- |
| 金额全程 `BigDecimal` | `Decimal.parse` / `Decimal.plain`;合成与差额都在 `BigDecimal` 上做;REAL 兼容列只是附带写入 |
| 不同币种不相加、不换汇 | `SettlementMath.sumByCurrency` 按币种分桶;`delta()` 币种不同返回 null;合计卡按币种分行 |
| 无规则/未估算显示「未估算」 | `UsagePriceLogic.amount("") == "未估算"`;`RecomputeResult.unknown` 的 `amountText` / `currency` 为空、`amount` 为 null |
| 重算只写五列 | `RECOMPUTED_COLUMNS` 是常量,`writeOf` 只构造这五列,`UsageRecomputeWriteTest` 钉住「`cost` / `estimated_*` / `original_*` / `price_*` 一个都不出现」 |
| 不改 schema / 不加迁移 | 结算查询全 `SELECT`;重算记录存 SharedPreferences |
| 官方更新不覆盖用户配置 | `sameContent()` 纳入 `enabled`;`PriceRuleEnabledTest` 钉住「停用官方规则 ⇒ `SKIPPED_USER_MODIFIED`」 |
| 不改五 Tab / 设置面板结构 | 只把 `onOpenPrice` 从 `null` 换成路由跳转 |

### 12.4 测试与构建

最终文案变更后重新执行 `:app:compileDebugKotlin`、`:app:testDebugUnitTest` 和 `:app:assembleDebug`,均 BUILD SUCCESSFUL;全量 97 个测试类、866 例,失败、错误、跳过均为 0。以下表格及其后的测试数字保留为修复前的历史交付记录,不代表最新结果。

| 命令 | 结果 |
| --- | --- |
| `:app:compileDebugKotlin` | BUILD SUCCESSFUL |
| `:app:testDebugUnitTest` | BUILD SUCCESSFUL,**97 个测试类 / 853 例**,失败 0、错误 0、跳过 0 |
| `:app:assembleDebug` | BUILD SUCCESSFUL,产物 `app/build/outputs/apk/debug/app-debug.apk`(33,843,840 字节) |

新增测试(65 例):

| 文件 | 例数 | 钉住的规矩 |
| --- | --- | --- |
| `data/pricing/PriceRuleEnabledTest.kt` | 7 | `enabled` 默认 true;停用不参与匹配(退化为「没有规则」而不是 0 元);停用不占优先级;进 JSON;旧 JSON 缺字段默认启用;停用官方规则算用户修改、官方更新不覆盖 |
| `data/pricing/PriceRuleDraftTest.kt` | 17 | 金额十进制解析(不经浮点);命中/未命中留空沿用输入价;负价与非法文本被拒而非静默当 0;计价单位/币种校验;普通时段与跨午夜;`24:00` 只能作结束;开始等于结束报错;空星期 = 每天;节假日闭区间与真实日期;失效日期含当天转次日零点;生效期倒置/非法时区;重叠时段由阶段 3 校验器报出;差异文案;草稿 ↔ 规则不丢来源字段 |
| `data/UsageSettlementTest.kt` | 16 | 未重算/未估算/未计量三态区分;重算算不出来时金额为空;快照有无;同币种才给差额、跨币种与空币种返回 null;大小写不敏感;按币种合计(不跨币种);空/非法金额不参与合计;未知币种单独一桶;四种筛选条件;快照列清单;时间倒序 |
| `data/UsageRecomputeWriteTest.kt` | 9 | 写入列恰好是那五列;绝不写原始结算与价格快照列;成功时写定点文本 + 规则 id;未估算写 null/空串而非 0;计划重算走同一套 `PriceResolver`;无规则/停用规则 => 空金额 + 状态;峰谷不同时刻不同单价;汇总口径 |
| `ui/usage/UsagePriceStateTest.kt` | 16 | 预设四态判定(含「已修改」优先于「有新版本」);来源/核实/生效/版本文案;规则排序与启停文字;单条校验问题上抛;冲突只算启用规则;`amount` 的「未估算」语义与极小金额;差额文案四种分支;快照摘要;无快照不编造;分页偏移;差异清单;整页数据组装 |
| `i18n/EnStringsPatternsTest.kt`(+3) | 3 | 价格页固定文案、带数字摘要、模板句都能翻成英文且不残留中文 |

上述新增用例计数与 853 例通过的说法均为旧记录,不作为当前全量结果或无回退结论。最终全量结果以本节上方的 866 例为准。

### 12.4.1 审查修复与 i18n 核对(源码记录,非运行通过证明)

- 预设复制使用不与现有规则冲突的 ID,默认停用,避免立即与已有规则竞争;需要用户确认后启用。
- 重算写入 `recomputed_*` 五列,批量更新使用事务;`run` 与 `clear` 共用进程内锁互斥,不代表跨进程互斥。清除按确认时的区间限制,不触碰原始结算列;预览与执行期间的 `busy` 另用于界面防重入。
- 预览面板保存预览时的范围,确认执行使用该范围;清除确认也保存展示时的范围。范围快照不等于数据或规则快照:执行时重新读取规则和流水,预览后数据变化可能导致结果不同。
- 重算待处理流水读取失败时不返回部分行供预览或写入;读取配置与数据库是跨存储的独立读取,并非原子快照。尚缺针对跨存储并发变化及重算/清除互斥的相关集成测试。
- 历史结算合计与设置中的已存重算金额按币种展示,不跨币种相加;重算预览和执行摘要显示条数及未估算原因,不宣称展示金额。
- 历史结算将无价格的历史行与未估算分开计数;列表上限 500 条并给缩小区间提示。规则编辑保留来源等草稿字段,有差异时先确认。
- `EnStrings.kt` 补充价格页静态映射及失败、列表上限、历史无价格等动态句式规则;最终文案变更后单测已通过,但不能据此声称所有实际屏幕文案均已视觉验证。
- 仍需注意: `UsageRecompute.clear` 捕获异常后返回 0,调用方会显示「已清除 0 条」,无法区分无匹配记录与清除失败;`UsageRecompute.run` 在事务提交后记录日志,日志异常会导致返回 null,因此失败提示不一定意味着数据库未写入。另外 `UsageRecompute.stored` 捕获查询异常后仍返回已累计的统计,可能展示部分结果;上述「不使用部分结果」仅指重算待处理流水读取,不应推广到此概览。需要后续修复及验证,本次不改逻辑。

### 12.5 未执行项

- **未安装 APK、未启动 App、未做物理设备上屏**——按验收限制执行,`vscreen` 在本机不可用。
- 真机视觉验收(三个分段的观感、长列表分页手感、面板在小屏上的滚动、暗色主题下的开关与 chip 对比度)——**未执行**,由用户完成。
- 真机 DB 兼容验收(把 P4-A 时期的配置读进来、重算后核对五列与原始列都还在)——**未执行**,只由 JVM 契约测试覆盖;`androidTest` 下的 `UsageCompatDbTest` / `UsageMigrationDbTest` / `UsageRealDbMigrationTest` 未运行。
- 明细页「单条重算」按钮——本轮不做,历史重算按区间批量执行。

### 12.6 本轮明确不做

- 不接账单 API、不做 CSV 导入、不做账单对账。
- 不做汇率编辑(汇率仍只来自用户配置,缺了就不换算)。
- 不改导出 JSON 结构(导出继续走旧 `UsageSnapshot` 链路)。
- 不新增主题令牌、不引入图表库或导航库。
- 不改 `chat` 相关代码。
