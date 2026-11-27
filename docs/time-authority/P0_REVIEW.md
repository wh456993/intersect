# P0 统一时间管理入口 —— 现状审查

审查范围:`data/time`(剧情时钟)、`data/clock`(虚拟时钟)、`data/console`(导演控制台)、
`MainViewModel` 里的全部时间读写点。审查以代码为准,结论都带文件与行号。

## 1. 现存两套时间体系

### 1.1 剧情时钟(正式时间状态)

| 组件 | 文件 | 职责 |
|---|---|---|
| `ClockState` | `data/time/ClockState.kt` | 分钟数 `exactTime`(0..1439)+ 日期锚点 `dateAnchor`(0 = 2026-01-01)+ 倍率/暂停/待注入补丁/地点/天气/纪年 |
| `SceneClock` | `data/time/SceneClock.kt` | 纯函数算法(推进 / 对齐 / 设时刻 / 场景编辑),不写盘 |
| `TimeAuthority` | `data/time/TimeAuthority.kt` | **唯一写入口**:校验 → 算新状态 → 过 `ClockWrites` 权限 → 记快照与事务 → 写日志 |
| `ClockWrites` | `data/time/ClockState.kt` | 写权限门:只认事务执行器 `director_tx_executor` |
| `ClockSession` | `data/time/ClockSession.kt` | 一次导演会话:解析 → 执行 → 回显,不碰 Android |
| `ClockLedger` | `data/time/ClockLedger.kt` | 状态 + 快照栈 + 事务日志,整份一个 JSON |
| `ClockStore` | `data/time/ClockStore.kt` | prefs 落盘,键 `ledger_<friendId>` |

写路径现状(`MainViewModel`):

| 行 | 场景 | 写入方式 |
|---|---|---|
| 833 | 角色信息页改基准时间 | `ledger.copy(state = merged)` 直接 save,无事务 |
| 875 | 新建角色播种开局时刻 | `BaseTime.seedLedger` 直接 save |
| 1169 | 总结轮落账 | `session.markSummary` + save |
| 1176 | 场景变更注入后清明细 | `session.consumeSceneChanges` + save |
| 1237 | `/time ...`(导演时间指令) | `session.command` + save |
| 1639 | 场景面板保存 | `session.editScene` + save |
| 1655 | 按 `tx_id` 回滚 | `session.rollback` + save |
| 988 | 删角色 | `ClockStore.remove` |

### 1.2 虚拟时钟(派生)

| 组件 | 文件 | 职责 |
|---|---|---|
| `TimeState` | `data/clock/TimeState.kt` | 毫秒时刻 + 暂停 + 最后交互 + 纪年 + 气象 + 时段词表 |
| `TimeMath` | `data/clock/TimeState.kt` | 毫秒 ↔ 年月日时分秒(UTC 整数运算) |
| `ClockAuthority` | `data/clock/ClockAuthority.kt` | 晶振时钟驱动,暂停/恢复剔除后台流逝,`setTime` / `advance` |
| `RollbackEvaluator` / `RefreshGate` | `data/clock/` | 时间回退评估 / 0.1h 节流 |

快照挂在 `WorldState.timeState`(`data/world/WorldState.kt`),落盘在 `WorldStore`。
写路径现状:`ensureWorld` 接管(restore + resume)、`runConsoleCommand` 的 `<#30>`、
`confirmRollback`、`onClockBackground` / `onClockForeground`、`initializeWorld`。

## 2. 问题清单

**Q1(根本问题)两条写入路径互不感知。**
`<#30>` 只调 `ClockAuthority.advance`(MainViewModel:1382),`/time advance 30` 只走
`ClockSession.command`(MainViewModel:1235)。执行其中一条,另一套时钟一动不动 ——
剧情注入用的是 `ClockState`(`SceneTime.applyTo`),世界状态用的是 `TimeState`,
于是模型看到的时间和顶栏状态条的时间可以相差任意长。

**Q2 同义指令的校验口径不同。**
`<#30>` 由 `DirectorConsole.advanceTime` 解析(上限一天,`MAX_ADVANCE_MINUTES = 1440`);
`/time advance` 由 `DirectorParser` 解析(`Advance` 只要求 `minutes > 0`)。两者都进不了
统一校验,新增写法就要改两个地方。

**Q3 落盘点分散、没有统一提交。**
6 处 `ClockStore.save` 各自「load → 改 → save」,没有事务边界;`markSummary` 成功而
`WorldStore` 失败、或账本写成功而世界状态没同步时,两套状态各自停在半路。

**Q4 缺统一事件通知。**
UI 感知时间变化靠两条互不相干的通道:`world`(`mutableStateOf`)与 `clockNotice`。
`/time ...` 走完后只更新 `clockNotice`,顶栏状态条与世界状态里的 `timeState` 不会跟着重算。

**Q5 并发写入无保护。**
`ClockSession` 每次调用现构造,读-改-写之间没有锁;`deliver`(主线程写剧情时钟)与
`initializeWorld`(协程里写虚拟时钟)可以交错。重复执行同一意图片段(连点、重试)也没有去重。

**Q6 时间回退只动虚拟时钟。**
`confirmRollback`(MainViewModel:1558)把虚拟时刻直接覆写成消息落盘时刻,剧情时钟不动 ——
它不属于「正式时间状态」写入(回退基准是真实消息时间,不是剧情时间),但现状没有任何地方
记录这个例外,容易被后来者当成遗漏而「顺手修掉」。

## 3. 可复用的既有设施(不要另造)

- `ClockWrites` 权限门 + `TimeAuthority` 的校验/快照/事务/回滚:统一入口直接复用,不新写一套。
- `TimeMath` 的整数换算与 `SceneCalendar` 的纪元(`SceneConfig.EPOCH_YEAR = 2026`):
  两套时钟的换算只需 `dateAnchor ↔ 天序号`、`exactTime ↔ 分钟`,不引入新算法。
- `DirectorPatch` 的 `ADVANCE` 语义:让 `<#30>` 与 `/time advance` 产出完全一样的事务。
