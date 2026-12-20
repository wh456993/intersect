# Intersect 用量统计 / UI 重排 交接文档

生成时间:本轮会话结束时。用于开新对话窗口继续。
项目根:/storage/emulated/0/AndroidIDEProjects/intersect(Android / Kotlin / Compose 单模块,模块 :app,包 com.reimei.intersect)

---

## 一、当前状态一句话

主线代码大体写完,但**最新代码不能编译**。实测 `:app:compileDebugKotlin` 失败于
`ui/usage/UsageOverviewTab.kt` 第 220 / 227 / 237 行:

- 220:36 Unresolved reference 'IntrinsicSize'
- 227:38 Unresolved reference 'fillMaxHeight'
- 237:38 Unresolved reference 'fillMaxHeight'

原因:`RequestCards` / `StatCard` 用了 `IntrinsicSize.Min` 与 `fillMaxHeight()`,但文件顶部没有
`import androidx.compose.foundation.layout.IntrinsicSize` 与
`import androidx.compose.foundation.layout.fillMaxHeight`。

注意:先前记录的 `MainViewModel.kt:1334 UsageStatus.CANCELLED 未定义` **已经不存在**,
现行代码用的是 `com.reimei.intersect.data.pricing.MeteringStatus.CANCELLED`
(MainViewModel.kt:1241 与 :1326)。不要再去修那个不存在的问题。

---

## 二、构建环境(本机 ARM64 实测有效)

- aapt2 必须用 `/data/user/0/com.tom.rv2ide/files/home/.androidide/aapt2`
  (SDK build-tools 35.0.0 / 36.0.0 自带的 aapt2 在本机报 64-bit ELF not executable)。
  已写入全局 `~/.gradle/gradle.properties` 的 `android.aapt2FromMavenOverride`,项目 gradle.properties 也保留该行。
- `/data/data/com.tom.rv2ide/files/usr/tmp` 会被清掉,每次构建前 `mkdir -p`。
- gradlew 在 /sdcard 上无执行位,必须 `sh gradlew`。
- 完整命令(shell 后端不自动带环境变量):

```
mkdir -p /data/data/com.tom.rv2ide/files/usr/tmp
export ANDROID_HOME=/data/user/0/com.tom.rv2ide/files/home/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
export GRADLE_USER_HOME=/data/user/0/com.tom.rv2ide/files/home/.gradle
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=/data/user/0/com.tom.rv2ide/files/home/.gradle-tmp -Dorg.sqlite.lib.path=/data/user/0/com.tom.rv2ide/files/home/.gradle-tmp"
unset LD_LIBRARY_PATH
sh gradlew :app:compileDebugKotlin --offline --console=plain
```

- 每批先 compileDebugKotlin;全部完成后 `:app:testDebugUnitTest` + `:app:assembleDebug`。
  后台跑(run_in_background),compile 约 1 分钟级,全量单测 3~4 分钟。
- 构建日志有 Room KSP 的 libsqlitejdbc.so 重复加载警告,不影响成功。
- 长期跑构建把输出写 `/data/user/0/com.tom.rv2ide/files/home/xxx.log`,不要写 /tmp。

---

## 三、工作区状态(重要)

`git status` 共 76 项:大量未提交改动 + 一批未跟踪新文件(整个 `ui/usage/`、`data/pricing/`、
`UsageAnalytics.kt`、`UsageCenterBackup.kt`、`UsageRecompute.kt` 等)。
**这些是资产,禁止清理 / 覆盖 / reset / checkout**。
`ui/UsageChart.kt` 是已删除状态(被 `ui/usage/components/UsageLineChart.kt` 等取代)。

---

## 四、三条工作主线的现状

### 主线 A:用量统计(计量口径 + 总览修复)

已完成 / 已改:

- `data/UsageAnalytics.kt`
  - 修 `totals()` 的 mergeKey 空键过滤 bug(SQL 生成空分组键,读取时又按币种维度过滤空键,
    导致所有总计桶被丢,页面总计恒为 0)。改为仅在 `!mergeKey` 时过滤。
  - `modelDays`(本地日期 × 模型)聚合查询失败要抛异常,不能返回部分结果。
  - 仍存风险:`aggregate()` 等其他查询可能吞异常返回空 / 部分数据,未逐一收敛。
- `data/UsageTrend.kt`:模型日数据分组;空白模型名归「未知模型」;周桶标签统一用周一起始日。
- `data/ChatService.kt` / `data/DevApiClient.kt` / `MainViewModel.kt`:记账改到**网络终态**回调节点,
  失败 / 取消写未计量事件(REQUEST_FAILED / CANCELLED),有真实 usage 的失败仍按 ERROR 记流水;
  流式降级重试按每次物理 HTTP 请求独立计数。
- `data/ApiProbe.kt`、`ui/ApiKeyPages.kt`:诊断 / 连接测试接入终态记账,2xx 判成功,防重复记录。
- `ui/DevConsolePage.kt`、`data/MemorySummarizer.kt`、`data/MemoryJobs.kt`、
  `data/memory/MemoryRequestUsage.kt`(新增)、`MicroSummarizer.kt`、`NodeSummarizer.kt`、
  `MemoryRepairDraft.kt`、`MemoryPipeline.kt`、`MemoryRepair.kt`:memory 系列请求接入统一终态记账。
- 图表:`ui/usage/components/UsageLineChart.kt` 全零数据不再提前 return(改用安全缩放基数,
  仍绘零点 / 折线 / 选中标记);线形区分、横轴标签按点位定位、点击回调取最新状态。

已知缺口:

- `ChatService.askOnce` 仍未接统计回调(当前未发现生产调用方)。
- `GET /models` 走独立路径,未纳入统计,口径待定。
- 取消且服务商未回 usage 时只能记未计量取消,无法推算 token。
- 前置模型 / 记忆 / 诊断 / 控制台之外是否还有漏网入口未完全核查。
- 若要求「发起瞬间就持久记录」,需要 pending + 终态更新 + 崩溃恢复,会触碰 schema(本轮禁止),未做。

### 主线 B:用量备份中心

- `data/UsageCenterBackup.kt`(新增):逻辑读写 UsageDb 三表(call_logs / heartbeats / unmetered),
  逐单元格类型前缀编码(n / i: / f: / s: / b:),版本 + 列名校验,事务内「判空 → 校验 → 逐行插入」,
  任一步失败整体回滚;不替换正在打开的库文件或 WAL。
- `data/BackupFormat.kt`:`BackupPayload` 增加可选 `usage`,仅 Full 序列化 / 解析,旧备份为 null。
- `data/BackupService.kt`:Full 导出接 `snapshot`;`restoreAll` 接 `restore` 并返回 `usageStatus`,
  summary 展示恢复 / 跳过 / 旧备份 / 失败。
- `ui/BackupPage.kt`:合并与覆盖两种确认文案都说明「用量记录仅在本机三张用量表均为空时恢复」。
- `androidTest/.../UsageCenterBackupTest.kt`(新增 8 例):往返一致、空库 0 条、BLOB、
  任一表非空整段跳过、旧备份 null、版本不兼容回滚、字段不匹配回滚、行字段数不匹配回滚。
  用 `UsageDb(context, 临时库名)`,不碰真实用户库。

审查遗留(CHANGES_NEEDED,均未修):

1. `BackupService.kt:236` 导出端 `UsageCenterBackup.snapshot(...)` 没包 `runCatching`,
   统计库打不开会导致整份软件备份失败。应降级为 usage = null 并提示。
2. 「空库」判据含 `user_heartbeats`(每 10 分钟自动写一条),新机很快非空,
   导致「仅空库恢复」近似永不生效。需决定按表判断还是排除 heartbeats,并在提示里说明是哪张表阻挡。
3. 新增的用量备份文案未登记 `i18n/EnStrings.kt`(实测 grep「用量记录仅在本机三张用量表均为空时恢复」为空),
   英文界面会显示中文;需登记并在 `EnStringsPatternsTest` 加断言。
4. 逐单元格 JSONObject 编码在一年数据量下内存 / 文件膨胀风险,建议改扁平数组或分表分块。
5. `UsageCenterBackup.restore` 的 null 分支与 `BackupService.kt:339-341` 调用方文案重复(死代码),应收敛。
6. `BackupCounts` / 导入预览未体现用量条数,导出完成提示与恢复预览都不提用量。

### 主线 C:总览页按 V2 矢量稿重排(未完成)

参考稿:/storage/emulated/0/开发备份/UI 风格/INTERSECT_USAGE_MOBILE_UI_V2.svg(1100×1450,屏幕约 520×1190)。
文字规格:docs/ui-acceptance/USAGE_PHASE4_UI_PLAN.md。
**矢量图不得发到邮箱。**

`ui/usage/UsageOverviewTab.kt` 现状(498 行)已做的:

- 去掉页内重复大标题,只留一行弱化副标题「全部用量概览」。
- 顺序:副标题 → FeeCard(费用,分币种)→ RequestCards(总 Token / 请求次数两小卡)
  → SectionHeader「Token 消耗趋势」+ TrendCard → SectionHeader「消耗构成」+ DonutCard
  → RankCard → ActivityFooterCard。
- `overviewStatusLine()` 固定占一行,区分「无记录 / 仅未计量 / 有记录但未估算」。
- 无请求时仍绘制全部统计 UI(不虚构数据,零 token 显示 `—` 而非 0)。
- 顶部重复的空状态卡已移除。

仍要做:

- 卡片改为惰性渲染(当前 7 张卡塞在 UsagePage 的一个 LazyColumn item 里的普通 Column)。
- 核心区以总 Token 为第一焦点、金额分币种分行(V2 稿如此,当前费用仍在上)。
- 折线应画输入 / 输出双序列(当前是按模型的多序列)。
- 单点数据应用 `UsageSinglePointCard` 而不是画曲线(总览侧目前 import 了 `UsageSinglePointCard`
  但未使用 —— 属未清理的未用 import)。
- 构成区按稿合并 / 拆分卡片,节标题样式对齐 V2。
- 底部页签(总览 / 角色 / 模型 / 趋势 / 明细)、悬浮筛选(角色 / 模型 / 应用选择)按稿调整;
  当前时间筛选在顶部,未做 V2 的角色选择弹层。
- 视觉参数按 SVG 校正:卡片圆角 / 间距、水平基准、图例位置、字号令牌、折线轴域。
- 图表精度:折线点位、轴标签、环形图、数值格式。

---

## 五、测试

已新增 / 扩展:

- test:`UsageRecomputeTest`(批量计价异常、审计结果)、`ChatRequestFailureTest`(本地校验与事件构造)、
  `UsageTrendTest`(空白模型合并、非周一首条、跨年周桶)、`StreamingUsageTest`、`MemoryUsageTest`、
  `PreModelUsageTest`、`UsageAggregatorTest`。
- androidTest:`ChatStreamTest`(非流式成功 / HTTP 错误 / 非法 JSON / 空正文 / 发送后 IO 异常 /
  启动终态只发布一次 / 取消不发布终态;另有阻塞读取取消)、`UsageQueriesTest`(结算查询失败)、
  `UsageAnalyticsTotalsTest`(mergeKey 空键 SQLite 回归,用反射替换进程级库单例,有并发污染风险)、
  `UsageCenterBackupTest`、`UsageCompatDbTest`、`UsageMigrationDbTest`、`UsageRealDbMigrationTest`。

状态:

- 历史上(早于最新几批改动)compile / 单测(97 个测试类、866 例通过)/ assembleDebug / androidTest 源码编译均通过。
- **这些结果不覆盖最新代码**,最新一次 compile 已失败(见第一节)。
- 所有 androidTest **一台设备都没跑过**。部分设备测试会触及真实用户库(UsageRealDbMigrationTest 等),勿盲跑。

---

## 六、口径与决策(不要反悔)

用量统计:

- 成功且有 usage → 计费流水;成功无 usage → MISSING_USAGE 未计量事件;
  失败无 usage → REQUEST_FAILED;取消无 usage → CANCELLED;失败但响应含真实 usage → 按失败状态记流水并保留 token。
- 统计边界是「真实发起网络请求」:DevApiClient 在配置连接 + 本地取消检查之后、访问 outputStream 之前标 started。
  此前 URL / 配置异常或取消不计。连接失败算一次发起尝试,但不保证字节送达。
- 不虚构 token / 金额;usage 缺失不记 0;多币种分开展示,不做汇率换算。
- 统计写入是旁路:写库失败或回调异常不得影响聊天 / 记忆 / 请求本身。

备份:

- 用量只恢复到空库。目标任一用量表非空则整段跳过,不覆盖;旧备份无 usage 段时保留本机数据。
- 版本或列不完全匹配直接拒绝,不补默认值、不丢字段。
- 不替换正在使用的数据库文件或 WAL。

全局约束:不改数据库 schema / 不做迁移 / 不加依赖;只调布局与形状,沿用现有业务逻辑、交互、主题配色;
i18n 用中文原文作 key;最小改动,改共享代码前核查调用方。

---

## 七、未解决风险(写进结论邮件时要如实列出)

1. 跨存储读取非原子:新规则、旧价格配置、SQLite 流水分开读,预览与执行各自重读;
   `writeLock` 只覆盖进程内重算 / 清除,不覆盖所有配置写入与流水插入,也不能跨崩溃。
2. 历史迁移币种错配:迁移把 CNY `estimated_amount` 写进 `price_amount_text`,
   而 v3 新写入同列是原币金额;无逐行来源标记,不能安全推断修复,未改。
3. `UsageAnalytics` 等仍有吞查询异常返回空 / 部分数据的路径;价格规则保存也可能吞异常。
4. 隔离真库的并发、故障注入、重算 / 清除互斥与回滚测试不足。
5. 设备视觉验收、备份导出 → 空环境导入 → 图表绘制全链路均未实测。

---

## 八、通信(MICP/1.0)

- 已发:`MICP-20261206-ACS-UI-REVIEW-A914B7`(UI 对照 + 确认请求,无附件)。
  Gmail 发件记录与内容已核对,但**未核验 Outlook 实际收到**;用户已在会话内确认以 V2 为主参考。
- 方向:Gmail `wanluoming@gmail.com` → `luomingwan1990@outlook.com`。旧 Outlook 地址废弃。
- 每封要有唯一 Message-ID 与 MICP 标准头;发送后必须查实际邮件核验,不能凭 send 成功宣称投递。
- 发信走 mail.py 直调 Gmail API(MCP /mcp/v1 的发送类工具需 form elicitation,无 UI 桥会 isError)。
- **只在全部工作指令完成并验证后才回复 Claude**;回复是文字结果,含任务处理、测试证据、UI 对照、未解决风险,
  **不含矢量图文件**。

---

## 九、新窗口第一步

1. 补 `UsageOverviewTab.kt` 的两个 import,跑 `:app:compileDebugKotlin` 确认转绿。
2. 接着做主线 C 剩余项(惰性卡片、核心区焦点、双序列折线、单点摘要卡、视觉参数校正)。
3. 然后修主线 B 的 6 条审查遗留。
4. 收尾:完整单测 + assembleDebug,如实记录哪些没验证(设备测试、真机视觉)。
5. 最后按 MICP 发结论邮件。
