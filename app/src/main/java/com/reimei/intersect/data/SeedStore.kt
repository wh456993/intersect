package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.data.memory.MemoryRepository
import com.reimei.intersect.data.time.PrefsClockPersistence
import com.reimei.intersect.data.world.SpaceStore
import com.reimei.intersect.data.world.WorldStore

/**
 * 老数据的一次性迁移,**不再播种任何角色**。
 *
 * 版本历史:
 * - 2:去掉老版本源码里硬编码的两个示例角色(「高老师」「丢物线」),会话改为落盘;
 * - 3~6:内置助手 intersect 的欢迎语 / 名字 / 默认扮演模式归一到当时的品牌与设定;
 * - 7:**删掉内置的默认角色卡 intersect**。应用不再自带角色,通讯录一开始是空的,
 *   所有角色都由用户自己创建;老设备上那张卡连同它的会话、记忆、时钟账本、物品目录
 *   一并清掉(与用户手动删好友同一套清理口径)。
 *
 * 迁移只跑一次:版本号写在 `seed_store` 里,之后用户自己建的角色不会再被这里碰。
 */
object SeedStore {
  private const val PREFS = "seed_store"
  private const val KEY_VERSION = "version"

  /** 数据版本;7 = 删除内置默认角色 intersect,见类注释。 */
  private const val CURRENT_VERSION = 7

  /** 老版本源码里硬编码的两个示例角色。 */
  private val LEGACY_FRIEND_IDS = listOf("gaolaoshi", "diuwuxian")

  /** 曾经内置、现在已删除的默认角色 id(老设备上升级时要把这张卡清掉)。 */
  internal const val REMOVED_BUILT_IN_ID = "dawn_assistant"

  fun migrate(context: Context) {
    val appContext = context.applicationContext
    val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (prefs.getInt(KEY_VERSION, 0) >= CURRENT_VERSION) return

    val removed = LEGACY_FRIEND_IDS + REMOVED_BUILT_IN_ID
    val contacts = FriendsStore.load(appContext).filterNot { it.id in removed }
    val chats = (ChatStore.load(appContext) ?: emptyList())
      .filterNot { it.friend.id in removed }

    FriendsStore.save(appContext, contacts)
    ChatStore.save(appContext, chats)
    // 角色卡没了,跟着它走的数据也不该留在盘上:记忆 / 时钟账本 / 物品目录 / 头像文件
    removed.forEach { purgeCharacter(appContext, it) }

    prefs.edit().putInt(KEY_VERSION, CURRENT_VERSION).apply()
  }

  /**
   * 清掉一个不再存在的角色留下的关联数据。
   *
   * 与 [MainViewModel.deleteFriend] 同一套口径 —— 只是这里没有内存里的会话列表可操作,
   * 所以只做落盘数据的清理。
   */
  private fun purgeCharacter(context: Context, friendId: String) {
    MemoryStore.remove(context, friendId)
    // 新库(memory.db)里的微总结 / 大总结 / 滚动状态:走仓库自己的后台作用域清
    MemoryRepository.clearAsync(context, friendId)
    // 账本走统一落盘口(ClockStore 只该被 PrefsClockPersistence 碰)
    PrefsClockPersistence(context).remove(friendId)
    ItemStore.remove(context, friendId)
    // 空间拓扑与世界状态同样是按角色存的:角色没了就不该留孤儿 key
    SpaceStore.remove(context, friendId)
    WorldStore.remove(context, friendId)
    FriendsStore.avatarFile(context, friendId).delete()
  }
}
