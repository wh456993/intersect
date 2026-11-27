package com.reimei.intersect.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull

import org.junit.Test

/**
 * 「深度思考」开关落进请求体时的写法([DevParamSpec.patchFor] / [applyTo])。
 *
 * 钉住三件容易被改回去的事:
 * 1. **关着也要写值**,不是把参数删掉 —— 不写的话思考型号会按自己的默认强制思考,
 *    开关就等于关不掉(这正是 DeepSeek V4 Pro 以前「强制深度思考」的成因);
 * 2. **不再靠换模型**:表里没有 onModel / offModel 时,请求体里的 model 一个字都不动,
 *    所以 Flash 也能思考、Pro 也能不思考;
 * 3. 没有内置开关的服务商拿到的是空补丁,一个字都不写。
 *
 * 不碰具体服务商表:那张表里的参数值是 `JSONObject`,而 android.jar 在 JVM 单测里是空实现。
 * 表本身的写法在 [ApiModels] 里,三行,改的时候对照注释看。
 */
class ThinkingParamsTest {

  /** DeepSeek / MiMo 的写法:参数名 + 开与关两个值(值用布尔代替 JSON 对象,只为能在这里断言)。 */
  private val nested = DevParamSpec("thinking", true, false)

  /** 千问的写法:布尔开关。 */
  private val bool = DevParamSpec("enable_thinking", true, false)

  /** 没有内置开关的服务商(如 DeepSeek 的联网搜索)。 */
  private val none = DevParamSpec()

  @Test
  fun `开着写 on 关着写 off 都不是删参数`() {
    assertEquals("thinking", nested.patchFor(true).key)
    assertEquals("thinking", nested.patchFor(false).key)
    // 关:必须是一个值(false / JSON 里的 disabled),不能让调用方走「删参数」那条路
    assertEquals(false, nested.patchFor(false).value)
    assertEquals(true, nested.patchFor(true).value)

    assertEquals("enable_thinking", bool.patchFor(true).key)
    assertEquals(false, bool.patchFor(false).value)
  }

  @Test
  fun `没给模型就不换模型`() {
    assertNull(nested.patchFor(true).model)
    assertNull(nested.patchFor(false).model)
    assertNull(bool.patchFor(false).model)
  }

  @Test
  fun `靠换模型的服务商两个方向各换各的`() {
    val byModel = DevParamSpec(onModel = "deepseek-v4-pro", offModel = "deepseek-flash")
    assertEquals("deepseek-v4-pro", byModel.patchFor(true).model)
    assertEquals("deepseek-flash", byModel.patchFor(false).model)
    assertNull("这条写法不写参数", byModel.patchFor(true).key)
  }

  @Test
  fun `没有内置开关时是空补丁`() {
    assertFalse(none.supported)
    assertNull(none.patchFor(true).key)
    assertNull(none.patchFor(true).model)
    assertNull(none.patchFor(true).value)
  }

}
