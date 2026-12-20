package com.reimei.intersect.data

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 控制台日志落盘([DevLogFiles])的文件名与写入约定。
 *
 * 两条硬要求:
 * - **不覆盖**:同一秒里连点两次保存,第二次换一个带序号的名字,第一份内容原样还在;
 * - **不半截**:先把内容写进同目录的临时文件并 fsync,再整体改名成正式文件 ——
 *   所以目录里不会留下写了一半的「日志」,也不会留下临时文件。
 *
 * 这里只测纯文件操作([DevLogFiles.writeNew] / [numbered] / [baseName]),
 * 挑目录那段依赖 Context 与共享存储,不在 JVM 单测范围内。
 */
class DevLogFilesTest {

  private lateinit var sandbox: File

  @Before
  fun setUp() {
    sandbox = File.createTempFile("devlog", "").let { probe ->
      probe.delete()
      File(probe.parentFile, "devlog-${System.nanoTime()}").also { it.mkdirs() }
    }
  }

  @After
  fun tearDown() {
    sandbox.deleteRecursively()
  }

  @Test
  fun `同名文件补序号而序号插在扩展名前面`() {
    assertEquals("intersect日志-20260101_000000-2.log", DevLogFiles.numbered("intersect日志-20260101_000000.log", 2))
    assertEquals("notes-3.txt", DevLogFiles.numbered("notes.txt", 3))
    assertEquals("noext-4", DevLogFiles.numbered("noext", 4))
  }

  @Test
  fun `同一秒里保存两次不会覆盖已有文件`() {
    val first = DevLogFiles.writeNew(sandbox, "第一次\n", base = "same.log")
    val second = DevLogFiles.writeNew(sandbox, "第二次\n", base = "same.log")
    assertEquals("same.log", first.name)
    assertEquals("same-2.log", second.name)
    assertEquals("第一次\n", first.readText())
    assertEquals("第二次\n", second.readText())
  }

  @Test
  fun `写完以后目录里只有正式文件没有临时文件`() {
    DevLogFiles.writeNew(sandbox, "一行\n", base = "only.log")
    DevLogFiles.writeNew(sandbox, "另一行\n", base = "only.log")
    val names = sandbox.listFiles()!!.map { it.name }.sorted()
    assertEquals(listOf("only-2.log", "only.log"), names)
    assertFalse(names.any { it.endsWith(".tmp") })
  }

  @Test
  fun `内容按 UTF-8 原样落盘且非空`() {
    val file = DevLogFiles.writeNew(sandbox, "10:00:00  控制台就绪\n10:00:01  成功\n", base = "utf8.log")
    assertTrue(file.length() > 0)
    assertEquals("10:00:00  控制台就绪\n10:00:01  成功\n", file.readText(Charsets.UTF_8))
  }

  @Test
  fun `文件名是目录名加时间戳`() {
    val name = DevLogFiles.baseName(0L)
    assertTrue("名字要带目录名: $name", name.startsWith("${DevLogFiles.DIR_NAME}-"))
    assertTrue("名字要以 .log 结尾: $name", name.endsWith(".log"))
    assertTrue(
      "时间戳格式不对: $name",
      Regex("^${Regex.escape(DevLogFiles.DIR_NAME)}-\\d{8}_\\d{6}\\.log$").matches(name),
    )
    // 差一秒就该换一个名字(否则只能靠序号区分,看不出是哪一次保存的)
    assertFalse(name == DevLogFiles.baseName(1_000L))
  }
}
