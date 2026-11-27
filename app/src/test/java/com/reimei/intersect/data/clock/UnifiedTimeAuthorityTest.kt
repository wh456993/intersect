package com.reimei.intersect.data.clock

import com.reimei.intersect.data.time.ClockLedger
import com.reimei.intersect.data.time.ClockPersistence
import com.reimei.intersect.data.time.ClockState
import com.reimei.intersect.data.time.Period
import com.reimei.intersect.data.time.SceneCalendar
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 验收 —— 统一时间写入入口把两套时钟绑成一件不可分割的事。
 *
 * 钉死六件事:
 * 1. `<#30>` 与 `/time advance 30` **产出同一份账本、同一段虚拟时钟增量**;
 * 2. 两种入口连续执行**不会分叉**(两套时钟的增量始终相等);
 * 3. 落盘失败时两套状态一起回滚,盘上不留半份数据;
 * 4. 被拒绝的指令 / 写了但没变化的事务**不落盘、不发事件**;
 * 5. 并发写入不会互相覆盖(进程级锁 + 每次写前以盘为准);
 * 6. 不存在绕过统一入口写正式时间状态的代码路径(源码扫描)。
 */
class UnifiedTimeAuthorityTest {

  // ── 夹具 ──

  /** 内存版账本 + 可注入的故障。 */
  private class FakeStore(seed: Map<String, ClockLedger> = emptyMap()) : ClockPersistence {
    val ledgers = LinkedHashMap<String, ClockLedger>(seed)
    var saveCount = 0
    var failSave = false

    override fun load(friendId: String): ClockLedger = ledgers[friendId] ?: ClockLedger()

    override fun save(friendId: String, ledger: ClockLedger) {
      if (failSave) throw IllegalStateException("磁盘满了")
      saveCount++
      ledgers[friendId] = ledger
    }

    override fun remove(friendId: String) {
      ledgers.remove(friendId)
    }
  }

  private val friend = "f1"

  /** 固定的物理时刻:虚拟时钟的推进量才可断言(锚点用同一函数,差值为 0)。 */
  private val fixedNow = 1_700_000_000_000L

  /** 剧情时钟的初始状态:2026.5.6 8:22(与 ClockModuleTest 同一口径)。 */
  private fun initialClock(): ClockState = ClockState(exactTime = 8 * 60 + 22)

  private class Rig(seed: ClockLedger) {
    val store = FakeStore(mapOf("f1" to seed))
    var now = 0L
    val virtual = ClockAuthority(systemClock = { now }, initialTimeMillis = BASE)
    val events = mutableListOf<TimeChangeEvent>()
    val savedVirtual = mutableListOf<TimeState>()
    var failVirtualSave = false

    fun gateway(friendId: String? = "f1") = UnifiedTimeAuthority(
      friendId = friendId,
      store = store,
      virtual = virtual,
      saveVirtual = {
        if (failVirtualSave) throw IllegalStateException("世界状态写不进去")
        savedVirtual += it
      },
      onEvent = { events += it },
      clock = { NOW },
    )

    companion object {
      const val BASE = 1_000_000_000L
      const val NOW = 5_000_000L
    }
  }

  private fun rig(clock: ClockState = initialClock()) = Rig(ClockLedger(state = clock))

  private fun ClockAuthority.millis(): Long = currentTimeMillis()

  // ── 1. 两种入口等价 ──

  @Test
  fun `两种入口推进同样的分钟数得到同一份账本`() {
    val console = rig()
    console.gateway().advanceMinutes(30, atRound = 3)
    val director = rig()
    director.gateway().command("/time advance 30", atRound = 3)

    val consoleState = console.store.ledgers.getValue("f1").state
    val directorState = director.store.ledgers.getValue("f1").state
    assertEquals(directorState, consoleState)
    // 8:22 + 30 分钟 = 8:52
    assertEquals(8 * 60 + 52, consoleState.exactTime)
    // 虚拟时钟的增量同样相等
    assertEquals(
      console.virtual.millis() - Rig.BASE,
      director.virtual.millis() - Rig.BASE,
    )
    assertEquals(30 * TimeMath.MILLIS_PER_MINUTE, console.virtual.millis() - Rig.BASE)
  }

  @Test
  fun `两种入口连点两次推进两倍且不分叉`() {
    val r = rig()
    val gateway = r.gateway()
    gateway.advanceMinutes(30, atRound = 1)
    gateway.command("/time advance 30", atRound = 2)
    gateway.advanceMinutes(15, atRound = 3)

    val state = r.store.ledgers.getValue("f1").state
    assertEquals(8 * 60 + 22 + 75, state.exactTime)
    // 两套时钟走的是同一段增量:虚拟时钟同样是 +75 分钟
    assertEquals(75 * TimeMath.MILLIS_PER_MINUTE, r.virtual.millis() - Rig.BASE)
    // 三笔成功写 → 三条事件,序号严格递增(序号是进程级的,只断言递增)
    assertEquals(3, r.events.size)
    assertTrue(r.events.map { it.seq }.zipWithNext().all { (a, b) -> b == a + 1 })
    assertEquals(
      listOf(TimeWriteSource.CONSOLE_ADVANCE, TimeWriteSource.DIRECTOR_COMMAND, TimeWriteSource.CONSOLE_ADVANCE),
      r.events.map { it.source },
    )
  }

  @Test
  fun `跨午夜推进锚点跟着走且虚拟时钟同样跨日`() {
    val r = rig(ClockState(exactTime = 23 * 60 + 50))
    r.gateway().advanceMinutes(30, atRound = 1)
    val state = r.store.ledgers.getValue("f1").state
    assertEquals(20, state.exactTime) // 00:20
    assertEquals(1, state.dateAnchor)
    assertEquals(30 * TimeMath.MILLIS_PER_MINUTE, r.virtual.millis() - Rig.BASE)
  }

  // ── 2. 回滚 / 拒绝 / 去重 ──

  @Test
  fun `落盘失败时账本与虚拟时钟一起回滚`() {
    val r = rig()
    r.store.failSave = true
    val result = r.gateway().advanceMinutes(30, atRound = 1)

    assertFalse(result.applied)
    assertNotNull(result.rejection)
    // 盘上没有新账本
    assertEquals(0, r.store.saveCount)
    assertEquals(initialClock(), r.store.ledgers.getValue("f1").state)
    // 虚拟时钟没动
    assertEquals(Rig.BASE, r.virtual.millis())
    // 失败不发事件
    assertTrue(r.events.isEmpty())
    // 统一入口自己的内存状态也回到写前
    assertEquals(initialClock(), result.after.clock)
  }

  @Test
  fun `世界状态落盘失败时两套状态也回滚`() {
    val r = rig()
    r.failVirtualSave = true
    val result = r.gateway().advanceMinutes(30, atRound = 1)

    assertFalse(result.applied)
    // 账本被写回写前那份(一次成功的写 + 一次回滚的写)
    assertEquals(initialClock(), r.store.ledgers.getValue("f1").state)
    assertEquals(Rig.BASE, r.virtual.millis())
    assertTrue(r.events.isEmpty())
  }

  @Test
  fun `被拒绝的指令不写不发事件`() {
    val r = rig()
    val result = r.gateway().command("/time advance -5", atRound = 1)
    assertFalse(result.applied)
    assertNotNull(result.rejection)
    assertEquals(0, r.store.saveCount)
    assertTrue(r.events.isEmpty())
    assertEquals(Rig.BASE, r.virtual.millis())
  }

  @Test
  fun `写了但状态没变的事务不落盘不发事件`() {
    val r = rig()
    val gateway = r.gateway()
    // 第一次:last_summary_period 从 null 变成当前时段 —— 真的变了
    val first = gateway.markSummary(atRound = 1)
    assertTrue(first.applied)
    val savesAfterFirst = r.store.saveCount
    val seqAfterFirst = UnifiedTimeAuthority.currentEventSeq()
    // 第二次:同一时段已经记过,且没有 pending 补丁 → 写了等于没写
    val second = gateway.markSummary(atRound = 2)
    assertFalse(second.applied)
    assertEquals(savesAfterFirst, r.store.saveCount)
    assertEquals(seqAfterFirst, UnifiedTimeAuthority.currentEventSeq())
    // 账本里没有多出一笔「什么都没变」的事务
    assertEquals(1, r.store.ledgers.getValue("f1").transactions.size)
  }

  @Test
  fun `总结落账与清明细都不动虚拟时钟`() {
    val r = rig()
    val gateway = r.gateway()
    gateway.markSummary(atRound = 1)
    gateway.consumeSceneChanges(atRound = 2)
    assertEquals(Rig.BASE, r.virtual.millis())
  }

  // ── 3. 回滚联动 ──

  @Test
  fun `按事务回滚把两套时钟一起退回`() {
    val r = rig()
    val gateway = r.gateway()
    val advance = gateway.advanceMinutes(30, atRound = 1)
    val txId = advance.tx!!.txId
    assertEquals(30 * TimeMath.MILLIS_PER_MINUTE, r.virtual.millis() - Rig.BASE)

    val rolled = gateway.rollback(txId, atRound = 2)
    assertTrue(rolled.applied)
    assertEquals(initialClock(), r.store.ledgers.getValue("f1").state)
    assertEquals(Rig.BASE, r.virtual.millis())
  }

  @Test
  fun `找不到事务时回滚不写`() {
    val r = rig()
    val result = r.gateway().rollback("tx_不存在")
    assertFalse(result.applied)
    assertEquals(0, r.store.saveCount)
    assertTrue(r.events.isEmpty())
  }

  // ── 4. 只动虚拟时钟的路径 ──

  @Test
  fun `时间回退只动虚拟时钟不动正式时间状态`() {
    val r = rig()
    val target = Rig.BASE - 2 * TimeMath.MILLIS_PER_HOUR
    val result = r.gateway().rewindVirtualTo(target, atRound = 1)

    assertTrue(result.applied)
    assertEquals(target, r.virtual.millis())
    assertEquals(initialClock(), r.store.ledgers.getValue("f1").state)
    assertEquals(0, r.store.saveCount)
    assertEquals(TimeWriteSource.VIRTUAL, r.events.single().source)
  }

  @Test
  fun `冻结与恢复是幂等的且不发多余事件`() {
    val r = rig()
    val gateway = r.gateway()
    assertTrue(gateway.pauseVirtual().applied)
    assertFalse(gateway.pauseVirtual().applied)
    assertTrue(r.virtual.isPaused)
    assertTrue(gateway.resumeVirtual().applied)
    assertFalse(gateway.resumeVirtual().applied)
    assertFalse(r.virtual.isPaused)
    assertEquals(2, r.events.size)
  }

  @Test
  fun `基准时间只写账本不拖虚拟时钟`() {
    val r = rig()
    val gateway = r.gateway()
    val result = gateway.setBaseTime("2026.7.1 9:00")
    assertTrue(result.applied)
    assertEquals(9 * 60, r.store.ledgers.getValue("f1").state.exactTime)
    assertEquals(Rig.BASE, r.virtual.millis())
    // 看不懂的输入什么都不写
    assertFalse(gateway.setBaseTime("不是时间").applied)
  }

  @Test
  fun `播种开局时刻写一份没有事务的账本`() {
    val store = FakeStore()
    val virtual = ClockAuthority(systemClock = { 0L }, initialTimeMillis = 0L)
    val gateway = UnifiedTimeAuthority("f9", store, virtual)
    assertTrue(gateway.seedBaseTime(ClockState(exactTime = 7 * 60)).applied)
    val ledger = store.ledgers.getValue("f9")
    assertEquals(7 * 60, ledger.state.exactTime)
    assertTrue(ledger.transactions.isEmpty())
    assertTrue(ledger.snapshots.isEmpty())
  }

  @Test
  fun `没有会话时不写账本`() {
    val r = rig()
    val result = r.gateway(friendId = null).advanceMinutes(30)
    assertFalse(result.applied)
    assertEquals(0, r.store.saveCount)
    // 但「只动虚拟时钟」的操作仍然可用(进后台冻结时可能还没有会话)
    assertTrue(r.gateway(friendId = null).pauseVirtual().applied)
  }

  // ── 5. 并发 ──

  @Test
  fun `两个入口并发写入不会互相覆盖`() {
    val r = rig()
    val threads = 2
    val perThread = 10
    val start = CountDownLatch(1)
    val workers = (0 until threads).map { index ->
      Thread {
        start.await()
        // 每个线程用各自的入口实例:账本必须以盘上为准,否则两边会基于同一份旧账本算
        val gateway = r.gateway()
        repeat(perThread) {
          if (index % 2 == 0) gateway.advanceMinutes(30, atRound = it)
          else gateway.command("/time advance 30", atRound = it)
        }
      }.apply { start() }
    }
    start.countDown()
    workers.forEach { it.join(TimeUnit.SECONDS.toMillis(20)) }

    val state = r.store.ledgers.getValue("f1").state
    assertEquals(8 * 60 + 22 + threads * perThread * 30, state.exactTime)
    assertEquals(
      (threads * perThread * 30).toLong() * TimeMath.MILLIS_PER_MINUTE,
      r.virtual.millis() - Rig.BASE,
    )
    // 20 次成功写 → 20 条事件,序号严格递增且不重复
    assertEquals(threads * perThread, r.events.size)
    assertEquals(threads * perThread, r.events.map { it.seq }.toSet().size)
  }

  // ── 6. 没有旁路 ──

  @Test
  fun `正式时间状态的落盘只出现在 ClockPersistence 实现里`() {
    val root = sourceRoot()
    val offenders = root.walkTopDown()
      .filter { it.isFile && it.name.endsWith(".kt") && it.name != "ClockPersistence.kt" }
      .filter { file ->
        val text = file.readText()
        WRITE_SINK.containsMatchIn(text)
      }
      .map { it.relativeTo(root).path }
      .toList()
    assertEquals("这些文件绕过了统一入口直接写账本:$offenders", emptyList<String>(), offenders)
  }

  /** 源码根目录(Gradle 单测的工作目录是模块目录 app/)。 */
  private fun sourceRoot(): File {
    val candidates = listOf(
      "src/main/java/com/reimei/intersect",
      "app/src/main/java/com/reimei/intersect",
      "../app/src/main/java/com/reimei/intersect",
    )
    return candidates.map(::File).firstOrNull { it.isDirectory }
      ?: throw AssertionError("找不到源码根目录,检查工作目录:${File("").absolutePath}")
  }

  // ── 附带:换算桥的边界 ──

  @Test
  fun `换算桥按同一历法来回走`() {
    val state = ClockState(exactTime = 8 * 60 + 22)
    val millis = ClockBridge.millisOf(state)
    assertEquals(state.exactTime, ClockBridge.minuteOfDayOf(millis))
    assertEquals(state.dateAnchor, ClockBridge.dateAnchorOf(millis))
    // 与 SceneCalendar 的人读文本同一历法:纪元日 = 2026.1.1
    assertEquals("2026.1.1 8:22", SceneCalendar.label(state))
    // 跨日差值是整分钟(只动日期锚点)
    val next = state.copy(dateAnchor = state.dateAnchor + 1)
    assertEquals(TimeMath.MILLIS_PER_DAY, ClockBridge.deltaMillis(state, next))
    assertEquals(TimeMath.MINUTES_PER_DAY.toLong(), ClockBridge.deltaMinutes(state, next))
    // 同一时刻再走一天的另一条常见路径:23:50 + 30 分钟(跨午夜)
    val late = ClockState(exactTime = 23 * 60 + 50)
    assertEquals(
      30L,
      ClockBridge.deltaMinutes(late, ClockState(exactTime = 20, dateAnchor = 1)),
    )
    // 纪元天序号与 SceneCalendar 同源
    assertEquals(SceneCalendar.daysFromCivil(2026, 1, 1), ClockBridge.EPOCH_DAY_INDEX)
    // 时段仍然是确定性映射
    assertEquals(Period.MORNING, state.period)
  }

  private companion object {
    /** 直接写账本的形式:`ClockStore.save(...)` / `ClockStore.remove(...)`。 */
    val WRITE_SINK = Regex("""ClockStore\s*\.\s*(save|remove)\s*\(""")
  }
}
