package com.reimei.intersect.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * 会话(含聊天记录)的本地持久化。
 *
 * 以前会话只存在内存里,进程一重启就回到源码里硬编码的示例数据;
 * 现在发消息、删除都会立刻写盘,重启后保持原样。
 */
object ChatStore {
  private const val PREFS = "chat_store"
  private const val KEY_LIST = "chats"

  /**
   * 一条消息里落盘的思考过程最多留多少字。
   *
   * 所有会话都塞在**同一个** SharedPreferences 字符串里,整份序列化与解析都发生在调用线程
   * (写消息时是主线程)。思考过程通常比正文长一个量级,不设上限的话,一场长对话就能把这份
   * JSON 推到几百 KB~几 MB,每次发消息都要重新序列化写盘、每次启动都整份解析。
   *
   * 超出部分截掉并留一行说明 —— 界面上本来就是折起来后点开才看的,远远够看。
   */
  private const val MAX_THINKING_CHARS = 2000

  /** 超长思考过程的截断标记:让用户知道下面还有(而不是以为模型就说这么多)。 */
  private const val THINKING_CUT = "\n...(思考过程过长,已截断)"

  /** 落盘用的思考内容:空白返 null,过长按 [MAX_THINKING_CHARS] 截断。 */
  internal fun thinkingToStore(thinking: String?): String? {
    val text = thinking?.takeIf { it.isNotBlank() } ?: return null
    if (text.length <= MAX_THINKING_CHARS) return text
    // 截断点不能把 emoji 这类代理对从中间切开:切出来的一半在界面上是个替换字符
    val cut = if (Character.isHighSurrogate(text[MAX_THINKING_CHARS - 1])) {
      MAX_THINKING_CHARS - 1
    } else {
      MAX_THINKING_CHARS
    }
    return text.take(cut) + THINKING_CUT
  }

  /** 读取会话列表;从没保存过时返回 null(首次启动就是没有会话,不播种任何东西)。 */
  fun load(context: Context): List<Chat>? {
    val raw = prefsOf(context).getString(KEY_LIST, null) ?: return null
    return try {
      val array = JSONArray(raw)
      (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.let { chatFromJson(it) }
      }
    } catch (e: Exception) {
      // 记录坏了就当空列表:不能让坏的存盘把任何角色变回来,否则删除就不算永久
      emptyList()
    }
  }

  fun save(context: Context, chats: List<Chat>) {
    val array = JSONArray()
    chats.forEach { chat -> array.put(chatToJson(chat)) }
    prefsOf(context).edit().putString(KEY_LIST, array.toString()).apply()
  }

  private fun prefsOf(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * 会话的 JSON 表示;好友信息与好友列表共用一套字段,见 [userToJson]。
 *
 * 备份([BackupFormat])也复用这一套字段,保证备份里的结构与本地存盘一致。
 */
internal fun chatToJson(chat: Chat): JSONObject = JSONObject().apply {
  put("friend", userToJson(chat.friend))
  // 没关联时存空串:老数据里本来就没有这个字段,读回来同样是「跟随默认」
  put("apiKeyId", chat.apiKeyId ?: "")
  // 深度思考开关:只存开着的会话(关是默认态,不必占字节)
  if (chat.thinking) put("thinking", true)
  val msgs = JSONArray()
  chat.msgs.forEach { msg ->
    msgs.put(JSONObject().apply {
      // 消息只区分「我发的」和「对方发的」,对方是谁由 friend 决定
      put("fromMe", msg.from.id == User.Me.id)
      // 系统输出(目前只有角色卡背景):同一份发送方,只是界面上居中显示
      if (msg.system) put("system", true)
      put("text", msg.text)
      // 思考过程:只有真的拿到过才存,老数据 / 没开思考的消息里不会多出这个字段
      ChatStore.thinkingToStore(msg.thinking)?.let { put("thinking", it) }
      msg.time?.let { put("time", it) }
      // 记忆索引只挂在 AI 回复上:角色 UID / 用户 UID / 落盘的秒级时间
      msg.memory?.let { memory ->
        put("memory", JSONObject().apply {
          put("uid", memory.characterUid)
          put("userUid", memory.userUid)
          put("storedAt", memory.storedAt)
        })
      }
      put("read", msg.read)
    })
  }
  put("msgs", msgs)
}

/** 从 JSON 还原会话;好友信息缺失或不可解析时返回 null。 */
internal fun chatFromJson(obj: JSONObject): Chat? {
  val friend = obj.optJSONObject("friend")?.let { userFromJson(it) } ?: return null
  // 必须是可观察的列表:普通 ArrayList 改了不会触发重组,发出去的消息在界面上就看不见
  val msgs = mutableStateListOf<Msg>()
  obj.optJSONArray("msgs")?.let { array ->
    for (index in 0 until array.length()) {
      val msgObj = array.optJSONObject(index) ?: continue
      val from = if (msgObj.optBoolean("fromMe")) User.Me else friend
      msgs.add(
        Msg(
          from = from,
          text = msgObj.optString("text"),
          time = msgObj.optString("time").takeIf { it.isNotEmpty() },
          // 老数据没有这一项:整条缺任何一项就当没有索引,不拿默认值编一份出来
          memory = msgObj.optJSONObject("memory")?.let { memory ->
            if (!memory.has("uid") || !memory.has("userUid") || !memory.has("storedAt")) {
              null
            } else {
              MemoryStamp(
                characterUid = memory.optLong("uid"),
                userUid = memory.optLong("userUid"),
                storedAt = memory.optLong("storedAt"),
              ).takeIf { it.storedAt > 0L }
            }
          },
          // 老数据没有这一项:缺了就是普通消息(只有角色卡背景会写成系统输出)
          system = msgObj.optBoolean("system", false),
          // 老数据没有这一项:没有思考过程
          thinking = msgObj.optString("thinking").takeIf { it.isNotBlank() },
        ).apply {
          read = msgObj.optBoolean("read", true)
        }
      )
    }
  }
  return Chat(friend, msgs).apply {
    // 老数据没有这个字段:optString 给空串,归一成 null(跟随默认)
    apiKeyId = obj.optString("apiKeyId").takeIf { it.isNotEmpty() }
    // 老数据没有这个字段:默认关闭(与之前的实际行为一致 —— 那时根本没发思考参数)
    thinking = obj.optBoolean("thinking", false)
  }
}
