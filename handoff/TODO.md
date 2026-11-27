# 剩余待办(按优先级)

> 接手方式:先读 `handoff/README.md` 了解现场与硬性约定,再按 P0 → P1 → P2 推进。
> 每完成一项就跑一次 `sh gradlew :app:compileDebugKotlin --offline`,别攒到最后。

## 模块一~四(时间权威 / 世界状态 / 导演控制台 / 阻塞总结)

**代码全部落地并已接线,`assembleDebug` 通过,单测 0 失败。** 与既有 `data/time` 是**并存**关系:
新模块复用它的时段表(PeriodNouns/Period)与历法换算(SceneCalendar),但虚拟时钟是新的。

| 模块 | 内容 | 文件 |
|---|---|---|
| 1.1 | `TimeState`(毫秒时刻 / 暂停 / 最后交互 / 纪年 / 气象 / 时段词表)+ 毫秒换算 | `data/clock/TimeState.kt` |
| 1.1 | `TimeFormatter` 四形态(UI 显式 / UI 隐式 / 注入模型 / 系统底层) | `data/clock/TimeFormatter.kt` |
| 1.2 | `ClockAuthority`:物理时钟源 + 暂停/恢复(**剔除后台流逝差**)+ 覆写/推进 | `data/clock/ClockAuthority.kt` |
| 1.3 | `RollbackEvaluator`(diff >= 5 分钟出事件)+ `TimeRollbackEvent` | `data/clock/RollbackEvaluator.kt` |
| 1.4 | `RefreshGate`(0.1h = 6 分钟节流)+ `WorldTick`(hp/hunger/标签重算) | `data/clock/RefreshGate.kt`、`data/world/WorldState.kt` |
| 2.1 | `WorldState`(location/hp/hunger/statusTags/timeState)+ `Space`;`Item` 加 `status` | `data/world/WorldState.kt`、`data/Item.kt` |
| 2.2 | `ItemManager`(登记 / 改状态 / 按上下文查)、`SpaceManager`(改地点 / 随行人数 / 拓扑) | `data/world/ItemManager.kt`、`SpaceManager.kt` |
| 2.3 | `SemanticMapper`(数值→词)、`ContextInjector`(**注入文本不含任何十进制数字**) | `data/world/SemanticMapper.kt`、`ContextInjector.kt` |
| 2.4 | `PreModelEngine`(Temperature 0.2、JSON 解析、失败降级不崩、`apply` 装配) | `data/world/PreModelEngine.kt` |
| 2.x | 世界状态持久化(SharedPreferences + org.json,按角色一份) | `data/world/WorldStore.kt` |
| 3.1 | `DirectorConsole.parse`(尖括号五种语法,非法一律 null) | `data/console/DirectorConsole.kt` |
| 3.2 | `MainViewModel.runConsoleCommand`:就地执行 + 插一条 `Msg(system = true)` + 状态行回显 | `MainViewModel.kt` |
| 3.3 | `DirectorHelpData`(指令对照表数据)+ `DirectorHelpSheet`(点一行填示例进输入框);入口在附件面板的「指令帮助」,原「导演模式」位 | `data/console/DirectorHelpData.kt`、`ui/DirectorHelpSheet.kt` |
| 4.1 | `MemoryPipeline.executeBlockingSummary`(Mutex 单飞 + 快照比对 + Result)、`...Outcome` 版 | `data/memory/MemoryPipeline.kt` |
| 4.2 | `SummaryState`(Idle/Loading/Error)、`send()` 前置拦截(轮数 + 1 判到期)、`SummarySkipStore` | `data/memory/BlockingSummary.kt`、`MainViewModel.kt` |
| 4.3 | `ConversationPage`:Loading 文案 + 输入栏 `enabled=false` + 失败弹窗(重试/强制跳过)| `ui/ConversationPage.kt` |

接线点(改这些地方要看全):

- `ChatService.payload/messages/snapshotBlock/reply` 多了 `world: String? = null`:世界状态块合进
  第 2 条 user 快照,不额外多一条消息;另有 `askOnce()` 供前置模型引擎发一次性请求。
- `MainViewModel.send()` 拆成「拦截层(`send`)+ 主体(`deliver`)」:顺序是
  导演指令(尖括号)→ `/time` → 阻塞总结 → 正常发送。
- 轮次口径统一用 `summaryRounds(chat)`(**过滤 `Msg.system`**):导演通知与开场背景都不算一轮,
  否则 20 轮的节奏会被这些提示推着提前。注意老库里已有的 `to_round` 是按旧口径(含 system)写的,
  过滤之后可能比新轮数大 → 表现是「延后一段再总结」,不是错乱。
- 时钟生命周期绑在 `ConversationPage` 的 `LifecycleEventObserver`(ON_STOP → pause / ON_START → resume)。
  **`ensureWorld` 接管落盘状态后会立刻 resume**:落盘的暂停态只用于记录,否则冷启动后时钟整场冻结。
- 附件面板的页由 `ConversationPage` 里的一个 `SheetPage` 枚举决定(`Root/Help/Scene/Memory`),
  不再是几个互斥布尔。场景表单(时间/地点/天气)的入口从面板挪到了标题栏左上角那行好感度
  (小条已删,见下面「本体代入与世界侧解耦」;只有角色代入那一行可点)。

## 本体代入与世界侧解耦(本轮)

需求口径:本体代入就是「用户本人活在真实时间里」——**时间直接是系统时间(手机时间由网络授时同步)**,
没有独立的计时器,也没有物品 / 空间 / 人物这些可管理的世界。所以那条链路在运行时被切掉,不是只藏界面:

- `MainViewModel.hasWorld(friend)` 是唯一开关(只有 `AVATAR_BASED` 为 true),这些地方第一道判断都用它:
  `deliver`(物品目录 / 前置状态 / 剧情账本 / 世界状态 / 世界注入块 / 时间注入计划)、
  `refreshWorld`、`ensureWorld`、`worldForModel`、`evaluateRollback`、`confirmRollback`、
  `onClockBackground` / `onClockForeground`、`runConsoleCommand`、`runDirectorTime`、`saveScene`。
- 本体代入的时间来源仍是 `SceneTime.of(...)` → `TimeManager.formatMinuteAt(now)`(真实时间),
  注入计划固定为 `TimeRounds.plan(NONE)`(只有常量规则块,没有时间事实),状态行会明确回绝
  `/time`、`<...>` 与场景保存。
- 删掉了 `worldLabel` / `chatTimeLabel`:它们只服务顶栏那条小条,小条换成了 `ChatFavorLine`
  (只要好感度、无底框、无时间与世界文本)。
- 开发者控制台的角色信息页在 Self-insert 模式下也不再显示空间 / 物品管理器(与主聊天同一个口径)。
- 单测:`:app:testDebugUnitTest --offline` 全绿;`:app:assembleDebug --offline` 通过。
  **真机未核对**(按既定约定不启动 App 到物理屏)。

已知取舍 / 下一步:

1. **两套时钟并存**:`<#30>` 只动 `ClockAuthority`,`/time advance` 只动 `ClockState`(剧情时钟)。
   两者互不同步,所以「世界状态块里的时间」与「时间注入链里的时间」可能不一致。要彻底合并需要
   让 `<#...>` 走 `ClockSession`,属新任务。
2. **`PreModelEngine` 没有 UI 入口**:`MainViewModel.initializeWorld(...)` 已实现(灌时钟 + 物品落盘 +
   降级),但建角色流程不会自动调它 —— 自动开会每次创建角色都发一次付费请求,取舍留给用户拍板。
   **P1 已把「运行中提案」这条链路做成可用功能**(见下一节),开局世界那条仍然是「接口在、入口没有」。
3. **真机未核对**:阻塞总结的 Loading/Error 弹窗、导演指令的 System 消息、顶栏状态条、回退弹窗
   都是「代码上成立」,按约定没启动 App 到物理屏。
4. `TimeRules.RULES_TEXT` 第 2 条改成了「状态快照里可能出现日期与时段」:世界状态块每轮都带
   `时间:...`,不改这一句会与规则块「本轮不会向你提供当前时间」正面冲突。

## 空间管理器页(模块 2.2 的 UI 落地)

模块 2.2 的 `SpaceManager` 一直是**纯数据类**:它只被 `runConsoleCommand` 的 `<*地点名>` 与
`PreModelEngine.apply` 调用,而角色信息页那一行是 `ComingSoonRow("空间管理器")` 占位行 ——
所以「数据层做好了」与「界面上还写着开发中」两件事同时成立。

- `data/world/SpaceStore.kt`:拓扑按角色持久化(SharedPreferences + **MiniJson**;`encode` / `decode`
  是纯函数,能在 JVM 单测里真跑往返)。只存拓扑,**不存当前地点** —— 当前地点是 `WorldState.location`,
  唯一写入口仍是 `WorldStore`;两处各存一份必然打架。
- `ui/SpaceManagerPage.kt`:「当前地点」头 + 拓扑清单(点一行 = 设为当前地点 / 行内 ± = 改随行人数 /
  「删除」带确认弹窗,且删除不动当前地点)+ 底部「添加空间」→ `AddSpacePage`(名称必填、描述可空)。
- `MainViewModel`:`openSpaceManager` / `closeSpaceManager` / `openAddSpace` / `addSpace` /
  `deleteSpace` / `changeSpaceFollowers` / `setCurrentSpace`;`ensureWorld` 改成
  `SpaceManager(SpaceStore.load(...), stored.location)`(**之前只喂了当前地点,清单永远是空的**);
  `persistSpaces` 写完盘后把同一角色那份 `spaceManager` 换新,否则「加完空间立刻发消息」注入的拓扑还是旧的。
- 接线:`CharacterInfoPage` 的 SPACE 行换成可点入口(草稿形态仍标「创建后可用」——拓扑按角色 id 落盘,
  草稿还没有 id);`ShellPage` 加两个 SlideOverlay;开发者控制台的 `DevCharacterInfoPage` 也换成真的
  (存 `DEV_CONSOLE_ID` 自己那份),那里注释里「仍是开发中」的说法随之作废。
- `deleteFriend` 顺带 `SpaceStore.remove`,不留孤儿条目。

单测:`data/world/SpaceStoreTest`(8 例)钉住往返、坏文本降级、缺 id / 空名跳过、负数夹零、
引号换行往返、顺序保留。**界面仍未真机核对**(按约定不启动 App 到物理屏)。

## 时间子系统(阶段一~七)状态

**代码全部落地,并与聊天链路接通。** 单测 348 例全绿,`assembleDebug` 通过。

目录:`data/time/`(纯 Kotlin,不依赖 Android 除 `ClockStore` 的 prefs)。

| 任务 | 内容 | 文件 |
|---|---|---|
| T1.1 | 时段枚举 + 半开区间表(8 段覆盖 00:00–24:00) | `Period.kt` |
| T1.2 | 每时段默认名词 | `PeriodNouns.kt` |
| T1.3 | fallback 四级降级 + 降级标记 | `TimeFallback.kt` |
| T1.4 | 五份契约字段表 + 校验 | `TimeContracts.kt` |
| T1.5 | 轮次分类 + 普通轮白名单 | `RoundType.kt` |
| T1.6 | 阈值/模板/pending 消费规则 | `TimeConfig.kt` |
| T2.1 | `ClockState`(不含 `round_type`) | `ClockState.kt` |
| T2.2–T2.5 | 时段映射 / 推进 / 导演对齐 / 暂停倍率 | `SceneClock.kt` |
| T2.6 | 快照 + 事务日志 + 回滚 | `ClockLedger.kt` |
| T3.1–T3.5 | 规则块 / 普通轮 / 总结轮 / 临时查询 / 保险丝 | `TimeInject.kt` |
| T4.1–T4.5 | 总结触发 / 元数据 / 继承合并 / 注入位置 / 导演轻量事件 | `SummaryMeta.kt` |
| T5.1–T5.2 | 结构化指令 + 受限自然语言解析 | `DirectorTx.kt` |
| T5.3–T5.5 | 唯一写入口 / 事务日志 / 写权限隔离 | `TimeAuthority.kt` |
| T6.1–T6.3 | 只读约束 / 违规报时 / 标签复述清洗 | `TimeGuard.kt` |
| T6.4 | 角色查询时间(用后即焚) | `TimeGuard.kt` + `TimeInject.kt` |
| T7.1 | 四类日志 | `TimeLog.kt` |
| 接线 | 事件 → 轮次类型 → 注入计划 | `TimeRounds.kt` |
| 接线 | 解析 → 执行 → 快照/日志 → 回滚(不碰 Android) | `ClockSession.kt` |
| T2.6 | 按角色的账本落盘 | `ClockStore.kt` |
| 序列化 | 自建纯 Kotlin JSON(JVM 单测里 `org.json` 是空实现) | `MiniJson.kt` |
| 场景面板 | 三字段(时间/地点/天气)编辑 + `<旧变更新>` 一次性注入 | `SceneFields.kt` |
| 时间管理器 | 基准时间(程序设定的初始账本)+ 非公元纪年解析/格式化 | `BaseTime.kt` + `SceneFields.kt` |

### 导演模式场景面板(时间/地点/天气)

聊天输入栏的「+」弹出附件面板,面板里的折线图图标进入导演模式,再从下方弹出三字段面板。

- 字段冻结为 `SceneField.TIME / PLACE / WEATHER`,**没有第四项**;地点/天气上限 40 字(`SceneConfig`)。
- 人读时间格式 `2026.5.6 8:22`(月/日/时不补零,分钟两位),用固定纪元把 `ClockState.dateAnchor`
  往返成日期,换算全为无时区整数逻辑。
- 写入口仍是 `TimeAuthority.applyScene(...)`:无差异直接返回 `null`(不写时钟、不产生事务、不注入);
  有差异则记快照 + 事务日志、生成 pending 补丁里的 `changes`,可按 `tx_id` 回滚(回滚会恢复地点/天气)。
- 注入形态由 `DirectorEvents.format(...)` 决定:有 `changes` 时逐行渲染 `<旧值变更新值>`,
  否则仍走原轻量事件模板。
- **一次性**:下一次聊天进入导演事件轮时注入,发出成功后 `consumeSceneChanges(...)` 清掉 `changes`,
  补丁本体保留给下一次总结吸收 —— 所以同一行变更不会每轮重复出现。

已接入现有链路的地方:

- `ChatService.payload/messages/reply` 多了 `time: InjectionPlan?` 参数:规则块进 system 末尾,
  动态块(临时事实 / 导演事件 / 总结块+元数据)单独成条,位置固定为「记忆块之后、当前输入之前」。
- `MainViewModel.send()`:构造请求时确定 `round_type`(有记忆总结 ⇒ 总结轮;否则有 pending 补丁 ⇒
  导演事件轮;否则普通轮),回复落地前过 `OutputGuard.sanitize`,总结轮成功后 `markSummary` + 落盘。
- `MainViewModel.runDirectorTime()`:`/time ...` 指令入口(不受 `DevMode` 门禁),回显走新的
  `clockNotice` 状态行;`rollbackClock()` 按 `tx_id` 回滚。
- `MainViewModel.deleteFriend()` 顺手 `ClockStore.remove`。

### 时间管理器:基准时间与非公元纪年

「时间管理器」是角色信息页(`CharacterInfoPage`)里的一行,**角色代入专属**,点开是基准时间编辑页
(`BaseTimePage`)。(早期版本它在创建角色页的角色卡下面,后来随「点模式即进角色信息页」一起挪了过来,
交互没变:能填、能改、格式不对时「完成」不可点。)

- 基准时间是**程序设定的**初始 `ClockState`,有两条写路径:
  - 新角色:`BaseTime.parse(...)` + `BaseTime.seedLedger(...)`,经 `MainViewModel.addFriend(..., baseTime)`
    直接作为账本初始状态落盘 —— 不产生导演事务、不记快照,事务日志从空开始;
  - 已有角色:`BaseTime.mergeInto(current, text)` 只换时间四项,地点 / 天气 / 倍率 / 暂停 /
    待注入的导演补丁全部保留,事务与快照也不动。**别用 `parse` 的结果整份覆盖** ——
    那会把导演设过的场景清成空串、把待注入补丁抹掉。
- 角色信息页那一行:有具体时刻时显示 `基准时间 · <值>`,由 `MainViewModel.baseTimeLabel()` 拼;
  草稿(还没改过)时显示 `基准时间(程序设定的)`。
- 非公元纪年只影响**人读文本**,不参与推进 / 跨日 / 闰年等算法,内部仍用 `dateAnchor` 天序号:
  `eraName` 空串表示公元,`eraPlusSign` 决定是否显式显示 `+`。
- 格式为「纪年名 + 空格 + 年份」,如 `第三纪 +2026.1.2 0:30`;解析认 `.` / `/` / `-` 三种日期分隔符
  与全角冒号/点/斜杠。年份范围 `-9999..9999`,纪年名上限 12 字且不能含数字(`SceneConfig`)。

顺带的两处收尾:

- **图标改标准黑色**:输入栏「+」(3 处)、附件面板图标、折线图图标(`LineChartIcon` 默认值)的 tint
  全部统一为 `AppTheme.colors.textPrimary`;灰色等同未激活,不再出现。
- **i18n**:新增基准时间 / 纪年提示 / 校验失败的英文对照,`EnStringsPatternsTest` 收敛原先重复的
  基准时间用例(合并为「文案会翻译」+「带具体时刻只翻前缀」两条),并钉住导演面板格式提示已是带纪年的版本。

这条路径的验证记录(本轮):

```
sh gradlew :app:compileDebugKotlin --offline   → BUILD SUCCESSFUL
sh gradlew :app:testDebugUnitTest --offline    → BUILD SUCCESSFUL,348 例 0 失败
sh gradlew :app:assembleDebug --offline        → BUILD SUCCESSFUL(APK 已重建)
```

时间相关测试类(`app/src/test/java/com/reimei/intersect/data/time/`):`PeriodTest`、`PeriodNounsTest`、
`TimeFallbackTest`、`MiniJsonTest`、`TimeContractsTest`、`RoundTypeTest`、`TimeConfigTest`、`ClockStateTest`、
`SceneClockTest`、`ClockLedgerTest`、`TimeInjectTest`、`SummaryMetaTest`、`DirectorTxTest`、`TimeGuardTest`、
`TimeLogTest`、`TimeIntegrationTest`、`TimeRoundsTest`、`ClockSessionTest`、`TimeAcceptanceTest`、
`SceneFieldsTest`、`SceneEditTest`、`EraTimeTest`,外加 `data/ChatServiceTimePayloadTest`(请求体拼接契约)与
`i18n/EnStringsPatternsTest`(导演面板 / 基准时间文案规则反查)。

### T7.4 验收清单自动化

`TimeAcceptanceTest` 把需求第 8 节的 16 条逐条跑真实链路(不是断言常量),失败时连编号与原文一起报。
另有一条用例钉住「编号连续且不重复」。

### T7.5 人工核对(仍需人看,无法自动化)

1. **AI 输出样本里是否真的不再自行报时 / 复述标签** —— `OutputGuard` 只保证「命中就删」,
   没有命中但换个说法的报时(如「日头偏西」)只能靠人读回复判断是否需要补词表。
2. **元数据虽已贴尾,模型是否仍把它当台词引用** —— 自动化只能验证它排在总结块末尾且带「非台词」标记。

核对方式:真机聊 20 轮触发一次总结,把请求体与回复各存一份人工过一遍(按约定本轮未做真机启动)。

## 本轮已完成的既有待办

- **主聊天「回滚」已落地**:`MainViewModel.rollbackTo` + `ConversationPage` 长按菜单的「回滚」+ 确认弹窗,
  入口不受 `DevMode` 门禁(普通模式可达)。截断逻辑抽成 `data/Chat.kt` 的纯函数 `truncateAt()` 并有单测。
- **回滚/删除后在飞回复不再追加**:`send()` 记下这一轮的提问对象,回复到达时若它已不在会话里就丢弃
  (同时把消耗流水提到这个判断之前,已计费的请求在统计里仍看得到)。
- **纪元守卫可测 + 更严**:`MemoryStore.nextEpoch()` 同一秒内也递增(`maxOf(now, prev + 1)`),
  `clear()` / `reconcile()` 都走它;守卫命中时不再谎报「总结完成」,改为记一条错误并返回 `Fail`(可重试)。
- **提示词长度上限**:`MemoryPromptStore.MAX_LENGTH = 4000`,`cap()` 代理对安全;`init` / `setPrompt` /
  `draft()` / `template()` 四处同源裁剪;编辑框下方有「已用 N / 4000 字符」计数。
- **多选顶栏重叠**:换成 `SelectionTopBar`(返回 44dp + 标题 `weight(1f)` 省略 + 三个动作),不再有叠字风险。
- **i18n**:补记忆库/控制台缺失条目与 8 条 patterns(含新的回滚文案),新增
  `EnStringsPatternsTest` 钉住「真拼出来的中文能匹配到规则」;删掉半句死条目「这条消息以及它之后的」。
- **`rollbackTo` / `deleteMsgs` 会清理残留多选项**(`pruneSelection`),多选状态不再指向已删对象。


## P0 — 待确认(需要用户拍板)

### 记忆块文案格式与需求有偏差

需求给的固定格式用**全角竖线 `|` 与全角逗号 `,`**:

```
【记忆上下文|角色过去经历,非用户发言】
[即时记忆层·最近3条总结]
[总结1|生成时间|覆盖轮次]
```

当前实现(`data/ImmediateMemory.kt` 的 `MemoryInject`)用**半角** `|` 与半角逗号:

```
【记忆上下文|角色过去经历,非用户发言】
[即时记忆层·最近 2 条总结]
[总结1|2025-01-15 14:05|第 1-20 轮]
```

**本轮已向用户提过这个问题但没得到回答,先按「不动」处理**(半角保持原样)。
若之后决定改成全角,需要同步改:`MemoryInject.HEADER` / `SECTION` / `block()` 的拼接、
`MemoryInject.RULES` 里的措辞,以及 `ChatServiceMemoryPayloadTest`(8 例里多处硬编码)与
`ImmediateMemoryTest` 的断言,改完跑单测。

## P1 — i18n 收尾(英文模式下会显示中文)

主界面三个页面(`MemoryPage` / `ConversationPage` / `DevConsolePage`)的**可见文案已全部登记**:
现存的「未登记」只剩 `${}` 插值串与 `log()` 日志串,前者由 `patterns` 覆盖并有测试,
后者不进界面。

仍需处理的是**其它页面的记忆相关文案**(`CharacterInfoPage` / `ShellPage` 等)与 `contentDescription`:

- `contentDescription` 传的是裸中文字符串(如 `ConversationPage` 的「退出多选」「聊天信息」),
  不经过 `t()`,英文模式下 TalkBack 仍读中文。这是既有约定,要么统一改走 `t()`,要么在
  `EnStrings` 里把这些条目删掉免得误导。

**怎么重新生成清单**(本机无 python/node,用 shell):

```sh
mkdir -p build/tmp/i18n
grep -oh '"[^"]*"' app/src/main/java/com/reimei/intersect/ui/{MemoryPage,ConversationPage,DevConsolePage}.kt \
  | tr -d '"' | grep -P '[\x{4e00}-\x{9fff}]' | sort -u > build/tmp/i18n/ui.txt
grep -oP '^\s*"\K[^"]+(?="\s+to\s+)' app/src/main/java/com/reimei/intersect/i18n/EnStrings.kt \
  | sort -u > build/tmp/i18n/en.txt
comm -23 build/tmp/i18n/ui.txt build/tmp/i18n/en.txt | grep -v '^['"'"'$]'
```

(`$` 开头的是 Kotlin 插值或日志串,不逐条翻译。)

## P2 — 审查遗留项(都是小项,但别跳过)

1. **控制台与主聊天的一致性**:身份匹配(`msg.role == "user"` → `User.Me`)与列表 `key`
   在两处各写了一遍(`DevConsolePage.consoleRounds()` 与 `MainViewModel`/`ConversationPage`),
   核对口径是否一致(尤其 `it.error` 过滤与空文本过滤)。主聊天没有 error 消息,目前等价。
2. **控制台的 `rollbackTo` 仍逐条删除**:主聊天已改用 `truncateAt()` 纯函数,控制台那份是
   `DevMsg` 版本,可以照抄一份 `truncateDevAt()` 并复用同一批测试思路。
3. **确认弹窗的条数文案已统一**:主聊天与控制台都改成「从这条起的 N 条都会被删除」,
   N 含被点的那条自己,英文对 N==1 有单独说法。
4. **`MemoryJobs` 丢弃路径的错误条数**:每次纪元冲突都会 `recordError` 一条,
   错误日志上限 20 条,频繁回滚时可能被刷屏 —— 观察是否需要合并同类项。
5. **可达性复核**:记忆库入口(角色信息页 / 控制台)、「回滚」入口、`PromptCard` 都不能挂在
   `DevMode.enabled` 这类默认关闭的开关上。当前三者都不门禁 —— 保持。
   例外是调试类入口:聊天页的记忆索引气泡与「调试记录」共用 `DevMode.enabled`(界面上叫
   「调试模式」)这一个总开关,这是用户明确要求的(一个开关,不分两个;「全部显示」那个
   老开关已删除,直接跟随总闸自动开/关)。
6. `androidTest/MemoryStoreTest.kt` 从未运行过(需要设备 + runner)。按约定不跑 instrumented,
   如果要用请先问用户。
7. **`reconcile` 现在无条件写盘**:纪元每次都变,内容比较永远不相等,已按此简化;
   若将来觉得删除消息时写 prefs 太频繁,再考虑把「纪元变更」与「内容变更」分开处理。

## 验证记录(时间子系统接入后)

最新一次(含基准时间 / 非公元纪年 / 图标黑色):

```
sh gradlew :app:compileDebugKotlin --offline   → BUILD SUCCESSFUL
sh gradlew :app:testDebugUnitTest --offline    → BUILD SUCCESSFUL,348 例 0 失败
sh gradlew :app:assembleDebug --offline        → BUILD SUCCESSFUL
```

**还没做**:真机安装 + 启动核对(按约定不做)。所以以下行为只是「代码上成立」,没有实际跑过:

- 每 20 轮自动总结的真实触发(需要 20 轮真聊天);
- 重启后滑块/轮数/总结列表的恢复(`MemoryStore` 逻辑有单测覆盖,但没有端到端验证);
- 记忆块与时间注入块在真实请求体里的样子(`ChatServiceMemoryPayloadTest` /
  `ChatServiceTimePayloadTest` 覆盖了拼接,但没看过真实报文);
- 「回滚期间在飞回复被丢弃」与「总结结果作废」这两条路径;
- 导演 `/time` 指令从输入框到时钟落盘的完整交互(单测只到 `ClockSession`,`MainViewModel`
  那一层需要设备)。

## 尚未接线的部分(下一步)

1. **导演控制台 UI**:`MainViewModel.runDirectorTime` 已能用,但目前只能从聊天输入框发
   `/time ...`(`send()` 里识别前缀);还没有时钟面板(展示精确时刻 / 时段 / 事务列表 / 回滚按钮)。
2. **临时查询轮的触发**:`RoundType.TEMP_QUERY` + `CharacterTimeQuery` 已实现并有单测,
   但还没接入「用户问『现在几点』」的识别入口(按 R6,这属于新任务,需要先定识别规则)。
3. **保险丝注入的实际触发点**:`TimeDedupe` 已实现,`MainViewModel` 目前只走「总结轮 / 导演事件轮 / 普通轮」
   三条分支,跨时段且没能总结时的 `fuse` 尚未接上(需要先决定跨时段判定放在哪一层)。
4. **控制台与主聊天的编排一致性**:`DevConsolePage` 的请求仍走旧签名(不带 `time`),
   若要求两处一致需要同样接入 `TimeRounds`。
5. **场景面板的人工交互核对**:面板弹出/收起位置、折线图入口、三字段输入与保存、保存后回显、
   返回键逐层收起、保存后下一轮 `<旧变更新>` 只出现一次 —— 都是代码上成立,尚无真机核对
   (按约定不启动 App 到物理屏、不用 vscreen)。
6. **完整导演时钟面板**:事务列表 + 回滚按钮仍未做;当前只有三字段场景编辑与保存,
   回滚只能由 `rollbackClock()` 从代码路径触发。
7. **基准时间 / 纪年的人工核对**(按约定不自动跑):角色信息页时间管理器展开/保存/校验失败提示;
   改完基准时间后导演设过的地点 / 天气是否还在(这是 `BaseTime.mergeInto` 的契约,
   已有 JVM 单测钉住,但界面上的往返仍需手点一遍);`第三纪 +302.5.6 8:22` 与
   负数年份在导演面板与回显里能否往返;图标是否为纯黑(不再有灰色观感)。
8. **创建角色新流程的人工核对**:点「角色代入」/「本体代入」进的草稿页标题是否带模式名、
   草稿里加的物品与改的基准时间是否在点「完成」后落盘、退回表单改点另一种模式后物品是否不再掉落。


## GSP-Lite 阶段一(空间数据底座)已落地

代码在 `data/gsp/`,文档在 `docs/gsp/`(规范 / 架构审查 / 测试报告 / 交付报告)。**未接任何 UI 与会话链路**,
所以不影响现有功能;`:app:testDebugUnitTest` 651 例全绿(`data/gsp` 新增 139 例,T01–T20 全覆盖),
`:app:assembleDebug` 通过。

- **分层**:`model` → `serialization`(复用 `data/time/MiniJson`)→ `validation` → `schema`(版本/迁移)
  → `storage`(私有目录文件,原子写)→ `repository`(唯一读写入口,`Result` + `suspend` + `Mutex`)。
- **存储位置**:`files/gsp/maps/<escaped mapId>.json`,一份地图一个文档;文件名做 `#XXXX` 转义防目录穿越。
- **必须知道的三条口径**:读宽容(未知字段/未知枚举降级 + 告警)、写严格(校验不过整份拒绝,一字节不写)、
  未知 `schemaVersion` 一律拒绝(不静默兼容)。解析期丢过实体时**拒绝覆盖写**(防静默删数据)。
- **还没做的事**:接 UI / 导入器 / GIS 计算 / 寻路;与 `data/world` 的「当前地点」映射;`getAllMaps` 目前
  fail-fast(一份坏文件整表失败);`MapRepositories.file` 每次新建实例(跨实例并发写靠原子 rename 兜底)。
  详细限额见 `docs/gsp/GSP_LITE_PHASE1_DELIVERY.md` 第 8 节。

## P1 前置模型(本轮完成)

代码:`data/world/PreModelConfig.kt`(三模式 + 触发判定)、`ui/PreModelSettingsPage.kt`(设置 → 前置模型)、
`MainViewModel.maybeRunPreModel` / `commitWorldProposal`。审查与方案见 `docs/pre-model/P1_REVIEW.md`。

本轮修掉的真缺陷(每条都有测试):

1. `PreModelConfig.init()` **从未被调用** → 冷启动后模式永远是出厂的「关闭」,用户开过的开关等于没开。
   现在 `MainActivity.onCreate` 里紧跟 `MemoryPromptStore.init` 读一次。
2. `proposalPrompt` 用 `take()` 取对话**开头**,与注释「只取尾部」相反 → 对话一长模型看的是旧场景。改 `takeLast`。
3. 智能触发只判 `atRound - lastRound >= interval` → 删消息 / 回滚让轮数变小后永远不达标,一直哑着。
   补 `atRound <= lastRound` 分支。
4. i18n 表里 `"关闭" to "Off"` 与用量页的 `"关闭" to "Close"` 撞同一个 key → 用量页关闭按钮被翻成 Off。
   `Off` 档中文原文改成「关闭(默认)」。
5. `deleteFriend` 漏清 `preModelRound`(按角色的内存水位)。
6. 顶栏状态条的词(`濒死` / `极度饥饿` / `未知之地`)与「好感 {0}」全都没登记 i18n → 英文模式下这一行是中文。
   现在 `worldLabel` 逐词 `t()`(地点是用户数据,不翻),词表与模板都登记了。

测试:`PreModelTriggerTest`(10)、`WorldProposalRulesTest`(14)、`PreModelProposalTest`(8)、
`EnStringsPatternsTest` 新增 3 例。全量 `:app:testDebugUnitTest --offline` **706 例 / 0 失败 / 0 跳过**,
`:app:assembleDebug --offline` 通过。

**仍然没做**:开局世界(`initializeWorld`)没有 UI 入口(继续保持不自动调);智能触发水位只在内存,
重启后必定跑一次;没有可用 KEY 时设置页没有任何提示。

## P2 GSP-Lite 第二阶段(只出设计,未实施)

`docs/gsp/GSP_LITE_PHASE2_DESIGN.md`:四段流水线(抽取 → AI 补全 → 规范化 → 提交)、
`UnifiedMapData`(候选数据,**不是** `MapData`)、`MapImporter` 契约、GeoJSON / KML / CSV / 自研 JSON /
图片 / PDF 六种适配器、职责边界表、规范化规则、三道校验门、17 条任务拆分(P2-01..P2-17)、风险表。

**先做 P2-01 / P2-02 / P2-03**:它们都是阶段一欠下的债(`getAllMaps` fail-fast、`MapRepositories.file`
每次新建、`unreadable > 0` 无修复通道)。不做这三件,导入器会在「列地图失败」「并发写丢失」
「坏地图无法重建」三处踩坑。

## 真机验收(P1,未执行)

6 项全部**未执行**:阻塞总结弹窗、导演指令 System 通知、顶栏状态条、时间回退弹窗、指令帮助面板、
空间管理器页。按既定约定没有把 App 启动到物理屏、也没用 vscreen,所以这些只能记「代码上成立」。

手工验收清单(路径 / 预期现象 / 触发困难的项怎么造条件 / 记录模板)见
`docs/ui-acceptance/P1_MANUAL_CHECKLIST.md`,由用户手点后回填结果。

