package com.reimei.intersect.data

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 「文件默认路径」校验与落盘的单元测试。
 *
 * 这里钉的是**设置那一刻的校验**:用户随手写的路径大多是不合法的(相对路径、指向一个文件、
 * 父目录不可写),错误必须当场报出来,而不是等到点了导出、数据都打包好了才发现写不进去。
 *
 * 纯 JVM 单测:[OutputPath.resolve] / [OutputPath.write] 只碰 java.io.File,不读 Context、不读 Environment。
 * (目录浏览的 [OutputPath.parentOf] 依赖共享存储根,不在这个文件的覆盖范围内。)
 */
class OutputPathTest {

  private lateinit var sandbox: File

  @Before
  fun setUp() {
    sandbox = File.createTempFile("output-path", "").let { probe ->
      probe.delete()
      File(probe.parentFile, "output-path-${System.nanoTime()}")
        .also { it.mkdirs() }
    }
  }

  @After
  fun tearDown() {
    sandbox.deleteRecursively()
  }

  @Test
  fun `已存在的目录直接通过`() {
    val dir = File(sandbox, "backup").apply { mkdirs() }
    val resolved = OutputPath.resolve(dir.absolutePath).getOrThrow()
    assertEquals(dir.canonicalPath, resolved.absolutePath)
  }

  @Test
  fun `不存在的目录会被创建出来`() {
    val dir = File(sandbox, "not-yet/backup")
    assertFalse(dir.exists())
    val resolved = OutputPath.resolve(dir.absolutePath).getOrThrow()
    assertTrue(resolved.isDirectory)
  }

  @Test
  fun `前后空白会被剪掉`() {
    val dir = File(sandbox, "padded").apply { mkdirs() }
    val resolved = OutputPath.resolve("  ${dir.absolutePath}  ").getOrThrow()
    assertEquals(dir.canonicalPath, resolved.absolutePath)
  }

  @Test
  fun `相对路径被拒绝`() {
    val reason = OutputPath.resolve("Download/Intersect").exceptionOrNull()?.message
    assertEquals("要写完整的绝对路径,比如 /storage/emulated/0/Download", reason)
  }

  @Test
  fun `空路径被拒绝`() {
    assertEquals("路径不能为空", OutputPath.resolve("   ").exceptionOrNull()?.message)
  }

  @Test
  fun `路径里含 NUL 被拒绝`() {
    assertEquals(
      "路径里有不合法的字符",
      OutputPath.resolve("$sandbox/bad\u00001").exceptionOrNull()?.message
    )
  }

  @Test
  fun `指向一个已存在的文件时被拒绝`() {
    val file = File(sandbox, "note.json").apply { writeText("{}") }
    assertEquals(
      "这个路径是一个文件,不是文件夹",
      OutputPath.resolve(file.absolutePath).exceptionOrNull()?.message
    )
  }

  @Test
  fun `未设定时默认目录是共享存储根下的 Download intersect`() {
    val root = File(sandbox, "storage").apply { mkdirs() }
    assertEquals(
      File(File(root, "Download"), "intersect").absolutePath,
      OutputPath.defaultIn(root).absolutePath
    )
  }

  @Test
  fun `可写目录返回 true 且不存在的目录返回 false`() {
    val dir = File(sandbox, "writable").apply { mkdirs() }
    assertTrue(OutputPath.canWrite(dir))
    assertFalse(OutputPath.canWrite(File(sandbox, "missing")))
  }

  @Test
  fun `同名文件不会被覆盖而是插序号`() {
    val dir = File(sandbox, "dup").apply { mkdirs() }
    val first = OutputPath.write(dir, "Intersect-软件备份.json", "first")
    val second = OutputPath.write(dir, "Intersect-软件备份.json", "second")
    val third = OutputPath.write(dir, "Intersect-软件备份.json", "third")

    assertEquals("Intersect-软件备份.json", first.name)
    assertEquals("Intersect-软件备份-2.json", second.name)
    assertEquals("Intersect-软件备份-3.json", third.name)
    // 三份内容互不覆盖:旧备份必须还在
    assertEquals("first", first.readText())
    assertEquals("second", second.readText())
    assertEquals("third", third.readText())
  }

  @Test
  fun `没有扩展名的名字也能插序号`() {
    val dir = File(sandbox, "bare").apply { mkdirs() }
    assertEquals("log", OutputPath.write(dir, "log", "a").name)
    assertEquals("log-2", OutputPath.write(dir, "log", "b").name)
  }

  @Test
  fun `写文件时会顺手把目录建出来`() {
    val dir = File(sandbox, "deep/deeper")
    val written = OutputPath.write(dir, "a.json", "{}")
    assertNotNull(written)
    assertEquals("{}", written.readText())
  }
}
