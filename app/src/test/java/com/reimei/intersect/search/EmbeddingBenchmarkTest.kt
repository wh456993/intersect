package com.reimei.intersect.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3 向量基准的纯计算验收:百分位(最近秩法)与「稳定收益」判定。
 *
 * 探测本身要真机(ONNX 会话 / NNAPI)在 androidTest 或开发者页里跑;这里钉的是
 * 「没有设备也能算错」的那两个函数 —— 判错了就会把默认提供者换掉。
 */
class EmbeddingBenchmarkTest {

  @Test
  fun `百分位取最近秩`() {
    val sorted = (1L..100L).toList()
    assertEquals(50.0, EmbeddingBenchmark.percentile(sorted, 0.50), 1e-9)
    assertEquals(95.0, EmbeddingBenchmark.percentile(sorted, 0.95), 1e-9)
    assertEquals(100.0, EmbeddingBenchmark.percentile(sorted, 1.0), 1e-9)
    assertEquals(1.0, EmbeddingBenchmark.percentile(sorted, 0.01), 1e-9)
  }

  @Test
  fun `百分位对空样本与小样本不出错`() {
    assertEquals(0.0, EmbeddingBenchmark.percentile(emptyList(), 0.95), 1e-9)
    assertEquals(7.0, EmbeddingBenchmark.percentile(listOf(7L), 0.95), 1e-9)
    assertEquals(2.0, EmbeddingBenchmark.percentile(listOf(1L, 2L), 0.95), 1e-9)
  }

  @Test
  fun `候选至少快四分之一才算稳定收益`() {
    assertEquals(0.25, EmbeddingBenchmark.STABLE_GAIN_RATIO, 1e-12)
    // 20ms → 15ms:正好 25%
    assertTrue(EmbeddingBenchmark.isStableGain(20.0, 15.0))
    // 20ms → 16ms:只快 20%,不算
    assertFalse(EmbeddingBenchmark.isStableGain(20.0, 16.0))
    // 更慢当然不算
    assertFalse(EmbeddingBenchmark.isStableGain(20.0, 30.0))
  }

  @Test
  fun `没有有效样本时不判定为收益`() {
    assertFalse(EmbeddingBenchmark.isStableGain(0.0, 10.0))
    assertFalse(EmbeddingBenchmark.isStableGain(20.0, 0.0))
  }
}
