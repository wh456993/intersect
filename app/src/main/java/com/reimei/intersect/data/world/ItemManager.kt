package com.reimei.intersect.data.world

import com.reimei.intersect.data.Item
import com.reimei.intersect.data.SublimeFuzzy

/**
 * 模块 2.2 —— 物品管理器。
 *
 * 纯内存("不可变入库、按需取快照"):持久化仍由 [com.reimei.intersect.data.ItemStore] 负责,
 * 这样管理器本身能在 JVM 单测里直接构造与断言,不需要 `Context`。
 *
 * 三个能力就是需求给的三个:
 * - [registerItem] 登记一件物品(名称是关键词扫描的依据,不能为空);
 * - [updateItemStatus] 改物品状态(「电量耗尽」这类自由文本);
 * - [queryItemsByContext] 按一段话查命中的物品(模糊匹配,与请求层 [SublimeFuzzy] 同一套规则)。
 */
class ItemManager(
  initial: List<Item> = emptyList(),
  private val idFactory: () -> String = { "item_${System.currentTimeMillis()}" },
) {
  /** 按插入顺序保存(id → 物品),同名不去重:同一个名字可以是两件东西。 */
  private val items = LinkedHashMap<String, Item>()

  init {
    initial.forEach { item -> if (item.id.isNotEmpty()) items[item.id] = item }
  }

  /** 当前全部物品(快照,调用方改不动内部表)。 */
  fun all(): List<Item> = items.values.toList()

  fun byId(id: String): Item? = items[id]

  fun isEmpty(): Boolean = items.isEmpty()

  /**
   * 登记一件物品。
   *
   * @return 新物品;名称为空白时返回 null(不登记、不产生脏数据)。
   */
  fun registerItem(
    name: String,
    description: String = "",
    status: String = "",
    id: String = idFactory(),
  ): Item? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    val item = Item(id = id, name = trimmed, description = description, status = status)
    items[id] = item
    return item
  }

  /** 批量登记(初始化的 JSON 里一次给一串物品时用)。返回真正登记成功的条数。 */
  fun registerAll(specs: List<Triple<String, String, String>>): Int {
    var count = 0
    specs.forEach { (name, description, status) ->
      if (registerItem(name, description, status) != null) count++
    }
    return count
  }

  /**
   * 改一件物品的状态。
   *
   * @return 找到并改了返回 true;id 不存在返回 false(不新增、不抛)。
   */
  fun updateItemStatus(id: String, status: String): Boolean {
    val current = items[id] ?: return false
    items[id] = current.copy(status = status.trim())
    return true
  }

  /** 按名称精确找(引用指令 `<[物品名]>` 用)。 */
  fun findByName(name: String): Item? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null
    return items.values.firstOrNull { it.name == trimmed }
  }

  /**
   * 按上下文查:用户这一句话里提到的物品(模糊匹配名称)。
   *
   * 与请求层拼物品段落用的是同一套规则,所以「药 水」也能命中「药水」。
   */
  fun queryItemsByContext(context: String): List<Item> {
    if (context.isBlank()) return emptyList()
    return items.values.filter { it.name.isNotBlank() && SublimeFuzzy.matches(it.name, context) }
  }

  /** 删除一件物品(物品管理器页面删条目)。 */
  fun remove(id: String): Boolean = items.remove(id) != null
}
