package com.reimei.intersect.data.gsp.storage

import com.reimei.intersect.data.gsp.model.MapId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 存储层:文件名转义、原子写、目录遍历防护。
 *
 * 这些看着像细节,但一处写错就是「用户地图存到了应用目录之外」或者「断电后地图文件半截」
 * ——都是上线后极难补救的问题,所以每一条规则都单独钉住。
 */
class GspStorageTest {

  private lateinit var root: File

  @Before
  fun setUp() {
    root = Files.createTempDirectory("gsp-storage").toFile()
  }

  @After
  fun tearDown() {
    root.deleteRecursively()
  }

  // —— 文件名转义 ——

  @Test
  fun `普通 id 原样做文件名`() {
    assertEquals("game_world-001.json", FileMapStorage.fileNameOf(MapId("game_world-001")))
  }

  @Test
  fun `危险字符被转义且能反解回原 id`() {
    listOf("中文/地图", "../etc/passwd", "a b", "a.b", "emoji🙂", "x#y").forEach { id ->
      val fileName = FileMapStorage.fileNameOf(MapId(id))
      assertFalse("文件名里不能有路径分隔符:$fileName", fileName.contains('/'))
      assertFalse("文件名里不能有反斜杠:$fileName", fileName.contains('\\'))
      assertTrue("文件名必须以 .json 结尾:$fileName", fileName.endsWith(".json"))
      assertEquals(MapId(id), FileMapStorage.mapIdOfFileName(fileName))
    }
  }

  @Test
  fun `目录穿越的 id 仍然落在根目录里`() {
    val storage = FileMapStorage(root)
    val file = storage.fileFor(MapId("../../etc/passwd"))
    assertEquals(root, file.parentFile)
  }

  @Test
  fun `不认识的文件名被忽略`() {
    assertNull(FileMapStorage.mapIdOfFileName("notes.txt"))
    assertNull(FileMapStorage.mapIdOfFileName(".json"))
    assertNull(FileMapStorage.mapIdOfFileName("bad#ZZZZ.json"))
  }

  // —— 读写 ——

  @Test
  fun `往返读写`() {
    val storage = FileMapStorage(root)
    assertEquals(emptyList<MapId>(), storage.listMapIds())
    assertNull(storage.read(MapId("m1")))
    assertFalse(storage.exists(MapId("m1")))

    storage.write(MapId("m1"), "{\"a\":1}")
    assertTrue(storage.exists(MapId("m1")))
    assertEquals("{\"a\":1}", storage.read(MapId("m1")))
    assertEquals(listOf(MapId("m1")), storage.listMapIds())
  }

  @Test
  fun `写入会覆盖旧内容并且不留临时文件`() {
    val storage = FileMapStorage(root)
    storage.write(MapId("m1"), "old")
    storage.write(MapId("m1"), "new")
    assertEquals("new", storage.read(MapId("m1")))
    val leftovers = root.listFiles()!!.filter { it.name.endsWith(".tmp") }
    assertEquals("临时文件必须清理干净:${leftovers.map { it.name }}", 0, leftovers.size)
  }

  @Test
  fun `删除返回是否命中`() {
    val storage = FileMapStorage(root)
    storage.write(MapId("m1"), "x")
    assertTrue(storage.delete(MapId("m1")))
    assertFalse("重复删除返回 false", storage.delete(MapId("m1")))
  }

  @Test
  fun `目录不存在时列表是空的`() {
    val storage = FileMapStorage(File(root, "nope"))
    assertEquals(emptyList<MapId>(), storage.listMapIds())
  }

  @Test
  fun `目录里的非 json 与临时文件不出现在列表里`() {
    val storage = FileMapStorage(root)
    storage.write(MapId("m1"), "{}")
    File(root, "notes.txt").writeText("hi")
    File(root, "m2.json.tmp").writeText("half")
    assertEquals(listOf(MapId("m1")), storage.listMapIds())
  }

  @Test
  fun `多份地图互不影响`() {
    val storage = FileMapStorage(root)
    storage.write(MapId("a"), "A")
    storage.write(MapId("b"), "B")
    storage.delete(MapId("a"))
    assertEquals("B", storage.read(MapId("b")))
    assertEquals(listOf(MapId("b")), storage.listMapIds())
  }

  // —— 内存实现语义对齐 ——

  @Test
  fun `内存实现与文件实现语义一致`() {
    val memory = InMemoryMapStorage()
    assertNull(memory.read(MapId("m1")))
    assertFalse(memory.exists(MapId("m1")))
    memory.write(MapId("m1"), "x")
    assertEquals("x", memory.read(MapId("m1")))
    assertEquals(listOf(MapId("m1")), memory.listMapIds())
    assertTrue(memory.delete(MapId("m1")))
    assertFalse(memory.delete(MapId("m1")))
    assertEquals(emptyMap<String, String>(), memory.snapshot())
  }
}
