package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 思考过程落盘时的那一道「截断」([ChatStore.thinkingToStore])。
 *
 * 为什么要钉:所有会话都塞在同一个 SharedPreferences 字符串里,整份序列化在主线程上跑。
 * 思考过程比正文长一个量级,不截断的话一场长对话就能让这份 JSON 膨胀到几百 KB 以上,
 * 每发一条消息都要重新序列化写盘 —— 但也不能默默砍掉:用户至少要知道下面还有。
 *
 * 纯字符串逻辑,不碰 SharedPreferences,所以能在 JVM 单测里跑。
 */
class ChatStoreThinkingTest {

  @Test
  fun `空白思考内容不落盘`() {
    assertNull(ChatStore.thinkingToStore(null))
    assertNull(ChatStore.thinkingToStore(""))
    assertNull(ChatStore.thinkingToStore("  \n  "))
  }

  @Test
  fun `正常长度的思考内容原样保留`() {
    assertEquals("想一下再答", ChatStore.thinkingToStore("想一下再答"))
  }

  @Test
  fun `超长思考内容截断并留下说明`() {
    val stored = ChatStore.thinkingToStore("字".repeat(5_000))
    assertTrue("必须截断", stored!!.length < 5_000)
    assertTrue("要留一行说明,不能默默砍掉", stored.endsWith("已截断)"))
  }
}
