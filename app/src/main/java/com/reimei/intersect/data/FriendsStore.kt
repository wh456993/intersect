package com.reimei.intersect.data

import android.content.Context
import com.reimei.intersect.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 好友列表的本地持久化。
 *
 * 好友头像是裁切后写到 filesDir/friends/<id>.jpg 的独立文件,
 * 这里只记录路径,读的时候再解码。
 */
object FriendsStore {
  private const val PREFS = "friends_store"
  private const val KEY_LIST = "friends"
  private const val AVATAR_DIR = "friends"

  fun avatarFile(context: Context, friendId: String): File =
    File(File(context.filesDir, AVATAR_DIR).apply { mkdirs() }, "$friendId.jpg")

  fun newFriendId(): String = "friend_${System.currentTimeMillis()}"

  /** 读取好友列表;从未保存过时返回空列表 —— 应用不自带任何默认角色卡,第一张由用户自己建。 */
  fun load(context: Context): List<User> {
    val raw = prefsOf(context).getString(KEY_LIST, null) ?: return emptyList()
    return try {
      val array = JSONArray(raw)
      (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.let { userFromJson(it) }
      }
    } catch (e: Exception) {
      emptyList()
    }
  }

  fun save(context: Context, friends: List<User>) {
    val array = JSONArray()
    friends.forEach { friend -> array.put(userToJson(friend)) }
    prefsOf(context).edit().putString(KEY_LIST, array.toString()).apply()
  }

  private fun prefsOf(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** 用户的 JSON 表示;好友列表使用这套字段。 */
internal fun userToJson(user: User): JSONObject = JSONObject().apply {
  put("id", user.id)
  put("name", user.name)
  user.avatarPath?.let { put("avatarPath", it) }
  user.signature?.let { put("signature", it) }
  // 角色设定:没设置就不写,老数据里本来也没有这两个字段
  user.role?.let { put("role", it) }
  user.personality?.let { put("personality", it) }
  put("roleplayMode", user.roleplayMode.name)
  // 世界侧设定(角色代入专属):只本地保存,不进请求体。没填就不写,老数据里也没有
  user.worldview?.takeIf { !it.isEmpty }?.let { worldview ->
    put("worldview", JSONObject().apply {
      worldview.laws?.takeIf { it.isNotBlank() }?.let { put("laws", it) }
      worldview.factions?.takeIf { it.isNotBlank() }?.let { put("factions", it) }
      worldview.economy?.takeIf { it.isNotBlank() }?.let { put("economy", it) }
      worldview.history?.takeIf { it.isNotBlank() }?.let { put("history", it) }
    })
  }
  user.background?.takeIf { it.isNotBlank() }?.let { put("background", it) }
  // 唯一 ID 跟着角色一起存:备份([BackupFormat])复用这一段,所以恢复 / 换机都不会换号
  user.uid?.let { put("uid", it) }
}

/** 从 JSON 还原用户;缺少 id 时返回 null。 */
internal fun userFromJson(obj: JSONObject): User? {
  val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: return null
  // 没有内置角色了:头像只有用户自己裁的那张([User.avatarPath]),没有就落到占位图;
  // 角色设定与模式全部以落盘值为准
  return User(
    id = id,
    name = obj.optString("name").takeIf { it.isNotEmpty() } ?: "未命名",
    avatar = R.drawable.ui_avatar_blank,
    avatarPath = obj.optString("avatarPath").takeIf { it.isNotEmpty() },
    signature = obj.optString("signature").takeIf { it.isNotEmpty() },
    role = obj.optString("role").takeIf { it.isNotEmpty() },
    personality = obj.optString("personality").takeIf { it.isNotEmpty() },
    roleplayMode = RoleplayMode.fromName(obj.optString("roleplayMode")),
    // 老数据还没有这一项:留 null,由 MainViewModel 读入时补号
    uid = if (obj.has("uid")) {
      obj.optLong("uid", 0L).takeIf { it >= UidStore.FIRST_FREE_UID }
    } else {
      null
    },
    // 世界侧设定:老数据 / 本体代入都没有,读不到就是 null
    worldview = obj.optJSONObject("worldview")?.let { json ->
      Worldview(
        laws = json.optString("laws").takeIf { it.isNotEmpty() },
        factions = json.optString("factions").takeIf { it.isNotEmpty() },
        economy = json.optString("economy").takeIf { it.isNotEmpty() },
        history = json.optString("history").takeIf { it.isNotEmpty() },
      )
    }?.takeIf { !it.isEmpty },
    background = obj.optString("background").takeIf { it.isNotEmpty() },
  )
}
