package com.reimei.intersect.data.world

import android.content.Context
import com.reimei.intersect.data.Ids
import com.reimei.intersect.data.PrefKeys
import com.reimei.intersect.data.appPrefs
import com.reimei.intersect.data.time.Json
import com.reimei.intersect.data.time.arrItems
import com.reimei.intersect.data.time.intField
import com.reimei.intersect.data.time.jarr
import com.reimei.intersect.data.time.jnum
import com.reimei.intersect.data.time.jobj
import com.reimei.intersect.data.time.jstr
import com.reimei.intersect.data.time.strField

/**
 * 空间拓扑的本地持久化,按角色(好友)分开存 —— 与 [com.reimei.intersect.data.ItemStore] 同一个套路。
 *
 * 只存**拓扑**(有哪些空间、各自的名字 / 描述 / 随行人数),**不存「当前在哪」**:
 * 当前地点是 [WorldState.location],唯一的写入口是 [WorldStore](导演指令、空间管理器页、聊天都写它)。
 * 两处各存一份必然会打架(改了这一处,另一处还停在旧地点)。
 *
 * 序列化用 [Json](时间子系统那套纯 Kotlin MiniJson)而不是 `org.json`:单测跑在 JVM 上,
 * `android.jar` 里的 `org.json` 是空实现,用它写的往返逻辑一行都测不到。
 */
object SpaceStore {
  private const val PREFS = "space_store"
  private const val KEY_PREFIX = "spaces_"

  fun newId(): String = Ids.unique("space")

  /** 读某个角色的空间拓扑;没存过或数据坏了都是空清单。 */
  fun load(context: Context, friendId: String): List<Space> =
    decode(prefsOf(context).getString(keyOf(friendId), null))

  fun save(context: Context, friendId: String, spaces: List<Space>) {
    prefsOf(context).edit().putString(keyOf(friendId), encode(spaces)).apply()
  }

  /** 删掉某个角色的整个空间拓扑(删除角色时用,不留孤儿条目)。 */
  fun remove(context: Context, friendId: String) {
    prefsOf(context).edit().remove(keyOf(friendId)).apply()
  }

  /** 拓扑 → JSON 文本(纯函数,单测直接验往返)。 */
  fun encode(spaces: List<Space>): String = jarr(
    spaces.map { space ->
      jobj(
        "id" to jstr(space.id),
        "name" to jstr(space.name),
        "followers" to jnum(space.followers),
        "description" to jstr(space.description),
      )
    }
  ).encode()

  /**
   * JSON 文本 → 拓扑。
   *
   * 降级口径与 [com.reimei.intersect.data.ItemStore] 一致:坏文本整份当空清单,不让一条坏数据
   * 挡住整个界面;单条缺 id 或名字的直接跳过(没法定位也显示不出来),随行人数负数夹到零,
   * **id 重复的只留第一条**(界面用 id 当 `LazyColumn` 的 key,重复 key 会直接抛异常)。
   */
  fun decode(raw: String?): List<Space> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val byId = LinkedHashMap<String, Space>()
      Json.parse(raw).arrItems().forEach { value ->
        val id = value.strField("id").orEmpty()
        val name = value.strField("name").orEmpty().trim()
        if (id.isEmpty() || name.isEmpty()) return@forEach
        byId.putIfAbsent(
          id,
          Space(
            id = id,
            name = name,
            followers = (value.intField("followers") ?: 0).coerceAtLeast(0),
            description = value.strField("description").orEmpty(),
          )
        )
      }
      byId.values.toList()
    } catch (e: Exception) {
      emptyList()
    }
  }

  private fun keyOf(friendId: String) = PrefKeys.friendScoped(KEY_PREFIX, friendId)

  private fun prefsOf(context: Context) = context.appPrefs(PREFS)
}
