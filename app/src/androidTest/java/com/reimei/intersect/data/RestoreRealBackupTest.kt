package com.reimei.intersect.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reimei.intersect.MainViewModel
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 用**用户真实的那份备份文件**复现「导入后看不到原来的聊天记录」。
 *
 * 与 [BackupServiceTest] 的差别:那边是自造数据的小样本,这边直接吃一份 3 会话 / 75 条消息的
 * 真实导出文件,断言恢复后 [ChatStore.load] 能一条不少地读回来 —— 用来分离「没写回本机」
 * 与「写回了但界面没刷新」这两种可能。
 *
 * 文件位置:`<cacheDir>/real_backup.json`(由测试准备命令拷入,不入库,避免把个人数据提交上去)。
 * 文件不存在时用例直接跳过,不会把设备数据搞乱([@After] 会原样还原各份 prefs)。
 */
@RunWith(AndroidJUnit4::class)
class RestoreRealBackupTest {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

  private val prefsNames =
    listOf("chat_store", "friends_store", "api_key_store", "immediate_memory", "me_profile")
  private val snapshot = mutableMapOf<String, Map<String, *>>()

  /** 真实备份:3 个会话,消息 50 + 9 + 16 = 75 条。 */
  private val expectedChats = 3
  private val expectedMessages = 75

  private val source: File get() = File(context.cacheDir, "real_backup.json")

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

  private fun requireSource(): File {
    org.junit.Assume.assumeTrue(
      "缺少 ${source.absolutePath},先拷入真实备份再跑",
      source.exists() && source.length() > 0L,
    )
    return source
  }

  private fun totalMessages(): Int = ChatStore.load(context)!!.sumOf { it.msgs.size }

  /** 清空聊天,模拟「全新安装后第一次导入」。 */
  private fun wipe() {
    ChatStore.save(context, emptyList())
    FriendsStore.save(context, emptyList())
    assertEquals(0, ChatStore.load(context)?.size ?: 0)
  }

  private fun report(result: RestoreResult): String =
    "mode=${result.mode} chatsAdded=${result.chatsAdded} chatsMerged=${result.chatsMerged} " +
      "messagesAdded=${result.messagesAdded} charactersAdded=${result.charactersAdded} " +
      "summary=${result.summary()}"

  @Test
  fun realBackupRestoresIntoEmptyStore_merge() {
    val file = requireSource()
    val document = BackupDocument.of(file)

    // 文件本身的数据量先自查一遍:确认问题不在备份内容
    val payload = BackupService.payload(document)
    assertNotNull("payload.chats 为空", payload.chats)
    assertEquals(expectedChats, payload.chats!!.size)
    assertEquals(expectedMessages, payload.chats!!.sumOf { it.msgs.size })

    wipe()
    val result = BackupService.restore(context, document, RestoreMode.Merge)

    val restored = ChatStore.load(context)
    assertNotNull("ChatStore.load 读回 null", restored)
    assertTrue("恢复后会话为空。${report(result)}", restored!!.isNotEmpty())
    assertEquals("会话数不对。${report(result)}", expectedChats, restored.size)
    assertEquals("消息数不对。${report(result)}", expectedMessages, totalMessages())
    // 会话必须挂到通讯录里真实存在的角色上,否则界面拿不到角色
    val friendIds = FriendsStore.load(context).map { it.id }.toSet()
    restored.forEach { chat ->
      assertTrue("会话 ${chat.friend.id} 不在通讯录 $friendIds", chat.friend.id in friendIds)
    }
  }

  @Test
  fun realBackupRestoresIntoEmptyStore_replace() {
    val file = requireSource()
    val document = BackupDocument.of(file)

    wipe()
    val result = BackupService.restore(context, document, RestoreMode.Replace)

    val restored = ChatStore.load(context)
    assertNotNull(restored)
    assertEquals("会话数不对。${report(result)}", expectedChats, restored!!.size)
    assertEquals("消息数不对。${report(result)}", expectedMessages, totalMessages())
  }

  /** 合并到已有旧数据的库:本机多出来的会话不能被丢掉,备份里的消息要被补齐。 */
  @Test
  fun realBackupMergeKeepsLocalSession() {
    val file = requireSource()
    val document = BackupDocument.of(file)

    wipe()
    val payload = BackupService.payload(document)
    // 本机会话必须挂在备份里**没有**的角色上,否则它本来就该和备份的同角色会话合并,
    // 断言「多出一条会话」就不成立了(这正是这个用例第一版写错的地方)。
    val backupIds = payload.characters.orEmpty().map { it.id }.toSet()
    val localUser = User("local_only_角色", "本机角色", 0)
    assumeTrue("本机角色 id 撞上了备份里的角色", localUser.id !in backupIds)
    val local = Chat(localUser, mutableListOf(Msg(User.Me, "本机独有消息")))
    FriendsStore.save(context, listOf(localUser))
    ChatStore.save(context, listOf(local))

    val result = BackupService.restore(context, document, RestoreMode.Merge)

    val restored = ChatStore.load(context)!!
    assertTrue("合并丢掉了本机会话。${report(result)}", restored.any { it.friend.id == localUser.id })
    assertEquals("合并丢掉了本机会话。${report(result)}", expectedChats + 1, restored.size)
    assertEquals(
      "备份消息没补齐。${report(result)}",
      expectedMessages + 1,
      totalMessages(),
    )
  }

  /**
   * 恢复之后**界面数据源**里也要有这些会话。
   *
   * 前两个用例只证明数据落到了 SharedPreferences;如果 [MainViewModel.reloadFromStores] 没把
   * 它读进 `chats` 这个 SnapshotStateList,界面就仍然是空的 —— 这才是「导入后看不到记录」。
   */
  @Test
  fun reloadAfterRestoreFillsViewModelChats() {
    val file = requireSource()
    val document = BackupDocument.of(file)

    wipe()
    BackupService.restore(context, document, RestoreMode.Replace)

    val vm = MainViewModel()
    vm.reloadFromStores(context)

    assertEquals("刷新后 ViewModel.chats 为空", expectedChats, vm.chats.size)
    assertEquals("刷新后 ViewModel 的消息数不对", expectedMessages, vm.chats.sumOf { it.msgs.size })
    // 会话里的 friend 必须被换成通讯录里的那份对象,否则界面读不到角色名/头像
    vm.chats.forEach { chat ->
      assertTrue(
        "会话 ${chat.friend.id} 没绑定到通讯录对象",
        vm.contacts.any { it === chat.friend },
      )
    }
  }
}
