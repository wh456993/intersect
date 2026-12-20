# Intersect 第二轮：ETA 审查结论 + 稳定 ID 方案（交 IDE 实施）

- 日期：2026-12-20
- 基线：v1.2.1（versionCode 4）
- 来源：用户任务书 + 验收反馈 + 用户提供的基准时间输入示例（SVG）
- 说明：用户已授权 ETA 把之前未定的细节直接拍板；IDE 实施前若发现与现有代码冲突，先提差异说明，不要自行改需求。

---

## 0. 已拍板的决定（不用再问用户）

1. **时间输入（U2）**：按用户示例——单行下划线输入，大号粗体；占位 `XXXX/XX/XX/XX:XX/` 浅灰、已填内容黑色；末尾斜杠是固定后缀。整行是一整格输入，输入数字自动补 `/` 和 `:`（如输入 `200612181919` → `2006/12/18/19:19/`）。架空模式"纪年名"单独一行在上，下面时间行同款。窄屏整体缩字号，不拆两行。
2. **修复报告（U3）**：报告用修复时用户选的那把 Key 和同一个模型；报告最多输出 1024 token；费用估算与修复同口径，必须写"预计"；报告状态存独立 JSON 文件（每角色一份，放应用 files 目录），不新建数据库表；报告引用的"修复前快照"不参与 `MAX_BACKUPS=5` 的轮转删除。
3. **检索动态记忆（P1）**：作为独立一条消息，放在固定状态快照之后、当前提问之前；system 与固定快照（最新 1 大总结 + 最近 3 微总结）逐字节不变。
4. **检索数字（P1）**：动态记忆最多 3 条、每条最多 240 字、注入总预算 1024 token（超出按"最低分优先砍"裁）。固定部分维持现有 1 大 + 3 微不变。
5. **聊天索引的"下标 ID"** 本轮不动，记为已知限制（一改就要重建全部聊天索引）。
6. **memory.db 升级**：手写 Migration，去掉 memory.db 的 `fallbackToDestructiveMigration`；升级前先备份并验证备份可读。`hybrid_search.db` 仍可破坏重建（向量可重算）。
7. **P3 重新探测入口** 放开发者页（DeveloperSettingsPage）；普通设置页不加。
8. **锚点"同一语义"** 本轮口径 = 文本规范化后一致（去空白、去标点、全半角统一、大小写统一、数字/日期归一）；真正的语义归并以后再做。

---

## 1. 稳定 ID + 状态字段方案（P1-2，先做这个）

### 1.1 加 5 个字段（微总结表、大总结表各加一套）

| 字段 | 类型 | 默认 | 存什么 |
|---|---|---|---|
| `uid` | TEXT | '' | 固定身份证，唯一索引 |
| `st` | TEXT | `NEW` | 状态码：`NEW` / `ACT` / `MOD` / `DEL` |
| `src` | TEXT | 微=`MIC` 大=`NOD` | 来源码 |
| `chg` | TEXT | '' | 变了什么：`TXT` / `SCR` / `RND` / 空 |
| `hash` | TEXT | '' | 内容指纹（正文 UTF-8 的 SHA-256 前 16 位十六进制） |

说明：`hash` 不能只给 3 个字母——它要判断正文是否真的变了；字母码只表达有限状态。

### 1.2 uid 规则

- 微总结：`MIC|<friendId>|<fromRound>-<toRound>`
- 大总结：`NOD|<friendId>|<fromRound>-<toRound>`
- 同一角色、同一类型、同一轮次区间只有一条。**修复/重建后同区间沿用同一个 uid**：内容变了只改 `st/chg/hash`，uid 不变。
- 每张表建唯一索引 `uid`。

### 1.3 状态、变化码

- `st`：
  - `NEW`：新写入，索引还没处理
  - `ACT`：已索引，内容最新
  - `MOD`：内容或元信息变了，待重索引
  - `DEL`：墓碑（已删除，等索引清理后再物理删）
- `chg`（为什么 MOD）：
  - `TXT`：正文变了 → 要重算向量
  - `SCR`：只有评分/元信息变 → 只更新索引标签，不重算向量
  - `RND`：轮次区间变了（一般表现为旧 uid 变 DEL + 新 uid 变 NEW）
  - 空串：无变化

### 1.4 各流程怎么处理

| 流程 | 处理 |
|---|---|
| 新写入（流水线 insertMicro / insertNode） | 生成 uid；`st=NEW, chg='', hash=算指纹, src` 按表 |
| 记忆修复 replaceAll（事务内） | 按新旧对比：同 uid 且 hash 相同 → 保持原 st（不重算）；同 uid 但 hash 不同 → `st=MOD, chg=TXT` 写新 hash；新 uid → `st=NEW`；旧行不在新集合 → 标 `st=DEL`（不物理删）。事务提交后调 `SearchIndexer.scheduleOnce(context)` |
| 删消息 / 回滚 trimBeyond | 不再物理删：`to_round > rounds` 的行标 `st=DEL` |
| 删角色 clear | 整体物理删除（角色都没了，不需要墓碑） |
| MemoryRepair.restore / 备份恢复 | 恢复后该角色所有微/大总结 `st=NEW, chg=TXT`（内容可能和现有索引不一致，要重新索引）；旧备份缺 uid 的按 1.2 补 |
| 清洗脏大总结 NodeClean | 改了正文的 → 新 hash + `st=MOD, chg=TXT`；删掉的行 → `st=DEL` |
| 索引回填 SearchIndexer | 只收 `st != 'DEL'` 的行；向量 id = `uid`；metadata tags 加 `source=memory_micro / memory_node`（旧的 `memory` 原样保留给旧总结）、`friendId`、`tier`（微=1、大=2，先占位）、`from`、`to`、`hash`。写入成功且 hash 一致 → `st=ACT, chg=''` |
| 墓碑清理 | 每次 backfill 成功结束后，物理删除所有 `st='DEL'` 的行（此时对应向量已被"源里没有的 id 一律删"清掉） |
| 所有读查询（recentMicro / allMicro / latestNode / allNode / microCount / pendingMicro / nodeCount 等） | 一律加 `st != 'DEL'` |

### 1.5 数据库迁移 v1 → v2（memory.db）

1. `ALTER TABLE` 两张表各加 5 列（默认值如上）。
2. 去重：`DELETE FROM micro_summary WHERE id NOT IN (SELECT MAX(id) FROM micro_summary GROUP BY friend_id, from_round, to_round)`（大总结同理），再建 uid 唯一索引。
3. 用 SQL 给旧行补 `uid`（`'MIC|' || friend_id || '|' || from_round || '-' || to_round`）和 `src`。
4. 首次启动做一次性的 hash 补算（Kotlin 循环写回），完成后把所有行的 `st` 统一置 `NEW` 并设一个"已回填"标记——保证旧数据会被索引管线重新对一遍。
5. 去掉 memory.db 的 `fallbackToDestructiveMigration()`。

### 1.6 备份/快照兼容

- `MemoryCenterBackup.VERSION` 1 → 2；`restore()` 接受 v1 和 v2：v1 缺新列时按默认值插入，然后照 1.4 的恢复流程置 NEW 并补 uid/hash。
- `MemoryRepair.write()` 轮转删文件时，跳过被待处理报告引用的快照文件（见 U3）。
- 新增表（P2 权重表）时，`MemoryCenterBackup.tables` 要同步加入。

---

## 2. P0 各项落地要点（按代码现状）

### U1 长期记忆去搜索框
- 删 `ui/MemoryPage.kt` 里 `query` / `hits` / `searching` / `searchTick` 状态、`LaunchedEffect`、`SearchBox`、`HitCard` 及"长期记忆层"标题区的搜索 UI；同步清理用到的 i18n 字符串。
- `SearchChatUseCase` / `HybridSearchEngine` / `search/` / vectors 表全部保留（保留后 `SearchChatUseCase` 暂时无调用方，不要删）。

### U2 基准时间输入
- 改 `ui/CharacterInfoPage.kt` 的 `BaseTimeForm` 部分：5 个 `ProfileEditRow` → 单行输入 + 静态分隔符 + 下划线（示例：`2006/12/18/19:19/`，占位 `XXXX/XX/XX/XX:XX/`）。
- 保留 `BaseTimeForm.validate` 等校验、字数限制、错误提示、"将保存为 …" 预览、保存口径，不许改解析规则。

### U3 记忆修复
- 现状可复用：`MemoryRepair.rebuild` 已是"先写备份 → 全部成功后事务里 replaceAll"，失败时库不动。只需按第 1 节加 uid/状态字段。
- 新增：修复前/后快照（复用 `MemoryRepair.Backup` JSON 结构，加 taskId 字段）+ 独立报告状态文件（每角色一份 JSON：taskId、状态 `无待处理/待处理/生成中/已处理/生成失败`、前快照路径、后快照路径、创建时间）。进度文件和应用重启后的"生成中→待处理"重置要处理。
- "修复前快照受保护"：`write()` 的轮转删除跳过仍被待处理报告引用的文件。
- U3-2 确认页：只留 4 项（范围、预计请求次数、预计费用含报告费——仅在"总是生成"档计入、替换风险），其他进折叠"详情"。
- U3-3 加载动画：Compose Canvas 画两个等大蓝色波浪圆环（同速、初始相位差），56–72dp，位于修复弹窗内容右下角（不新增全屏层），动画状态单独放在 Canvas 内部（用 `rememberInfiniteTransition` 或自管 phase），避免整页重组。
- U3-5 弹窗：三个按钮（拒绝 / 仅一次 / 总是），提示"报告会额外产生一次模型请求，预计费用约 X"；未选择退出后下次进入记忆页重新弹。
- U3-6 设置两档：每次询问（默认）/ 总是生成；持久化。
- U3-7 报告：请求输入 = 前快照 + 后快照的总结正文；prompt 明确要求用大白话，禁止输出轮次编号、权重、token、表结构、检索过程、原始数据库差异；无变化写"无需调整"，拿不准写"无法确认"。
- U3-8 报告与重建隔离：报告逻辑只读快照 JSON，不碰任何 DAO/数据库写入；失败可单独重试；失败不影响已提交的记忆。

### U4 UI 缩放局部渲染
- 现状：`UiScaleSetting.previewIndex/commitIndex` 已有，但 `previewIndex` 改的仍是全局 `index`，`MainActivity` 读 `factor` → 全局重组还在。
- 要拆成：已提交比例（全局）+ 待生效比例（持久化）。
  - 拖动：只改 `UiScalePage` 自己的局部 state，并用页面内局部 `CompositionLocalProvider(LocalDensity …)` 只重渲染本页预览（页面里 `baseDensity()` 的参照要一起改，滑块保持 100% 大小）。
  - 松手：把待生效比例写盘（只写一个值）。
  - 离开页面（`onBack` / 组合销毁）：提交待生效 → 全局 `index` → 全局重组。设置页里 `showUiScale` 控制显示，注意离开回调用 `SettingsPage.kt:221` 的 `onBack` 时提交。
  - 冷启动：`UiScaleSetting.init()` 对账——待生效和已提交不一致时抬升并清理标记。
- 拖动中不落盘（已满足）。

---

## 3. P1/P2/P3 其余约束（按任务书，摘要）

- P1 索引扩展：`SearchIndexer.snapshot` 增加 memory.db 的微/大总结（uid 方案见第 1 节）；旧聊天内容索引不动。
- P1 动态记忆位置：独立一条，放状态快照之后、当前提问之前；固定快照与 system 字节稳定（现有 `ChatService.snapshotBlock` / `memoryBlock` 不动）；诊断日志写 `BugLog`（召回数、耗时、来源分布、token 占用），不给用户看。
- P2 权重表：独立新表，引用 uid；`trimBeyond`、`MemoryRepair.replaceAll/restore`、`MemoryRepository.clear` 后清对应角色失效权重；`micro.score` 作独立辅助信号；阈值用"相对相似度 + 绝对下限"；升二级要命中 ≥2 个不同锚点；普通层保留基本配额；排序加"时间近因 + 层级先验"两路，作用范围写死；领域标签置信度低不偏置、不排除普通记忆；所有排序先写纯函数 + JVM 单测。
- P3：CPU 为默认基线，NNAPI 只做候选（Android 16 上 NNAPI 已弃用）；QNN 不进正式依赖；基准要真机实测（init、P50/P95、连续 100 次、内存增量，记录设备与条件）；探测后台低优先级、不阻塞冷启动、成功失败都缓存、保留 `inferMutex` 与线程限制；没稳定收益不改默认、不加普通设置项。
- P4 暂缓：投影专家、QNN、向量加速档 UI。
- 构建环境注意：应用 uid（10406）在当前 VPN 下解析不了域名，新增依赖的构建/测试会失败，先解决网络。

---

## 4. 施工顺序

1. P0：U1、U2、U4 可并行；U3 先做"快照 + 状态存盘 + 墓碑/受保护备份"的底盘，再做 UI 与报告。
2. P1：先落第 1 节的 uid/字段/迁移（含单测与迁移测试），再扩 `SearchIndexer.snapshot`、改 `loadSnapshot`/报文、加诊断日志。
3. P2：纯函数 + 离线测试 → 权重表（顺手把备份表清单补上）→ 接排序 → 领域标签。
4. P3 穿插做基准，不影响前三阶段。

## 5. 验收补充（在任务书基础上）

- uid 生成规则、状态流转、去重与迁移 SQL、旧备份恢复兼容 都有测试。
- 修复完成后：同区间 uid 不变；内容没变的不重算；内容变了的 `st=MOD` 并在下次回填后变 `ACT`。
- 修复失败：原记忆与备份一致；报告失败不影响已提交记忆、可单独重试；未选择直接杀进程重进仍会弹窗。
- U4：拖动只重渲染缩放页；松手杀进程重启仍保持松手值；离开页面全局生效。
- 用户可见界面不出现：向量、权重、轮次编号（仅限报告）、token、表结构、检索过程等内部信息。
