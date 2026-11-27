package com.reimei.intersect.data.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 前置模型请求判定及旧模式名迁移的 JVM 纯函数测试。 */
class PreModelTriggerTest {

  @Test
  fun `关闭模式有无 KEY 都不发请求`() {
    listOf(false, true).forEach { hasKey ->
      listOf(null, 99).forEach { last ->
        assertFalse(
          PreModelTrigger.shouldRun(
            mode = PreModelMode.Off,
            intervalRounds = 20,
            atRound = 100,
            lastRound = last,
            hasApiKey = hasKey,
          )
        )
      }
    }
  }

  @Test
  fun `启用模式没有可用 KEY 时不发请求`() {
    listOf(PreModelMode.EveryRound, PreModelMode.Smart).forEach { mode ->
      assertFalse(
        "模式 $mode 在没有 KEY 时仍然发了请求",
        PreModelTrigger.shouldRun(mode, 20, 100, null, false)
      )
      assertFalse(PreModelTrigger.shouldRun(mode, 20, 100, 99, false))
    }
  }

  @Test
  fun `每轮模式有 KEY 时不受间隔与历史轮数影响`() {
    listOf(null, 99, 100, 120).forEach { last ->
      listOf(0, 7, 20, 1000).forEach { interval ->
        assertTrue(PreModelTrigger.shouldRun(PreModelMode.EveryRound, interval, 100, last, true))
      }
    }
  }

  @Test
  fun `兼容的 Smart 枚举有 KEY 时也每轮触发`() {
    // 旧实现会在刚触发过、尚未达到间隔时返回 false。
    listOf(null, 99, 100, 120).forEach { last ->
      listOf(0, 7, 20, 1000).forEach { interval ->
        assertTrue(PreModelTrigger.shouldRun(PreModelMode.Smart, interval, 100, last, true))
      }
    }
  }

  @Test
  fun `旧 smart 存储值迁移为每轮模式`() {
    listOf("smart", " SMART ").forEach { stored ->
      val mode = PreModelMode.fromName(stored)
      assertEquals(PreModelMode.EveryRound, mode)
      assertTrue(PreModelTrigger.shouldRun(mode, 20, 100, 99, true))
      assertFalse(PreModelTrigger.shouldRun(mode, 20, 100, 99, false))
    }
  }

  @Test
  fun `当前模式名落盘往返且旧写法可读取`() {
    listOf(PreModelMode.Off, PreModelMode.EveryRound).forEach { mode ->
      assertEquals(mode, PreModelMode.fromName(PreModelMode.nameOf(mode)))
    }
    assertEquals(PreModelMode.EveryRound, PreModelMode.fromName("everyRound"))
    assertEquals(PreModelMode.EveryRound, PreModelMode.fromName(" EVERY_ROUND "))
    // 旧枚举的序列化结果读取后也必须迁移,不能要求 Smart 自身往返。
    assertEquals(PreModelMode.EveryRound, PreModelMode.fromName(PreModelMode.nameOf(PreModelMode.Smart)))
  }

  @Test
  fun `缺失或未知模式名安全回落关闭`() {
    listOf(null, "", " ", "whatever").forEach { stored ->
      assertEquals(PreModelMode.Off, PreModelMode.fromName(stored))
    }
  }

  @Test
  fun `间隔档位夹到最近的合法值`() {
    assertEquals(10, PreModelConfig.clampInterval(0))
    assertEquals(10, PreModelConfig.clampInterval(7))
    assertEquals(20, PreModelConfig.clampInterval(20))
    assertEquals(30, PreModelConfig.clampInterval(28))
    assertEquals(50, PreModelConfig.clampInterval(1_000))
    listOf(-5, 0, 1, 7, 15, 20, 45, 999).forEach { raw ->
      assertTrue(PreModelConfig.clampInterval(raw) in PreModelConfig.INTERVAL_CHOICES)
    }
  }

  @Test
  fun `关闭档的文案与用量页的关闭按钮不是同一个 key`() {
    assertEquals("关闭(默认)", PreModelMode.Off.label)
  }
}
