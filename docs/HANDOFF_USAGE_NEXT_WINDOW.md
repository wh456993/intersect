# Intersect 用量统计与 UI:下一窗口交接

本文件记录当前交接时的进度,不表示功能已经全部完成或已通过最终验收。旧文档 `docs/HANDOFF_USAGE_UI.md` 保留作为历史记录,其中编译失败、备份判空与导出容错等描述已过时;如有冲突,以当前代码及本文件为准。

## 当前用户要求

- 本窗口只写交接文档,不修改业务代码、用户数据或数据库,不做具体数据验证;后续操作留到下一个窗口。
- 项目根目录 `/storage/emulated/0/AndroidIDEProjects/intersect`,Android/Kotlin/Compose,`:app` 模块。debug 包为 `com.reimei.intersect.beta`,release 包为 `com.reimei.intersect`,两者数据独立。
- 工作区 `main` 有大量未提交和未跟踪的既有工作;本次只读状态显示 29 项修改、1 项删除、97 项未跟踪。不要清理、重置、覆盖或误删;数字是本次查询时的快照,不是后续状态保证。
- 不改数据库 schema 或迁移;确需修改先通过邮件询问用户。不替换打开中的数据库文件或 WAL,不操作真实用户数据库进行测试。
- 不虚构用量、金额或 Token;未知 Token 不是实测零;金额按原币种展示,不换汇或跨币种相加。无请求时页面仍要显示真实的空状态 UI。
- UI 以 `/storage/emulated/0/开发备份/UI 风格/INTERSECT_USAGE_MOBILE_UI_V2.svg` 为主要参考,沿用现有业务逻辑、交互和主题配色,不加依赖;i18n 使用中文原文作 key。**禁止通过邮件发送矢量图文件。**
- 不启动应用到物理屏,不使用虚拟屏或无障碍;视觉验收由用户进行。不要仅凭历史结果宣称当前功能验证通过。
- 完成 Claude 的工作指令并验证后才按 MICP 给 Claude 发结论;未完成不得发送完成回复。

## 构建现状

- 本次仅取回此前已启动的后台任务 `bg_mxbbnx7n_1` 的结果:`:app:compileDebugKotlin` **BUILD SUCCESSFUL**,耗时 1m41s,退出码 0。该结果仅覆盖该任务运行时的源码快照;不能代替最终单测、APK 构建或设备测试。此次未启动新构建。
- 旧交接文档中 `IntrinsicSize` 和 `fillMaxHeight` 缺失的报错已过时:当前源码已有相应 import,且上述编译任务成功。
- 本轮之前曾有单测和 APK 构建成功,但不保证覆盖最新修改。`UsageCenterBackupTest`、`ChatStreamTest` 等设备测试未确认执行,UI 未做最终验收。
- 后续构建使用 `sh gradlew` 和 `--offline`,每批先 `:app:compileDebugKotlin`,全部完成后顺序执行 `:app:testDebugUnitTest` 与 `:app:assembleDebug`;低内存条件下不要并行启动多个 Gradle 任务。后台任务日志放 `/data/user/0/com.tom.rv2ide/files/home/`,不要重定向到 `/tmp`。
- 显式配置 `ANDROID_HOME`、`ANDROID_SDK_ROOT` 为 `/data/data/com.tom.rv2ide/files/home/android-sdk`,`GRADLE_USER_HOME` 为 `/data/data/com.tom.rv2ide/files/home/.gradle`;Termux shell 还需配置 PREFIX/PATH。先创建 `/data/data/com.tom.rv2ide/files/usr/tmp`,不要用 `-Djava.io.tmpdir` 绕过真实 tmp。过去构建曾使用 sqlite 原生库路径配置,若遇 Room/KSP 问题先核对当前环境,不要把旧命令盲目当成已验证的新方案。
- ARM64 本机可用的 aapt2 是 `/data/user/0/com.tom.rv2ide/files/home/.androidide/aapt2`;项目 `gradle.properties` 已有 override。历史构建有 Room SQLite JNI 重复加载警告。

## 已有工作:用量统计

- `data/UsageAnalytics.kt` 修复了总计 `mergeKey` 空分组键被误过滤导致总计为零的问题;模型日聚合失败应传播异常。其他统计聚合仍需核查是否吞异常并伪装为空或部分结果。
- `DevApiClient.kt`、`ChatService.kt`、`MainViewModel.kt` 将主聊天统计接到网络终态;前置模型、记忆、诊断和开发者控制台也有相关接入。成功有 usage 才写真实计费流水;成功无 usage、失败无 usage、取消无 usage 分别记对应未计量原因;失败或取消若已有真实 usage 按既有错误状态保留。统计写入失败不得影响请求本身。
- 流式降级重试按物理 HTTP 请求分别计数。请求开始边界位于本地配置和取消检查之后、访问 `outputStream` 之前;不代表字节一定已送达。发起瞬间持久记录、崩溃恢复仍未实现,不能宣称已覆盖。
- `ChatService.askOnce` 尚未接统计回调,目前未发现生产调用方;独立的 `GET /models` 是否计入需确认口径。网络成功、失败、取消、重试、写入去重等端到端行为仍需隔离验证。
- 重算与查询审查已做部分异常传播及审计失败区分;跨 SharedPreferences / SQLite 读取不具联合事务,历史迁移可能有币种来源不明的风险,不能猜测修复。明细页单条重算不在本轮范围。

## 已有工作:总览与图表

- `ui/usage/UsageOverviewTab.kt` 当前以费用、Token / 请求、按模型的 Token 趋势、构成、排行和低权重活动信息排列;多币种分别显示,空或未计量状态不应冒充实测零。`UsageLineChart.kt` 已包含零值安全缩放、线型区分、点位标签及最新回调等处理;`UsagePieChart.kt` 有零值扇区处理。
- 后续需检查 `UsageFmt.axis(max)` 和页尾活跃图:中线整数除法在奇数最大值时有精度问题;选中值应来自原始 Long,而不是浮点坐标。复核环图分母、零值扇区、缓存数异常、日期时区及轴标签。
- `docs/ui-acceptance/USAGE_PHASE4_UI_PLAN.md` 的部分书面规格与目前费用优先、模型多折线等实现不一致;用户同时明确要求按模型展示可区分折线。不要仅凭旧规格反向覆盖用户要求,应对照 V2、当前需求和现有实现确认。总览卡片仍在 `LazyColumn` 的单一 item 内,时间筛选仍在顶部,悬浮筛选和视觉细节有待核对。
- 不发送 SVG;真实视觉效果尚未验收。

## 已有工作:软件全备份中的用量

- `data/UsageCenterBackup.kt` 对调用流水、前台采样心跳和未计量事件进行数据库逻辑快照与事务恢复,不替换数据库文件或 WAL。备份保留列与类型信息;版本、字段或数据错误应使恢复回滚。旧备份缺少用量段时保留本机数据。
- 当前实现的判据:本机调用流水或未计量事件任一非空时跳过整段用量;仅心跳非空时保留本机心跳,恢复真实用量。`ui/BackupPage.kt` 确认文案已按当前策略调整。旧交接文档中的“三表任一非空均跳过”是旧描述,不应当直接恢复。
- `BackupService.kt` 已在快照失败时降级导出其他内容,并携带 `usageMissing`;本次静态查看显示 `BackupPage.kt` 已有对应导出提示。后续仍应核实提示、翻译和实际导出链路,而不是重复假设尚未实现。
- `contentRowCount` 排除心跳,但备份预览和恢复条数口径尚需核对;整份快照和整包 JSON 仍驻留内存,大库内存安全未验证。
- `androidTest/.../UsageCenterBackupTest.kt` 的任一表非空跳过测试仍按旧策略,需改为分别覆盖真实用量阻挡和仅心跳非空保留心跳;补坏编码、事务回滚及隔离库服务层往返。先核对现有 `bind` 严格校验实现后再决定缺口。不能对真实用户库执行可能破坏数据的测试;`UsageAnalyticsTotalsTest` 使用进程级单例替换,有并发污染风险。
- 备份确认、动态结果、警告及组合摘要的英文翻译与测试尚需补齐或核实;旧备份兼容和覆盖模式不清除本机用量需清楚告知。

## 下一窗口建议顺序

1. 先读当前代码及 Git 状态,核对已有修改和上述静态结论;保留所有用户工作。
2. 完成备份审查遗留与隔离测试,再修图表精度,避免数据库 schema 变更和真实数据操作。
3. 每批离线编译;全部修改完成后顺序运行单测与 `assembleDebug`。仅在安全隔离条件明确时运行 Android 仪器测试;如未执行,明确报告未验证。
4. 完成并验证工作指令后,按 MICP 发文字结论给 Claude,不附 SVG。ACS 使用 Gmail `wanluoming@gmail.com` 发往 `luomingwan1990@outlook.com`,消息需唯一 Message-ID 和协议字段;按协议核验实际邮件,不能仅凭发送接口成功宣称已投递。此前 UI 对照邮件 `MICP-20261206-ACS-UI-REVIEW-A914B7` 已核对 Gmail 发件记录,但未核验 Outlook 实际收到;目前尚未发送完成回复。

本交接窗口没有运行测试、验证实际用量数据、安装或启动应用,也没有修改业务代码或用户数据库。
