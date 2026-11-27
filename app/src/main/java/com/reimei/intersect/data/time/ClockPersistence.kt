package com.reimei.intersect.data.time

import android.content.Context

/**
 * P0 —— 剧情时钟账本的**落盘接口**。
 *
 * 为什么要把 [ClockStore] 收口到接口后面:统一时间写入口
 * ([com.reimei.intersect.data.clock.UnifiedTimeAuthority])必须在 JVM 单测里能跑
 * (失败回滚、并发写入这些都得靠假实现来构造),而 `ClockStore` 依赖 `Context`。
 * 这里只做一层接口 + 一个 prefs 实现,**不复制任何序列化逻辑** —— 编解码仍然是
 * [ClockLedger.encode] / [ClockLedger.decode],这里只有 prefs 的读与写。
 *
 * 纪律:正式时间状态的落盘**只允许**在实现类里调用 [ClockStore],
 * 其它模块一律拿这个接口([PrefsClockPersistence] 或测试里的假实现)。
 */
interface ClockPersistence {

  /** 读某个角色的账本。读不出来返回空账本([ClockLedger] 的默认值),不抛。 */
  fun load(friendId: String): ClockLedger

  /** 写某个角色的账本(整份覆盖:状态 + 快照 + 事务同生共死)。 */
  fun save(friendId: String, ledger: ClockLedger)

  /** 删角色时清掉账本,不留孤儿键。 */
  fun remove(friendId: String)
}

/** prefs 实现:唯一碰 [ClockStore] 的地方。 */
class PrefsClockPersistence(context: Context) : ClockPersistence {
  private val appContext: Context = context.applicationContext

  override fun load(friendId: String): ClockLedger = ClockStore.load(appContext, friendId)

  override fun save(friendId: String, ledger: ClockLedger) {
    ClockStore.save(appContext, friendId, ledger)
  }

  override fun remove(friendId: String) {
    ClockStore.remove(appContext, friendId)
  }
}
