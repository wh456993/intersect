package com.reimei.intersect.data.pricing

import android.content.Context

/**
 * 价格规则的持久化(SharedPreferences + 纯 Kotlin JSON)。
 *
 * 为什么还是 SharedPreferences 而不是进 SQLite:价格配置是**一份整体**的文档(规则清单 +
 * 汇率 + 自定义服务商),读写永远是「整份读、整份写」,没有按规则查的需求;而统计库那边
 * 一个版本化迁移的代价远大于这里。真正的历史账在流水表里,并且带快照 —— 配置丢了也只是
 * 以后算不出价,不会让历史金额变样。
 *
 * [cached] 只缓存**本进程**的一份:价格在每次落流水时都要读一次,每次都解析 JSON 太浪费;
 * 保存时同步更新缓存,写入方不必自己去失效。
 */
object PriceRuleStore {
  private const val PREFS = "price_rules"
  private const val KEY_CONFIG = "config"

  @Volatile
  private var cached: PriceRuleConfig? = null

  @Volatile
  private var cachedPresets: PricePresetBundle? = null

  fun load(context: Context): PriceRuleConfig {
    cached?.let { return it }
    val raw = runCatching { prefsOf(context).getString(KEY_CONFIG, null) }.getOrNull()
    val parsed = PriceRuleJson.decode(raw)
    cached = parsed
    return parsed
  }

  /**
   * 写入配置。
   *
   * P0 —— 保存时自动记一条调价记录([PriceChangeLog.recordSave]):没变就不记;
   * 恢复备份 / 账单时传 `logChanges = false`,不把恢复当成一次调价。
   */
  fun save(context: Context, config: PriceRuleConfig, logChanges: Boolean = true) {
    runCatching {
      val previous = if (logChanges) runCatching { load(context) }.getOrNull() else null
      prefsOf(context).edit().putString(KEY_CONFIG, PriceRuleJson.encode(config)).apply()
      cached = config
      if (previous != null) PriceChangeLog.recordSave(context, previous, config)
    }
  }

  /** 恢复备份 / 清数据之后要让缓存失效,否则内存里那份会盖回去。 */
  fun invalidate() {
    cached = null
    cachedPresets = null
  }

  /** P0 —— 清掉调价记录(只在重置这类用户明确动作里用)。 */
  fun clearChangeLog(context: Context) {
    PriceChangeLog.clear(context)
  }

  /** 本地官方预设库(资源文件)。读不到就是空包 —— 不编造价格。 */
  fun presets(context: Context): PricePresetBundle {
    cachedPresets?.let { return it }
    val bundle = OfficialPresets.parse(readAsset(context))
    cachedPresets = bundle
    return bundle
  }

  fun readAsset(context: Context): String = runCatching {
    context.assets.open(OfficialPresets.ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
  }.getOrDefault("")

  // ---- 用户配置动作(都只是「读 → 改 → 存」,逻辑在纯函数里) ----

  fun upsert(context: Context, rule: PriceRule): PriceRuleConfig {
    val next = load(context).upsert(rule)
    save(context, next)
    return next
  }

  fun remove(context: Context, ruleId: String): PriceRuleConfig {
    val next = load(context).remove(ruleId)
    save(context, next)
    return next
  }

  fun applyPreset(context: Context, presetId: String): PresetApplication? {
    val preset = presets(context).presetOf(presetId) ?: return null
    val application = OfficialPresets.apply(load(context), preset)
    save(context, application.config)
    return application
  }

  fun copyPreset(context: Context, presetId: String, ruleId: String = "user:$presetId"): PriceRuleConfig? {
    val preset = presets(context).presetOf(presetId) ?: return null
    val next = OfficialPresets.copyToUser(load(context), preset, ruleId = ruleId)
    save(context, next)
    return next
  }

  fun resetToOfficial(context: Context, presetId: String): PriceRuleConfig? {
    val preset = presets(context).presetOf(presetId) ?: return null
    val next = OfficialPresets.resetToOfficial(load(context), preset)
    save(context, next)
    return next
  }

  /** 官方预设是否比本地已应用的版本更新(界面用它提示「有新价格」)。 */
  fun pendingUpdates(context: Context): List<PresetDiff> {
    val config = load(context)
    return presets(context).presets.mapNotNull { preset ->
      val rule = config.ruleOf(OfficialPresets.ruleIdOf(preset)) ?: config.rulesOfPreset(preset.id)
      val diff = OfficialPresets.diff(rule, preset)
      diff.takeIf { rule == null || diff.isNewer || diff.hasChanges }
    }
  }

  fun addProvider(context: Context, id: String, name: String): PriceRuleConfig {
    val next = load(context).addProvider(id, name)
    save(context, next)
    return next
  }

  fun addModel(context: Context, id: String, name: String): PriceRuleConfig {
    val next = load(context).addModel(id, name)
    save(context, next)
    return next
  }

  /** 保存用户改过的单价:沿用规则 id,自动打上「用户改过」标记。 */
  fun saveUserRule(context: Context, rule: PriceRule): PriceRuleConfig = upsert(context, rule)

  private fun prefsOf(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
