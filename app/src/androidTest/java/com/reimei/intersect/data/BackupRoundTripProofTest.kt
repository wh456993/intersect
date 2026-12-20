package com.reimei.intersect.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 临时诊断用例:把设备上真实的一份「软件备份」整包恢复进空仓,看会话与消息到底有没有写回来。
 *
 * 目的是定位「全备份导出后再导入,界面看不到聊天记录」——先要分清是数据层没写,
 * 还是写进去了但界面没重绘。跑完即删。
 */
@RunWith(AndroidJUnit4::class)
class BackupRoundTripProofTest {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

  private val prefsNames =
    listOf("chat_store", "friends_store", "api_key_store", "immediate_memory", "me_profile", "uid_store")
  private val snapshot = mutableMapOf<String, Map<String, *>>()

  @Before
  fun snapshotStores() {
    prefsNames.forEach { name ->
      snapshot[name] = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
    }
  }

  @After
  fun restoreStores() {
    prefsNames.forEach { name ->
      val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
      val edit = prefs.edit()
      prefs.all.keys.forEach { edit.remove(it) }
      snapshot[name]?.forEach { (key, value) ->
        when (value) {
          is String -> edit.putString(key, value)
          is Int -> edit.putInt(key, value)
          is Long -> edit.putLong(key, value)
          is Boolean -> edit.putBoolean(key, value)
          is Float -> edit.putFloat(key, value)
          else -> Unit
        }
      }
      edit.commit()
    }
  }

  private fun realDocument(): BackupDocument {
    val file = File(context.cacheDir, "proof.json")
    assertTrue("诊断用的备份文件不存在: ${file.absolutePath}", file.exists())
    val text = file.readText(Charsets.UTF_8)
    return BackupDocument("proof.json", file.length()) { text }
  }

  private fun wipe() {
    ChatStore.save(context, emptyList())
    FriendsStore.save(context, emptyList())
    ApiKeyStore.save(context, emptyList())
    MemoryStore.replaceAll(context, emptyList())
  }

  private fun describe(): String {
    val chats = ChatStore.load(context)
    val raw = context.getSharedPreferences("chat_store", Context.MODE_PRIVATE).getString("chats", null)
    return buildString {
      append("chats=")
      append(chats?.size)
      append(" msgs=")
      append(chats?.sumOf { it.msgs.size })
      append(" 明细=")
      append(chats?.joinToString { "${it.friend.name}:${it.msgs.size}" })
      append(" rawLen=")
      append(raw?.length)
    }
  }

  @Test
  fun replaceIntoEmptyStore() {
    wipe()
    val result = BackupService.restore(context, realDocument(), RestoreMode.Replace)
    println("PROOF replace summary=" + result.summary())
    println("PROOF replace " + describe())
    val chats = ChatStore.load(context)
    assertTrue("覆盖恢复后会话数与备份(counts.chats=3)不符: " + describe(), chats?.size == 3)
    assertTrue("覆盖恢复后消息数与备份(counts.messages=75)不符: " + describe(),
      chats?.sumOf { it.msgs.size } == 75)
  }

  @Test
  fun mergeIntoEmptyStore() {
    wipe()
    val result = BackupService.restore(context, realDocument(), RestoreMode.Merge)
    println("PROOF merge summary=" + result.summary())
    println("PROOF merge " + describe())
    val chats = ChatStore.load(context)
    assertTrue("合并恢复后会话数与备份不符: " + describe(), chats?.size == 3)
    assertTrue("合并恢复后消息数与备份不符: " + describe(),
      chats?.sumOf { it.msgs.size } == 75)
  }

  /** 第二次导入同一份文件不应翻倍,也不应把本机已有的记录弄丢。 */
  @Test
  fun mergeTwiceIsIdempotent() {
    wipe()
    BackupService.restore(context, realDocument(), RestoreMode.Merge)
    BackupService.restore(context, realDocument(), RestoreMode.Merge)
    println("PROOF merge2 " + describe())
    val chats = ChatStore.load(context)
    assertTrue("重复合并后被改动: " + describe(), chats?.sumOf { it.msgs.size } == 75)
  }

  /** 覆盖恢复后再读一次:检查 prefs 里存下来的字符串是不是合法 JSON(解析失败会被静默当成空)。 */
  @Test
  fun storedRawJsonIsParsable() {
    wipe()
    BackupService.restore(context, realDocument(), RestoreMode.Replace)
    val raw = context.getSharedPreferences("chat_store", Context.MODE_PRIVATE).getString("chats", null)
    assertTrue("chat_store 里没有 chats 值", raw != null)
    val array = org.json.JSONArray(raw)
    assertTrue("落盘 JSON 顶层不是 3 条: " + array.length(), array.length() == 3)
    var msgs = 0
    for (i in 0 until array.length()) {
      msgs += array.optJSONObject(i)?.optJSONArray("msgs")?.length() ?: 0
    }
    assertTrue("落盘 JSON 里的消息数是 $msgs,不是 75", msgs == 75)
  }
}
