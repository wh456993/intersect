package com.reimei.intersect.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PriceResolver

/**
 * 消耗统计的本地库(SQLite)。
 *
 * 两张表就是「Token 统计」页的全部数据来源,不经过任何后端接口:
 * - `api_call_logs`:每次 API 调用的流水(密钥组 / 模型 / 聊天窗口 / 各类 token / 费用),
 *   多维聚合全部交给 SQL 的 GROUP BY;
 * - `user_heartbeats`:每 10 分钟一条的活跃采样,用来算连续使用天数与前台时长。
 *
 * 时间戳统一存 epoch 毫秒(INTEGER):SQLite 没有真正的 DATETIME 类型,
 * 存整数才能在 SQL 里按本地日期分组(strftime('%Y-%m-%d', timestamp/1000, 'unixepoch', 'localtime'))。
 *
 * 结构演进靠 [UsageSchema] 里的版本化迁移脚本,**不再有 DROP TABLE 重建**:
 * 统计是历史账,升级一次不能把它清空一次。
 *
 * 直接构造只给测试与迁移工具用(可以指定库名,从一份干净的 / v1 老库开始);
 * 正常代码一律走 [UsageDb.of] 的单例,不然同一个库会开两条连接。
 */
class UsageDb(
  context: Context,
  private val dbName: String = DB_NAME,
) : SQLiteOpenHelper(context.applicationContext, dbName, null, UsageSchema.VERSION) {

  /** 把一条已定型的流水写进这个库;写入入口([UsageLog])与真机测试共用。 */
  fun insertEntry(entry: UsageEntry): Long =
    writableDatabase.insert(UsageSchema.TABLE_CALL_LOGS, null, entry.toContentValues())

  private val appContext: Context = context.applicationContext

  /**
   * 新库:先按 v1 建表,再走一遍迁移脚本升到最新版本。
   *
   * 刻意不让「新建」和「升级」走两套建表语句 —— 两条路径迟早会漂,
   * 到时候新装用户和升级用户的表结构不一样,统计就会在某些人手机上出错。
   */
  override fun onCreate(db: SQLiteDatabase) {
    UsageSchema.CREATE_V1.forEach { db.execSQL(it.sql, it.args.toTypedArray()) }
    UsageSchema.plan(1, UsageSchema.VERSION)?.let { UsageMigrator.run(db, it) }
  }

  /**
   * 升级:先备份,再在事务里跑迁移脚本。
   *
   * 两种情况都会让 `writableDatabase` 抛异常、库停在旧版本:
   * 1. 备份失败(没有退路就不升级);
   * 2. 某条迁移语句失败(整批回滚,不留半新半旧的表)。
   *
   * 调用方(统计页 / 流水写入)都把它当成「统计暂时不可用」处理,聊天不受影响。
   */
  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    val file = appContext.getDatabasePath(dbName)
    UsageBackup.create(file, oldVersion, checkpoint = {
      // 迁移动事务已经开始,但还没写任何东西:试着刷一次 WAL,拿不到就靠侧车文件复制
      runCatching { db.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } }
    })
    UsageMigrator.upgrade(db, oldVersion, newVersion)
  }

  override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    // 降级没有安全路径:新版本才有数据的列在老代码里无意义,硬写只会毁数据
    throw UsageMigrationException(
      "统计库版本 v$oldVersion 高于当前应用要求的 v$newVersion,拒绝降级"
    )
  }

  companion object {
    const val DB_NAME = "usage.db"

    @Volatile
    private var instance: UsageDb? = null

    /** 单例:同一个进程里多个页面同时查统计,共用一条连接(helper 本身是线程安全的)。 */
    fun of(context: Context): UsageDb =
      instance ?: synchronized(this) {
        instance ?: UsageDb(context).also { instance = it }
      }
  }
}

/**
 * 流水的写入入口:一次成功的调用落一条,心跳按 [Heartbeat] 的节奏落一条。
 *
 * 所有写操作都吞掉异常:统计是旁路,绝不能因为它出错就把一次正常对话打断
 * (例如磁盘满、库文件损坏、迁移失败)。
 */
object UsageLog {
  const val STATE_FOREGROUND = "foreground"
  const val STATE_BACKGROUND = "background"

  /**
   * 记一次调用。
   *
   * [usage] 为 null 表示服务商没回 usage(流式未开 stream_options.include_usage、
   * 或个别网关不回 usage):token 与费用都无从得知,这时**不写流水**,
   * 免得记一条全 0 的假流水把聚合结果搅浑;阶段 3 起改为往未计量事件表记一条
   * 「服务商未返回 usage」,统计页面据此解释不完整的原因。
   *
   * 新增参数全部可选,五个既有调用点只是把「自己知道的事实」多交代几项:
   * 角色 / 角色 UID / 会话 / 服务商 / 模型角色 / 状态 / 延迟 / 是否流式。
   * 不知道就留空 —— 空 = 未记录,不猜。
   *
   * @return 是否真的落库(供测试与排障用;业务方不必关心)。
   */
  fun record(
    context: Context,
    keyGroupId: String,
    model: String,
    chatWindowId: String,
    usage: ApiUsage?,
    timestamp: Long = System.currentTimeMillis(),
    characterId: String? = null,
    characterUid: Long? = null,
    conversationId: String? = null,
    providerId: String? = null,
    modelRole: String = UsageModelRole.UNKNOWN,
    status: String = UsageStatus.SUCCESS,
    latencyMs: Long? = null,
    isStream: Boolean? = null,
  ): Boolean {
    val call = UsageCall(
      timestamp = timestamp,
      keyGroupId = keyGroupId,
      model = model,
      chatWindowId = chatWindowId,
      usage = usage,
      characterId = characterId,
      characterUid = characterUid,
      conversationId = conversationId,
      providerId = providerId,
      modelRole = modelRole,
      status = status,
      latencyMs = latencyMs,
      isStream = isStream,
    )
    return record(context, call)
  }

  /**
   * 记一条已经定型的调用([UsageCall] 版本)。
   *
   * 各调用点先用 [UsagePlan] 把自己的事实拼成 [UsageCall],再交给这里落库 ——
   * 统计口径只在一处([UsagePlan]),计价只在一处([com.reimei.intersect.data.pricing.PriceResolver]),
   * 写库只在一处(本函数),三边都不重复。
   *
   * 三个阶段的行为差别:
   * - 阶段 1/2:按内置单价算,没有单价就是 0 元;
   * - 阶段 3:按价格规则引擎算,并把**价格快照**一起写进流水;
   * - 没有 usage 时仍然不写流水(不编 token),但会往 [UsageSchema.TABLE_UNMETERED] 记一条
   *   「服务商未返回 usage」—— 这样统计页面能解释自己的不完整,而不是假装数据是全的。
   */
  fun record(context: Context, call: UsageCall): Boolean = runCatching {
    if (call.usage == null) {
      // 没有 usage:不落流水,只留「为什么没有」这条事实
      UsageUnmetered.record(context, call, MeteringStatus.MISSING_USAGE, "服务商未返回 usage")
      return false
    }
    val outcome = PriceResolver.resolve(context, call)
    val entry = UsageWriter.build(call, outcome)
    UsageWriter.write(entry) { value -> UsageDb.of(context).insertEntry(value) }
  }.getOrDefault(false)

  /** 记一条活跃采样(前台 / 后台),由 [Heartbeat] 每 10 分钟调用一次。 */
  fun sample(context: Context, foreground: Boolean, timestamp: Long = System.currentTimeMillis()) {
    val values = ContentValues().apply {
      put(UsageSchema.Columns.TIMESTAMP, timestamp)
      put("app_state", if (foreground) STATE_FOREGROUND else STATE_BACKGROUND)
    }
    runCatching {
      UsageDb.of(context).writableDatabase.insert(UsageSchema.TABLE_HEARTBEATS, null, values)
    }
  }
}

/** 流水行的落库格式:列名集中在这里,写入端不再手写字符串。 */
private fun UsageEntry.toContentValues(): ContentValues = ContentValues().apply {
  put(UsageSchema.Columns.TIMESTAMP, timestamp)
  put(UsageSchema.Columns.KEY_GROUP_ID, keyGroupId)
  put(UsageSchema.Columns.MODEL_NAME, model)
  put(UsageSchema.Columns.CHAT_WINDOW_ID, chatWindowId)
  put(UsageSchema.Columns.PROMPT_TOKENS, promptTokens)
  put(UsageSchema.Columns.COMPLETION_TOKENS, completionTokens)
  put(UsageSchema.Columns.CACHED_TOKENS, cachedTokens)
  put(UsageSchema.Columns.TOTAL_TOKENS, totalTokens)
  put(UsageSchema.Columns.COST, cost)
  put(UsageSchema.Columns.CHARACTER_ID, characterId)
  put(UsageSchema.Columns.CHARACTER_UID, characterUid)
  put(UsageSchema.Columns.CONVERSATION_ID, conversationId)
  put(UsageSchema.Columns.PROVIDER_ID, providerId)
  put(UsageSchema.Columns.MODEL_ROLE, modelRole)
  put(UsageSchema.Columns.CACHE_WRITE_TOKENS, cacheWriteTokens)
  put(UsageSchema.Columns.REASONING_TOKENS, reasoningTokens)
  put(UsageSchema.Columns.ESTIMATED_AMOUNT, estimatedAmount)
  put(UsageSchema.Columns.ESTIMATED_CURRENCY, estimatedCurrency)
  put(UsageSchema.Columns.ORIGINAL_AMOUNT, originalAmount)
  put(UsageSchema.Columns.ORIGINAL_CURRENCY, originalCurrency)
  put(UsageSchema.Columns.FX_RATE, fxRate)
  put(UsageSchema.Columns.STATUS, status)
  put(UsageSchema.Columns.LATENCY_MS, latencyMs)
  put(UsageSchema.Columns.IS_STREAM, isStream)
  // ---- 阶段 3:价格快照 ----
  put(UsageSchema.Columns.PRICE_RULE_ID, priceRuleId)
  put(UsageSchema.Columns.PRICE_RULE_VERSION, priceRuleVersion)
  put(UsageSchema.Columns.PRICE_RULE_TYPE, priceRuleType)
  put(UsageSchema.Columns.PRICE_RULE_SOURCE, priceRuleSource)
  put(UsageSchema.Columns.PRICE_PERIOD_ID, pricePeriodId)
  put(UsageSchema.Columns.PRICE_PERIOD_LABEL, pricePeriodLabel)
  put(UsageSchema.Columns.PRICE_UNIT_TOKENS, priceUnitTokens)
  put(UsageSchema.Columns.PRICE_UNIT_CURRENCY, priceUnitCurrency)
  put(UsageSchema.Columns.PRICE_UNIT_INPUT, priceUnitInput)
  put(UsageSchema.Columns.PRICE_UNIT_CACHE_HIT, priceUnitCacheHit)
  put(UsageSchema.Columns.PRICE_UNIT_CACHE_MISS, priceUnitCacheMiss)
  put(UsageSchema.Columns.PRICE_UNIT_OUTPUT, priceUnitOutput)
  put(UsageSchema.Columns.PRICING_TIMEZONE, pricingTimeZone)
  put(UsageSchema.Columns.PRICING_LOCAL_TIME, pricingLocalTime)
  put(UsageSchema.Columns.PRICING_STATUS, pricingStatus)
  put(UsageSchema.Columns.PRICE_AMOUNT_TEXT, priceAmountText)
  put(UsageSchema.Columns.METERING_STATUS, meteringStatus)
  put(UsageSchema.Columns.PRICE_PRESET_ID, pricePresetId)
  put(UsageSchema.Columns.PRICE_PRESET_VERSION, pricePresetVersion)
}

/**
 * 角色维度的查号小工具:统计流水里存 [User.uid],不存角色对象。
 *
 * 查不到就返回 null(开发者控制台的伪角色、已删除的角色都属于这种),
 * **不临时发一个新号** —— 那会让同一个角色在不同流水里拿到不同的号。
 */
object UsageCharacters {
  fun uidOf(context: Context, characterId: String?): Long? {
    val id = characterId?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { FriendsStore.load(context).firstOrNull { it.id == id }?.uid }.getOrNull()
  }
}
