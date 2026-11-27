package com.reimei.intersect.data.world

/**
 * 模块 2.2 —— 空间管理器:维护「当前在哪」与空间清单(拓扑)。
 *
 * 拓扑在这个模块里就是「已知空间的有序清单 + 当前所在的名字」:
 * 改地点时若目标空间还不存在,自动登记一个新的(而不是拒绝) —— 导演指令 `修改地点:<*废弃医院>`
 * 第一次出现时本来就没有这个空间,拒绝它等于让指令失效。
 *
 * 与 [ItemManager] 一样是纯内存类,持久化在 [WorldStore] + 调用方。
 */
class SpaceManager(
  initial: List<Space> = emptyList(),
  initialLocation: String = "",
  private val idFactory: () -> String = { "space_${System.currentTimeMillis()}" },
) {
  private val spaces = LinkedHashMap<String, Space>()

  /** 当前所在地点的名字(空串表示还没定)。 */
  var currentLocation: String = initialLocation.trim()
    private set

  init {
    initial.forEach { space -> if (space.id.isNotEmpty()) spaces[space.id] = space }
  }

  /** 空间清单(按登记顺序)。 */
  fun topology(): List<Space> = spaces.values.toList()

  /** 当前空间对象;当前地点为空或不在清单里时返回 null。 */
  fun current(): Space? = currentLocation.takeIf { it.isNotEmpty() }
    ?.let { name -> spaces.values.firstOrNull { it.name == name } }

  /** 按名字找空间。 */
  fun find(name: String): Space? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    return spaces.values.firstOrNull { it.name == trimmed }
  }

  /**
   * 变更地点(模块 2.2 的主能力)。
   *
   * 目标空间不存在时**自动登记**一个(随行人数 0),所以返回值恒非 null(名字空白时返回 null)。
   */
  fun changeLocation(name: String): Space? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    val existing = spaces.values.firstOrNull { it.name == trimmed }
    val space = existing ?: Space(id = idFactory(), name = trimmed).also { spaces[it.id] = it }
    currentLocation = trimmed
    return space
  }

  /**
   * 更新某个空间的随行人数(负数夹到 0)。
   *
   * @return 找到并改了返回 true;id 不存在返回 false。
   */
  fun updateFollowers(id: String, followers: Int): Boolean {
    val current = spaces[id] ?: return false
    spaces[id] = current.copy(followers = followers.coerceAtLeast(0))
    return true
  }

  /** 登记(或覆盖)一个空间;名字空白时不登记。 */
  fun register(space: Space): Boolean {
    if (space.name.isBlank() || space.id.isEmpty()) return false
    spaces[space.id] = space
    return true
  }

  /** 删掉一个空间(不会改当前地点:当前空间被删时 [current] 自然返回 null)。 */
  fun remove(id: String): Boolean = spaces.remove(id) != null
}
