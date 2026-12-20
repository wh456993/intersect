package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.BaseTime
import com.reimei.intersect.data.time.ClockLedger
import com.reimei.intersect.data.time.ClockPersistence
import com.reimei.intersect.data.time.ClockSession
import com.reimei.intersect.data.time.ClockState
import com.reimei.intersect.data.time.ClockTxLog
import com.reimei.intersect.data.time.DirectorCommand
import com.reimei.intersect.data.time.DirectorOutcome
import com.reimei.intersect.data.time.SceneCalendar
import com.reimei.intersect.data.time.SceneDraft
import com.reimei.intersect.data.time.TxOperator
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

/** 一次时间写的来源。只用于事件与日志,不参与任何算法。 */
enum class TimeWriteSource {
  /** 聊天框的尖括号指令 `<#30>`。 */
  CONSOLE_ADVANCE,

  /** 结构化导演指令 `/time ...`。 */
  DIRECTOR_COMMAND,

  /** 导演面板保存(时间 + 地点 + 天气)。 */
  SCENE_EDIT,

  /** 总结落账 / 清掉已注入的场景明细(程序基线)。 */
  SUMMARY,

  /** 角色的基准时间(开局时刻)。 */
  BASE_TIME,

  /** 按 `tx_id` 回滚。 */
  ROLLBACK,

  /** 只动虚拟时钟(时间回退 / 进出后台冻结),不动正式时间状态。 */
  VIRTUAL,

  /** 前置模型的提案经过程序校验后提交。 */
  PRE_MODEL,

  /** P0 —— 按现实时间速率自动推进(程序基线)。 */
  PROGRAM_TICK,
}

/** 某一刻的两套时间状态:**正式时间状态**([clock])与派生的虚拟时钟([virtual])。 */
data class TimeSnapshot(val clock: ClockState, val virtual: TimeState)

/** 统一时间变更事件。一次成功的写只发一条。 */
data class TimeChangeEvent(
  /** 进程内单调递增的序号:测试与 UI 都靠它判断「这是一次新的变化」。 */
  val seq: Long,
  val source: TimeWriteSource,
  val before: TimeSnapshot,
  val after: TimeSnapshot,
  /** 这次写产生的事务 id;没有事务的写(基准时间 / 只动虚拟时钟)为 null。 */
  val txId: String? = null,
  val atRound: Int = 0,
)

/** 一次写的结论。`applied = false` 时 [rejection] 非空的是「被拒绝」,为空的是「没有变化」。 */
data class TimeWriteResult(
  val applied: Boolean,
  val echo: String,
  val rejection: String? = null,
  val tx: ClockTxLog? = null,
  val before: TimeSnapshot,
  val after: TimeSnapshot,
)

/**
 * P0 —— **唯一的时间写入入口**。
 *
 * 背景:项目里原本有两套互不相干的时间写入路径 ——
 * 聊天框的 `<#30>` 只推进 [ClockAuthority](虚拟时钟),`/time advance 30` 只写
 * [ClockState](剧情时钟),两者各自 load → 改 → save,于是模型看到的时间和顶栏状态条可以
 * 相差任意长。
 *
 * 本类把「一次时间写」定义成一件**不可分割的事**:
 *
 * 1. **校验**:指令参数(推进量为正、倍率 > 0、时刻 0..1439)由 [com.reimei.intersect.data.time.TimeAuthority]
 *    统一把关,不合法直接拒绝、不动任何状态;
 * 2. **正式时间**:走 [ClockSession.applyCommand] → `TimeAuthority`,拿到校验、快照、事务日志与
 *    pending 导演补丁(权限门 [ClockWrites] 也仍然只有事务执行器能过);
 * 3. **派生镜像**:把「正式时间走了多少」这段**增量**应用到虚拟时钟(见 [ClockBridge]),不搬基准;
 * 4. **提交**:账本落盘([ClockPersistence])+ 世界状态落盘(`saveVirtual` 回调);
 * 5. **事件**:成功后发一条 [TimeChangeEvent],序号单调递增 —— UI 只认这一个通知;
 * 6. **失败回滚**:第 4 步任何一侧抛错,账本(内存与盘)和虚拟时钟都退回写前状态。
 *
 * 串行化:[Lock] 是进程级锁(虚拟时钟是所有会话共用的同一个实例),并且每次写前都
 * `session.restore(store.load(...))` 重新以盘为准 —— 两个入口交错执行不会基于旧账本算新状态。
 *
 * **不做的事**:不合并两套数据结构、不改账本 JSON、不自己算历法(全部复用 [ClockBridge])。
 */
class UnifiedTimeAuthority(
  /** 当前会话的角色 id。为 null 时只允许「只动虚拟时钟」的操作(没有账本可写)。 */
  private val friendId: String?,
  private val store: ClockPersistence,
  private val virtual: ClockAuthority,
  /** 虚拟时钟变化后的落盘(世界状态快照)。默认不落盘,给单测用。 */
  private val saveVirtual: (TimeState) -> Unit = {},
  /** 统一变更通知。 */
  private val onEvent: (TimeChangeEvent) -> Unit = {},
  private val clock: () -> Long = { System.currentTimeMillis() },
) {

  private val session: ClockSession =
    ClockSession(if (friendId == null) ClockLedger() else store.load(friendId), clock = clock)

  /** 当前两套状态(**只读**:不产生写入、不发事件)。 */
  fun snapshot(): TimeSnapshot = TimeSnapshot(session.state, virtual.snapshot())

  /** 当前账本(调试 / 测试用)。 */
  fun ledger(): ClockLedger = session.ledger()

  /**
   * `<#30>` 与 `/time advance 30` 共用的推进入口。
   *
   * 两条入口解析出来的都是 [DirectorCommand.Advance],所以事务、补丁、回显口径完全一致 ——
   * 「两种入口连续执行不会产生状态分叉」就是靠这一点保证的。
   */
  fun advanceMinutes(
    minutes: Int,
    atRound: Int = 0,
    source: TimeWriteSource = TimeWriteSource.CONSOLE_ADVANCE,
  ): TimeWriteResult = write(source, atRound) {
    session.applyCommand(DirectorCommand.Advance(minutes), atRound = atRound)
  }

  /**
   * P0 —— 按现实时间速率推进:现实里走过的整分钟 [minutes] 交给程序基线
   * ([ClockSession.advanceProgram] → [com.reimei.intersect.data.time.TimeAuthority.advanceProgram]),
   * 倍率由时钟自己乘,虚拟时钟按同一增量镜像。
   *
   * 暂停中(`/time pause`)或倍率把增量吃成 0 时返回 `applied = false`(不写盘、不发事件)。
   */
  fun advanceProgramMinutes(minutes: Int, atRound: Int = 0): TimeWriteResult {
    if (minutes <= 0) {
      return TimeWriteResult(applied = false, echo = "时间没有变化", before = snapshot(), after = snapshot())
    }
    return write(TimeWriteSource.PROGRAM_TICK, atRound) {
      val tx = session.advanceProgram(minutes, atRound = atRound)
      if (tx == null) {
        DirectorOutcome(echo = "时钟暂停或没有变化,未推进", applied = false)
      } else {
        DirectorOutcome(echo = tx.summary(), applied = true, tx = tx)
      }
    }
  }

  /** `/time ...` 全部结构化指令(对齐 / 推进 / 设时刻 / 暂停 / 倍率)。 */
  fun command(
    text: String,
    atRound: Int = 0,
    operator: TxOperator = TxOperator.DIRECTOR,
  ): TimeWriteResult = write(TimeWriteSource.DIRECTOR_COMMAND, atRound) {
    session.command(text, atRound = atRound, operator = operator)
  }

  /** 导演面板保存:时间 + 地点 + 天气一次落账。 */
  fun editScene(draft: SceneDraft, atRound: Int = 0): TimeWriteResult =
    write(TimeWriteSource.SCENE_EDIT, atRound) { session.editScene(draft, atRound = atRound) }

  /** 总结已生成:推进 `last_summary_period` 并消费 pending 补丁(不改时间,虚拟时钟不动)。 */
  fun markSummary(atRound: Int = 0): TimeWriteResult = write(TimeWriteSource.SUMMARY, atRound) {
    val tx = session.markSummary(atRound = atRound)
    DirectorOutcome(echo = tx.summary(), applied = true, tx = tx)
  }

  /** 场景变更已注入过一次:清掉变更明细。没有可清的东西时不写、不发事件。 */
  fun consumeSceneChanges(atRound: Int = 0): TimeWriteResult =
    write(TimeWriteSource.SUMMARY, atRound) {
      val tx = session.consumeSceneChanges(atRound = atRound)
      if (tx == null) {
        DirectorOutcome(echo = "场景变更已经清过,没有写时钟", applied = false)
      } else {
        DirectorOutcome(echo = "场景变更已注入,清掉变更明细\n${tx.summary()}", applied = true, tx = tx)
      }
    }

  /** 按 `tx_id` 回滚。找不到事务时不写、不发事件。 */
  fun rollback(txId: String, atRound: Int = 0): TimeWriteResult =
    write(TimeWriteSource.ROLLBACK, atRound) {
      val tx = session.rollback(txId, atRound = atRound)
      if (tx == null) {
        DirectorOutcome(echo = "没有可回滚的事务:$txId", applied = false, rejection = "没有可回滚的事务")
      } else {
        DirectorOutcome(echo = "已回滚 $txId\n${tx.summary()}", applied = true, tx = tx)
      }
    }

  /**
   * 改基准时间(角色信息页)。
   *
   * **只写账本,不镜像虚拟时钟**:基准时间是「这个角色以后的开局时刻」,而当前虚拟时钟属于
   * 正在开的那个会话;把它拖过去等于把别人的时间推走。
   */
  fun setBaseTime(text: String, atRound: Int = 0): TimeWriteResult =
    writeLedgerOnly(TimeWriteSource.BASE_TIME, atRound) { ledger ->
      val merged = BaseTime.mergeInto(ledger.state, text)
      if (merged == null) {
        null to "没有改基准时间:时间格式看不懂"
      } else {
        ledger.copy(state = merged) to "已更新基准时间:${SceneCalendar.label(merged)}"
      }
    }

  /**
   * 新角色的开局时刻(播种)。它不是一次导演事务,所以账本里没有事务与快照。
   * 同样**不镜像虚拟时钟**(此刻会话还没建立)。
   */
  fun seedBaseTime(baseTime: ClockState, atRound: Int = 0): TimeWriteResult =
    writeLedgerOnly(TimeWriteSource.BASE_TIME, atRound) { _ ->
      BaseTime.seedLedger(baseTime) to "已设定开局时刻:${SceneCalendar.label(baseTime)}"
    }

  /**
   * 时间回退:把虚拟时钟强制覆写到 [millis]。
   *
   * **只动虚拟时钟**是刻意的:回退基准是「最后一条消息的真实落盘时刻」(`Msg.memory.storedAt`),
   * 它不在剧情日历上,硬套进 `dateAnchor` 会凭空造出剧情时间。
   */
  fun rewindVirtualTo(millis: Long, atRound: Int = 0): TimeWriteResult =
    writeVirtual(TimeWriteSource.VIRTUAL, atRound, "时间已回退") { virtual.setTime(millis.coerceAtLeast(0L)) }

  /** 进后台:冻结虚拟时钟(不动正式时间状态)。已冻结时是空操作。 */
  fun pauseVirtual(atRound: Int = 0): TimeWriteResult = writeVirtual(TimeWriteSource.VIRTUAL, atRound, "已冻结虚拟时间") {
    if (virtual.isPaused) null else virtual.pause()
  }

  /** 回前台:恢复虚拟时钟并剔除后台流逝(不动正式时间状态)。没冻结过时是空操作。 */
  fun resumeVirtual(atRound: Int = 0): TimeWriteResult =
    writeVirtual(TimeWriteSource.VIRTUAL, atRound, "已恢复虚拟时间") {
      if (virtual.isPaused) virtual.resume() else null
    }

  // ── 内部实现 ──

  /** 正式时间状态 + 虚拟时钟一起写。 */
  private fun write(
    source: TimeWriteSource,
    atRound: Int,
    produce: () -> DirectorOutcome,
  ): TimeWriteResult {
    val id = friendId ?: return rejected(snapshot(), "没有会话,不改时间")
    synchronized(LOCK) {
      val ledgerBefore = store.load(id)
      // 以盘为准:上一次写可能来自另一个入口(甚至另一个 UnifiedTimeAuthority 实例)。
      // before 必须在读盘**之后**取,否则算出来的增量会拿旧状态当基准,虚拟时钟越走越偏。
      session.restore(ledgerBefore)
      val before = snapshot()
      val outcome = try {
        produce()
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        session.restore(ledgerBefore)
        return rejected(before, "没有改时钟:${reason(t)}")
      }
      if (!outcome.applied) {
        // 拒绝 / 没有可写的东西:produce 可能已经留下事务,整份退回盘上那份
        session.restore(ledgerBefore)
        return TimeWriteResult(
          applied = false,
          echo = outcome.echo,
          rejection = outcome.rejection,
          tx = outcome.tx,
          before = before,
          after = snapshot(),
        )
      }
      val tx = outcome.tx
      if (tx != null && tx.before == tx.after) {
        // 写了但状态没变(例如暂停中推进被倍率吃成 0 分钟):撤回这笔事务,不落盘、不发事件
        session.restore(ledgerBefore)
        return TimeWriteResult(
          applied = false,
          echo = "时间没有变化\n${outcome.echo}",
          tx = null,
          before = before,
          after = snapshot(),
        )
      }
      return commit(id, ledgerBefore, before, source, atRound, outcome)
    }
  }

  /** 落盘 + 镜像 + 发事件;任何一步抛错就整体回滚。 */
  private fun commit(
    id: String,
    ledgerBefore: ClockLedger,
    before: TimeSnapshot,
    source: TimeWriteSource,
    atRound: Int,
    outcome: DirectorOutcome,
  ): TimeWriteResult {
    val deltaMillis = ClockBridge.deltaMillis(before.clock, session.state)
    return try {
      store.save(id, session.ledger())
      if (deltaMillis != 0L) {
        virtual.setTime(before.virtual.currentTimeMillis + deltaMillis)
        saveVirtual(virtual.snapshot())
      }
      val after = snapshot()
      emit(source, atRound, before, after, outcome.tx?.txId)
      TimeWriteResult(applied = true, echo = outcome.echo, tx = outcome.tx, before = before, after = after)
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      // 事务失败:账本(内存 + 盘)与虚拟时钟一起回到写前,不留半份状态
      session.restore(ledgerBefore)
      runCatching { store.save(id, ledgerBefore) }
      restoreVirtual(before.virtual)
      rejected(before, "写入失败,已回滚:${reason(t)}")
    }
  }

  /** 只写账本(基准时间 / 播种),不碰虚拟时钟。`produce` 返回 null 表示不写。 */
  private fun writeLedgerOnly(
    source: TimeWriteSource,
    atRound: Int,
    produce: (ClockLedger) -> Pair<ClockLedger?, String>,
  ): TimeWriteResult {
    val id = friendId ?: return rejected(snapshot(), "没有会话,不改时间")
    synchronized(LOCK) {
      val ledgerBefore = store.load(id)
      session.restore(ledgerBefore)
      val before = snapshot()
      val produced = try {
        produce(ledgerBefore)
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        return rejected(before, "没有改时间:${reason(t)}")
      }
      val (next, echo) = produced
      if (next == null) {
        return TimeWriteResult(applied = false, echo = echo, rejection = echo, before = before, after = snapshot())
      }
      if (next == ledgerBefore) {
        return TimeWriteResult(applied = false, echo = "时间没有变化", before = before, after = snapshot())
      }
      return try {
        store.save(id, next)
        session.restore(next)
        val after = snapshot()
        emit(source, atRound, before, after, txId = null)
        TimeWriteResult(applied = true, echo = echo, before = before, after = after)
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        session.restore(ledgerBefore)
        runCatching { store.save(id, ledgerBefore) }
        rejected(before, "写入失败,已回滚:${reason(t)}")
      }
    }
  }

  /** 只动虚拟时钟(时间回退 / 进出后台)。`mutate` 返回 null 表示空操作。 */
  private fun writeVirtual(
    source: TimeWriteSource,
    atRound: Int,
    echo: String,
    mutate: () -> TimeState?,
  ): TimeWriteResult {
    synchronized(LOCK) {
      val before = snapshot()
      val mutated = try {
        mutate()
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        restoreVirtual(before.virtual)
        return rejected(before, "没有改虚拟时间:${reason(t)}")
      }
      if (mutated == null) {
        return TimeWriteResult(applied = false, echo = "没有变化", before = before, after = snapshot())
      }
      return try {
        saveVirtual(mutated)
        val after = snapshot()
        emit(source, atRound, before, after, txId = null)
        TimeWriteResult(applied = true, echo = echo, before = before, after = after)
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        restoreVirtual(before.virtual)
        rejected(before, "写入失败,已回滚:${reason(t)}")
      }
    }
  }

  /** 把虚拟时钟按快照放回去(时间 + 暂停 + 纪年 + 气象 + 时段表),并尽力落盘。 */
  private fun restoreVirtual(state: TimeState) {
    virtual.setTime(state.currentTimeMillis)
    if (state.isPaused) virtual.pause() else virtual.resume()
    virtual.setEra(state.eraName)
    virtual.setWeather(state.weather)
    virtual.setPeriodMap(state.timePeriodMap)
    runCatching { saveVirtual(virtual.snapshot()) }
  }

  private fun emit(
    source: TimeWriteSource,
    atRound: Int,
    before: TimeSnapshot,
    after: TimeSnapshot,
    txId: String?,
  ) {
    val event = TimeChangeEvent(SEQ.incrementAndGet(), source, before, after, txId, atRound)
    // 通知是 UI 的事:它出错不该把一次已经落盘的写判成失败
    runCatching { onEvent(event) }
  }

  private fun rejected(before: TimeSnapshot, echo: String): TimeWriteResult = TimeWriteResult(
    applied = false,
    echo = echo,
    rejection = echo,
    before = before,
    after = snapshot(),
  )

  private fun reason(t: Throwable): String = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName

  companion object {
    /**
     * 进程级写锁。
     *
     * 虚拟时钟([ClockAuthority])在应用里是**一个**实例(多个会话共用),所以哪怕两次写来自
     * 不同角色、不同实例的 [UnifiedTimeAuthority],镜像也必须串行 —— 否则「读 before → 改 →
     * 写 after」会互相覆盖。临界区里只有内存计算与 prefs `apply()`,不会卡主线程。
     */
    private val LOCK = Any()

    /** 事件序号,进程内单调递增。 */
    private val SEQ = AtomicLong(0L)

    /** 当前事件序号(测试与调试用:拿来当「有没有发事件」的基线)。 */
    fun currentEventSeq(): Long = SEQ.get()
  }
}
