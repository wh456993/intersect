# P0 实施方案 —— 唯一时间写入入口

## 1. 权威与派生的划分

| 角色 | 对象 | 理由 |
|---|---|---|
| **正式时间状态(唯一权威)** | `ClockState` / `ClockLedger` | 本来就带校验、权限门(`ClockWrites`)、事务日志、快照与 `tx_id` 回滚;注入给模型的时间(`SceneTime.applyTo`)与顶栏时间文本都取自它 |
| **派生状态** | `TimeState`(`ClockAuthority`) | 毫秒精度,只驱动世界数值刷新(`WorldTick`)、节流(`RefreshGate`)与时间回退评估;它没有事务语义,不该成为权威 |

新增 `data/clock/UnifiedTimeAuthority.kt`,它是**唯一**能同时改动两者的类:

```
调用方 ──▶ UnifiedTimeAuthority
              ├── 1 校验(复用 DirectorParser / TimeAuthority 的 require)
              ├── 2 正式时间:ClockSession.applyCommand → TimeAuthority(事务 + 快照 + pending 补丁)
              ├── 3 派生镜像:把 (after − before) 的分钟差应用到 ClockAuthority.setTime
              ├── 4 提交:ClockPersistence.save(账本) + saveVirtual(世界状态)
              ├── 5 事件:TimeChangeEvent(单调序号)发给调用方
              └── 6 失败:两套状态一起回到 before,盘上账本也写回 before
```

`data/time/ClockPersistence.kt` 把 `ClockStore` 收口成接口(`load` / `save` / `remove`),
`PrefsClockPersistence` 是唯一的 Android 实现 —— 正式时间状态的落盘只在这一处。

## 2. 镜像策略:保偏移,不搬基准

**不能**把虚拟时钟直接设成「剧情时钟对应的毫秒」。虚拟时钟的基准是真实
`System.currentTimeMillis()`(世界状态按真实流逝推 hp / 饥饿),剧情时钟的基准是
`2026.1.1 08:00`;一搬基准,`WorldTick` 会算出几个月的时间差,角色瞬间饿死。

所以镜像只搬**增量**:

```
deltaMillis = millisOf(after.clock) − millisOf(before.clock)
virtual.setTime(before.virtual + deltaMillis)
```

`millisOf` 用 `ClockBridge`:`(SceneConfig 纪元天序号 + dateAnchor) × 一天 + exactTime × 一分钟`,
与 `TimeMath` / `SceneCalendar` 同一口径(UTC 整数,无时区)。推进 30 分钟,两套时钟各走 30 分钟,
偏移量恒定 —— 这就是「不分叉」的定义。

`ClockAuthority.setTime` 而不是 `advance` 的原因:剧情时钟推进时 `SceneClock.directorAdvance`
会**临时解除暂停**(导演跳时间是强制语义),虚拟时钟是 `advance` 在暂停态下空操作 ——
用 `setTime` 才能让暂停中的虚拟时钟也跟着跳,且保持暂停状态不被改写。

## 3. 接线的读写点

| 入口 | 改前 | 改后 |
|---|---|---|
| `<#30>`(聊天框) | `clockAuthority.advance` | `gateway.advanceMinutes(30, source = CONSOLE_ADVANCE)` |
| `/time ...` | `session.command` | `gateway.command(text)` |
| 场景面板保存 | `session.editScene` | `gateway.editScene(draft)` |
| 总结落账 / 清明细 | `session.markSummary` / `consumeSceneChanges` | `gateway.markSummary` / `gateway.consumeSceneChanges` |
| `tx_id` 回滚 | `session.rollback` | `gateway.rollback(txId)` |
| 基准时间(角色信息页) | `ledger.copy(...)` 直接写 | `gateway.setBaseTime(text)`(**只写账本**,不镜像) |
| 新建角色播种 | `ClockStore.save` | `gateway.seedBaseTime(state)`(**只写账本**) |
| 时间回退确认 | `clockAuthority.setTime` | `gateway.rewindVirtualTo(millis)`(**只写虚拟时钟**,见下) |
| 进出后台 | `clockAuthority.pause/resume` | `gateway.pauseVirtual()` / `resumeVirtual()` |
| 删角色 | `ClockStore.remove` | `ClockPersistence.remove` |

两处「只写一侧」是**有意**的,并写进 KDoc:

- **基准时间**只写账本:改的是这个角色以后的开局时刻,当前的虚拟时钟可能属于另一个会话,
  镜像过去等于把别人的时间推走。
- **时间回退**只写虚拟时钟:回退基准是「最后一条消息的真实落盘时刻」
  (`Msg.memory.storedAt`),它不在剧情日历上;把它硬套进 `dateAnchor` 会凭空造出剧情时间。

## 4. 并发 / 重复 / 失败三件事

- **并发**:`UnifiedTimeAuthority` 的所有写操作串行化在一个进程级锁里,并且**每次写前
  重新从 store 读账本**(`session.restore(store.load(friendId))`)—— 两个入口交错执行不会
  基于旧账本算新状态。
- **重复**:写了但状态未变(如暂停态下推进被倍率吃成 0 分钟)一律不落盘、不发事件、返回
  `applied = false`,并把这笔事务从账本里撤回 —— 连点两次不会多出一条「什么都没变」的事务。
- **失败**:`store.save` 或 `saveVirtual` 抛错时,账本(内存 + 盘)与虚拟时钟都回到 before,
  返回 `applied = false` 与原因;调用方照旧拿到一句可显示的回显,不用区分异常。

## 5. 事件

```kotlin
data class TimeChangeEvent(
  val seq: Long,            // 进程内单调递增,便于 UI 与测试断言「一次写只发一次」
  val source: TimeWriteSource,
  val before: TimeSnapshot,
  val after: TimeSnapshot,
  val txId: String?,        // 没有事务的写(播种 / 回退)为 null
  val atRound: Int,
)
```

`MainViewModel` 的监听器只做两件事:`timeRevision += 1`(`mutableStateOf`,Compose 单点重算)
与记下 `lastTimeEvent`(调试 / 测试可读)。回显文案仍由各调用点自己决定,统一入口不加工文本。

## 6. 不做什么

- 不合并 `ClockState` 与 `TimeState` 的数据结构(会牵动注入、世界状态、账本格式与全部单测)。
- 不改 `ClockState` 的账本 JSON 格式,不加字段,不迁移已有数据。
- 不把 `ClockState.paused` 与 `ClockAuthority.isPaused` 合并:前者是剧情暂停(模型侧),
  后者绑 Activity 生命周期(物理侧),合并会改变世界数值刷新节奏,超出本轮范围,已记入 TODO。
- 不新增 UI。
