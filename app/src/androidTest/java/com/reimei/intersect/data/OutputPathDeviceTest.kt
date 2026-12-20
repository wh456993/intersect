package com.reimei.intersect.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 「文件默认路径」在真机上的落点测试。
 *
 * 纯 JVM 单测([OutputPathTest])只能验证路径字符串的校验规则,验证不了「真的能写进 Download/intersect」——
 * 那要看设备上的「所有文件访问权限」是否生效。这里实打实地写一份文件再删掉,
 * 确认未设定时导出的去处是 `/storage/emulated/0/Download/intersect`,而不是降级到应用私有目录。
 *
 * 用例前后都会把用户的设定还原,跑测试不会改掉设备上已经选好的目录。
 */
@RunWith(AndroidJUnit4::class)
class OutputPathDeviceTest {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
  private var original: String? = null

  @Before
  fun setUp() {
    original = context.getSharedPreferences("output_path", Context.MODE_PRIVATE)
      .getString("dir", null)
  }

  @After
  fun tearDown() {
    if (original.isNullOrEmpty()) {
      OutputPathSetting.clear(context)
    } else {
      OutputPathSetting.set(context, original!!)
    }
  }

  // 未设定时的默认目录:Download/intersect(P0 改口径)
  private fun defaultDir(): File = File(File(OutputPath.root(), "Download"), "intersect")

  // DEX 不允许方法名带空格(version 040 以下),所以 instrumented 用例用驼峰命名,不用反引号
  @Test
  fun defaultIsDownloadAndWritable() {
    OutputPathSetting.clear(context)
    val dir = OutputPathSetting.current(context)
    assertNotNull("未设定时也要有一个默认目录,不能退回选择器", dir)
    assertEquals(defaultDir().absolutePath, dir!!.absolutePath)
    assertTrue("默认目录必须可写", dir.canWrite())

    // canWrite 在 scoped storage 下可能骗人:真写一份才算数
    val written = OutputPath.write(dir, "intersect-path-check.txt", "ok")
    try {
      assertEquals("ok", written.readText())
    } finally {
      written.delete()
    }
  }

  @Test
  fun configuredDirWinsOverDownload() {
    val custom = File(File(OutputPath.root(), "Download"), "intersect-path-test").apply { mkdirs() }
    try {
      assertNull(OutputPathSetting.set(context, custom.absolutePath))
      assertEquals(custom.canonicalPath, OutputPathSetting.current(context)?.absolutePath)
    } finally {
      custom.deleteRecursively()
    }
  }

  @Test
  fun clearFallsBackToDownload() {
    val custom = File(File(OutputPath.root(), "Download"), "intersect-path-clear").apply { mkdirs() }
    try {
      assertNull(OutputPathSetting.set(context, custom.absolutePath))
      OutputPathSetting.clear(context)
      assertEquals(
        defaultDir().absolutePath,
        OutputPathSetting.current(context)?.absolutePath
      )
    } finally {
      custom.deleteRecursively()
    }
  }
}
