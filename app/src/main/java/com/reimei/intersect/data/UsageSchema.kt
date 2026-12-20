package com.reimei.intersect.data

import com.reimei.intersect.data.pricing.MeteringStatus
import com.reimei.intersect.data.pricing.PriceRuleSource
import com.reimei.intersect.data.pricing.PricingStatus

/**
 * 一条迁移语句:SQL 与它的绑定参数分开给,值永远不拼进字符串。
 *
 * 这里刻意不持有 [android.database.sqlite.SQLiteDatabase]:表结构与迁移脚本是纯数据,
 * 单元测试可以直接检查「有哪些步骤、回填了什么」,真正执行的只有 [UsageMigrator]。
 */
data class UsageSql(val sql: String, val args: List<Any?> = emptyList())

/**
 * 统计库的表结构与版本化迁移。
 *
 * 版本号只增不改:结构一变就加一个 [UsageMigration],由 [plan] 串成一条从旧版走到新版的路径。
 * 新库同样从 v1 建起再逐版迁移 —— 只有一条路径,新装用户和升级用户看到的结构必然一致。
 */
object UsageSchema {
  /** 当前结构版本,必须与 [UsageDb] 的 [android.database.sqlite.SQLiteOpenHelper] 版本号一致。 */
  const val VERSION = 3

  const val TABLE_CALL_LOGS = "api_call_logs"
  const val TABLE_HEARTBEATS = "user_heartbeats"

  /**
   * 未计量事件表(阶段 3)。
   *
   * 为什么不写进 [TABLE_CALL_LOGS]:流水表的语义是「一次调用,多少 token,花了多少钱」,
   * 而「服务商没回 usage / 请求失败」**根本没有 token 数**。往流水里插一行全 0 会被所有
   * 聚合当成一次真实调用,统计立刻失真(阶段 2 就是因此选择不落库的)。
   * 另开一张表既能查询这些状态,又不污染历史口径。
   */
  const val TABLE_UNMETERED = "usage_unmetered_events"

  /**
   * 开发者控制台把流水记在这个伪聊天窗口下(见 DevConsolePage)。
   *
   * 它不是角色卡:回填 `character_id` 必须跳过它,否则控制台的调试消耗会被算到某个角色头上。
   */
  const val WINDOW_DEVELOPER_CONSOLE = "开发者控制台"

  /** 未知 / 未记录的显式取值:历史数据缺什么就留什么,不猜。 */
  const val UNKNOWN_TEXT = ""
  const val UNKNOWN_VALUE = "unknown"

  /** 列名常量:写入与查询共用,避免手写字符串拼错。 */
  object Columns {
    // ---- v1 ----
    const val ID = "id"
    const val TIMESTAMP = "timestamp"
    const val KEY_GROUP_ID = "key_group_id"
    const val MODEL_NAME = "model_name"
    const val CHAT_WINDOW_ID = "chat_window_id"
    const val PROMPT_TOKENS = "prompt_tokens"
    const val COMPLETION_TOKENS = "completion_tokens"
    const val CACHED_TOKENS = "cached_tokens"
    const val TOTAL_TOKENS = "total_tokens"
    const val COST = "cost"

    // ---- v2 ----
    const val CHARACTER_ID = "character_id"
    const val CHARACTER_UID = "character_uid"
    const val CONVERSATION_ID = "conversation_id"
    const val PROVIDER_ID = "provider_id"
    const val MODEL_ROLE = "model_role"
    const val CACHE_WRITE_TOKENS = "cache_write_tokens"
    const val REASONING_TOKENS = "reasoning_tokens"
    const val ESTIMATED_AMOUNT = "estimated_amount"
    const val ESTIMATED_CURRENCY = "estimated_currency"
    const val ORIGINAL_AMOUNT = "original_amount"
    const val ORIGINAL_CURRENCY = "original_currency"
    const val FX_RATE = "fx_rate"
    const val STATUS = "status"
    const val LATENCY_MS = "latency_ms"
    const val IS_STREAM = "is_stream"

    // ---- v3:价格快照(阶段 3) ----
    /** 实际使用的价格规则 id;历史数据为空 = 未知。 */
    const val PRICE_RULE_ID = "price_rule_id"
    const val PRICE_RULE_VERSION = "price_rule_version"
    const val PRICE_RULE_TYPE = "price_rule_type"
    const val PRICE_RULE_SOURCE = "price_rule_source"
    /** 命中的档位(高峰 / 低峰 / 节假日 / 默认档)。 */
    const val PRICE_PERIOD_ID = "price_period_id"
    const val PRICE_PERIOD_LABEL = "price_period_label"
    /** 计价单位:单价是「每多少个 token」;0 = 未记录。 */
    const val PRICE_UNIT_TOKENS = "price_unit_tokens"
    /** 单价币种(规则原币种,不因换算而丢)。 */
    const val PRICE_UNIT_CURRENCY = "price_unit_currency"
    /** 四类单价一律存**定点十进制文本**,不存 REAL,避免精度丢失。 */
    const val PRICE_UNIT_INPUT = "price_unit_input"
    const val PRICE_UNIT_CACHE_HIT = "price_unit_cache_hit"
    const val PRICE_UNIT_CACHE_MISS = "price_unit_cache_miss"
    const val PRICE_UNIT_OUTPUT = "price_unit_output"
    /** 计价时区(IANA)与请求发生时的计价本地时刻。 */
    const val PRICING_TIMEZONE = "pricing_timezone"
    const val PRICING_LOCAL_TIME = "pricing_local_time"
    /** 计价状态:estimated / unestimated_* / unknown(**未估算不是 0 元**)。 */
    const val PRICING_STATUS = "pricing_status"
    /** 原币种金额的定点文本(精确值;`original_amount` 那个 REAL 只是兼容列)。 */
    const val PRICE_AMOUNT_TEXT = "price_amount_text"
    /** 计量状态:recorded / missing_usage / request_failed / cancelled / unmeasurable / unknown。 */
    const val METERING_STATUS = "metering_status"
    /** 价格快照来自哪份官方预设、哪个版本。 */
    const val PRICE_PRESET_ID = "price_preset_id"
    const val PRICE_PRESET_VERSION = "price_preset_version"

    // ---- v3:用户主动触发的历史重算(原结算结果不许被覆盖) ----
    const val RECOMPUTED_AMOUNT = "recomputed_amount"
    const val RECOMPUTED_AMOUNT_TEXT = "recomputed_amount_text"
    const val RECOMPUTED_CURRENCY = "recomputed_currency"
    const val RECOMPUTED_AT = "recomputed_at"
    const val RECOMPUTED_RULE_ID = "recomputed_rule_id"

    // ---- v3:未计量事件表 ----
    const val UNMETERED_STATUS = "metering_status"
    const val UNMETERED_REASON = "reason"
  }

  /** v1:最初的结构(与历史线上库逐字一致,不能改)。 */
  val CREATE_V1: List<UsageSql> = listOf(
    UsageSql(
      """
      CREATE TABLE api_call_logs (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        timestamp INTEGER NOT NULL,
        key_group_id TEXT NOT NULL DEFAULT '',
        model_name TEXT NOT NULL DEFAULT '',
        chat_window_id TEXT NOT NULL DEFAULT '',
        prompt_tokens INTEGER NOT NULL DEFAULT 0,
        completion_tokens INTEGER NOT NULL DEFAULT 0,
        cached_tokens INTEGER NOT NULL DEFAULT 0,
        total_tokens INTEGER NOT NULL DEFAULT 0,
        cost REAL NOT NULL DEFAULT 0
      )
      """.trimIndent()
    ),
    UsageSql(
      """
      CREATE TABLE user_heartbeats (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        timestamp INTEGER NOT NULL,
        app_state TEXT NOT NULL
      )
      """.trimIndent()
    ),
    // 两张表都只按时间查(按天聚合 / 取活跃日期),模型与窗口维度靠 GROUP BY 现场扫
    UsageSql("CREATE INDEX index_call_logs_timestamp ON api_call_logs(timestamp)"),
    UsageSql("CREATE INDEX index_heartbeats_timestamp ON user_heartbeats(timestamp)"),
  )

  /** 所有版本迁移;每个元素的 [UsageMigration.from] 必须唯一且 to = from + 1。 */
  val MIGRATIONS: List<UsageMigration> = listOf(
    UsageMigrationV1ToV2.build(),
    UsageMigrationV2ToV3.build(),
  )

  /**
   * 从 [fromVersion] 走到 [toVersion] 的完整迁移路径。
   *
   * 返回 null 表示**不支持安全迁移**,调用方必须放弃升级(而不是硬来):
   * - 降级(旧版本号比目标版本大):新结构里的列在老代码里没有意义,强行走会写坏数据;
   * - 版本 0:那是新库,走 [UsageDb.onCreate],不该出现在升级路径上;
   * - 路径中间缺一步:说明有人跳过了某个版本的脚本,继续跑只会得到一张半新半旧的表。
   */
  fun plan(fromVersion: Int, toVersion: Int): List<UsageMigration>? {
    if (fromVersion == toVersion) return emptyList()
    if (fromVersion < 1 || toVersion < fromVersion) return null
    val steps = mutableListOf<UsageMigration>()
    var version = fromVersion
    while (version < toVersion) {
      val next = MIGRATIONS.firstOrNull { it.from == version } ?: return null
      if (next.to != version + 1) return null
      steps.add(next)
      version = next.to
    }
    return steps
  }

  /** 迁移到最新版本之后,表里应该有的列(单元测试与迁移后自检共用)。 */
  fun columnsOf(version: Int): Set<String> = when {
    version <= 1 -> V1_COLUMNS
    version == 2 -> V1_COLUMNS + V2_COLUMNS
    version == 3 -> V1_COLUMNS + V2_COLUMNS + V3_COLUMNS
    else -> emptySet()
  }

  private val V1_COLUMNS = setOf(
    Columns.ID,
    Columns.TIMESTAMP,
    Columns.KEY_GROUP_ID,
    Columns.MODEL_NAME,
    Columns.CHAT_WINDOW_ID,
    Columns.PROMPT_TOKENS,
    Columns.COMPLETION_TOKENS,
    Columns.CACHED_TOKENS,
    Columns.TOTAL_TOKENS,
    Columns.COST,
  )

  private val V2_COLUMNS = setOf(
    Columns.CHARACTER_ID,
    Columns.CHARACTER_UID,
    Columns.CONVERSATION_ID,
    Columns.PROVIDER_ID,
    Columns.MODEL_ROLE,
    Columns.CACHE_WRITE_TOKENS,
    Columns.REASONING_TOKENS,
    Columns.ESTIMATED_AMOUNT,
    Columns.ESTIMATED_CURRENCY,
    Columns.ORIGINAL_AMOUNT,
    Columns.ORIGINAL_CURRENCY,
    Columns.FX_RATE,
    Columns.STATUS,
    Columns.LATENCY_MS,
    Columns.IS_STREAM,
  )

  private val V3_COLUMNS = setOf(
    Columns.PRICE_RULE_ID,
    Columns.PRICE_RULE_VERSION,
    Columns.PRICE_RULE_TYPE,
    Columns.PRICE_RULE_SOURCE,
    Columns.PRICE_PERIOD_ID,
    Columns.PRICE_PERIOD_LABEL,
    Columns.PRICE_UNIT_TOKENS,
    Columns.PRICE_UNIT_CURRENCY,
    Columns.PRICE_UNIT_INPUT,
    Columns.PRICE_UNIT_CACHE_HIT,
    Columns.PRICE_UNIT_CACHE_MISS,
    Columns.PRICE_UNIT_OUTPUT,
    Columns.PRICING_TIMEZONE,
    Columns.PRICING_LOCAL_TIME,
    Columns.PRICING_STATUS,
    Columns.PRICE_AMOUNT_TEXT,
    Columns.METERING_STATUS,
    Columns.PRICE_PRESET_ID,
    Columns.PRICE_PRESET_VERSION,
    Columns.RECOMPUTED_AMOUNT,
    Columns.RECOMPUTED_AMOUNT_TEXT,
    Columns.RECOMPUTED_CURRENCY,
    Columns.RECOMPUTED_AT,
    Columns.RECOMPUTED_RULE_ID,
  )

  /** 未计量事件表的列(v3 起;真机迁移测试会拿它核对建表结果)。 */
  val UNMETERED_COLUMNS = setOf(
    Columns.ID,
    Columns.TIMESTAMP,
    Columns.UNMETERED_STATUS,
    Columns.UNMETERED_REASON,
    Columns.KEY_GROUP_ID,
    Columns.PROVIDER_ID,
    Columns.MODEL_NAME,
    Columns.MODEL_ROLE,
    Columns.CHARACTER_ID,
    Columns.CONVERSATION_ID,
    Columns.CHAT_WINDOW_ID,
    Columns.STATUS,
  )
}

/**
 * v1 → v2:补齐多维统计要用到的字段,并把历史流水按「能确认的才回填」的规则填好。
 *
 * 回填口径(阶段 1 的硬约束):
 * - `estimated_amount` = 原来的 `cost`:历史费用一直是人民币口径,这就是它的估算金额;
 * - `estimated_currency` = `CNY`;
 * - `model_role` = `unknown`:当时没有区分主模型 / 记忆 / 控制台;
 * - `character_id` = `chat_window_id`:当年那一列记的就是会话对方,但开发者控制台的伪窗口除外;
 * - 其余(原始币种 / 汇率 / 会话 ID / 延迟 / 流式标记 / 角色 UID)历史里根本没有记录,
 *   一律留空(NULL 或空串 = 未记录),**不编造**。
 */
private object UsageMigrationV1ToV2 {
  fun build(): UsageMigration = UsageMigration(
    from = 1,
    to = 2,
    statements = listOf(
      addText(UsageSchema.Columns.CHARACTER_ID, "''"),
      addInt(UsageSchema.Columns.CHARACTER_UID),
      addText(UsageSchema.Columns.CONVERSATION_ID, "''"),
      addText(UsageSchema.Columns.PROVIDER_ID, "''"),
      addText(UsageSchema.Columns.MODEL_ROLE, "'${UsageSchema.UNKNOWN_VALUE}'"),
      addInt(UsageSchema.Columns.CACHE_WRITE_TOKENS, "0"),
      addInt(UsageSchema.Columns.REASONING_TOKENS, "0"),
      addReal(UsageSchema.Columns.ESTIMATED_AMOUNT, "0"),
      addText(UsageSchema.Columns.ESTIMATED_CURRENCY, "'${Pricing.CURRENCY_CNY}'"),
      addReal(UsageSchema.Columns.ORIGINAL_AMOUNT),
      addText(UsageSchema.Columns.ORIGINAL_CURRENCY, "''"),
      addReal(UsageSchema.Columns.FX_RATE),
      addText(UsageSchema.Columns.STATUS, "'${UsageSchema.UNKNOWN_VALUE}'"),
      addInt(UsageSchema.Columns.LATENCY_MS),
      addInt(UsageSchema.Columns.IS_STREAM),

      // ---- 历史回填 ----
      UsageSql("UPDATE api_call_logs SET estimated_amount = cost"),
      UsageSql("UPDATE api_call_logs SET estimated_currency = '${Pricing.CURRENCY_CNY}'"),
      UsageSql("UPDATE api_call_logs SET model_role = '${UsageSchema.UNKNOWN_VALUE}'"),
      UsageSql(
        "UPDATE api_call_logs SET character_id = chat_window_id " +
          "WHERE chat_window_id <> '' AND chat_window_id <> ?",
        listOf<Any?>(UsageSchema.WINDOW_DEVELOPER_CONSOLE)
      ),

      // ---- 新增字段的索引(多维统计按角色 / 会话 / 服务商查) ----
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_character_id ON api_call_logs(character_id)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_character_uid ON api_call_logs(character_uid)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_conversation ON api_call_logs(conversation_id)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_provider ON api_call_logs(provider_id)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_character_time ON api_call_logs(character_id, timestamp)"),
    ),
  )

  /** `ALTER TABLE ... ADD COLUMN` 不带默认值时即 NULL(显式「未知」)。 */
  private fun addText(column: String, default: String? = null) = alter(column, "TEXT", default)
  private fun addInt(column: String, default: String? = null) = alter(column, "INTEGER", default)
  private fun addReal(column: String, default: String? = null) = alter(column, "REAL", default)

  /** [default] 为 null ⇒ 列可空:老行填 NULL,那就是「未记录」这个状态本身。 */
  private fun alter(column: String, type: String, default: String?): UsageSql {
    // NOT NULL 的列必须带默认值,否则老行没有可填的东西
    val tail = if (default == null) "" else " NOT NULL DEFAULT $default"
    return UsageSql("ALTER TABLE ${UsageSchema.TABLE_CALL_LOGS} ADD COLUMN $column $type$tail")
  }
}

/**
 * v2 → v3:价格快照、计量状态与「未计量事件」表(阶段 3)。
 *
 * 回填口径(**历史数据一律是「未知」,不伪造**):
 * - `pricing_status` = `unknown`:阶段 1/2 没有快照,当时的金额是哪个单价算出来的已无从考证;
 * - `metering_status` = `unknown`:当时没有这个字段,不能反推「服务商回过 usage」;
 * - 单价 / 规则 id / 时区 / 本地时刻一律空串或 0 = 未记录;
 * - 重算列(`recomputed_*`)全部为空:**历史重算必须由用户主动触发**,迁移不许顺手算一遍。
 *
 * 只有一件确定的事可以做:历史 `original_currency` 为空的流水,其金额口径在 v2 里是人民币
 * (`estimated_currency` 已被 v2 回填成 CNY),所以 `price_amount_text` 可以从 `estimated_amount`
 * 回填成文本 —— 这不是新信息,只是把已有的实数转成定点文本,便于将来精确对账。
 * 但 `original_amount` 为 NULL 的行(原始金额未记录)**不补**:那是真的不知道。
 */
private object UsageMigrationV2ToV3 {
  fun build(): UsageMigration = UsageMigration(
    from = 2,
    to = 3,
    statements = listOf(
      // ---- 价格快照 ----
      addText(UsageSchema.Columns.PRICE_RULE_ID, "''"),
      addInt(UsageSchema.Columns.PRICE_RULE_VERSION, "0"),
      addText(UsageSchema.Columns.PRICE_RULE_TYPE, "''"),
      addText(UsageSchema.Columns.PRICE_RULE_SOURCE, "'${PriceRuleSource.UNKNOWN.id}'"),
      addText(UsageSchema.Columns.PRICE_PERIOD_ID, "''"),
      addText(UsageSchema.Columns.PRICE_PERIOD_LABEL, "''"),
      addInt(UsageSchema.Columns.PRICE_UNIT_TOKENS, "0"),
      addText(UsageSchema.Columns.PRICE_UNIT_CURRENCY, "''"),
      addText(UsageSchema.Columns.PRICE_UNIT_INPUT, "''"),
      addText(UsageSchema.Columns.PRICE_UNIT_CACHE_HIT, "''"),
      addText(UsageSchema.Columns.PRICE_UNIT_CACHE_MISS, "''"),
      addText(UsageSchema.Columns.PRICE_UNIT_OUTPUT, "''"),
      addText(UsageSchema.Columns.PRICING_TIMEZONE, "''"),
      addText(UsageSchema.Columns.PRICING_LOCAL_TIME, "''"),
      addText(UsageSchema.Columns.PRICING_STATUS, "'${PricingStatus.UNKNOWN}'"),
      // 允许 NULL:未估算的流水「没有金额」,空串默认值留作「未记录」的文本形态
      addText(UsageSchema.Columns.PRICE_AMOUNT_TEXT, "''"),
      addText(UsageSchema.Columns.METERING_STATUS, "'${MeteringStatus.UNKNOWN}'"),
      addText(UsageSchema.Columns.PRICE_PRESET_ID, "''"),
      addInt(UsageSchema.Columns.PRICE_PRESET_VERSION, "0"),

      // ---- 用户主动重算的结果(与原结算结果并存,绝不互相覆盖) ----
      addReal(UsageSchema.Columns.RECOMPUTED_AMOUNT),
      addText(UsageSchema.Columns.RECOMPUTED_AMOUNT_TEXT, "''"),
      addText(UsageSchema.Columns.RECOMPUTED_CURRENCY, "''"),
      addInt(UsageSchema.Columns.RECOMPUTED_AT),
      addText(UsageSchema.Columns.RECOMPUTED_RULE_ID, "''"),

      // ---- 未计量事件表:没有 token 的那些请求去哪儿 ----
      UsageSql(
        """
        CREATE TABLE IF NOT EXISTS ${UsageSchema.TABLE_UNMETERED} (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          timestamp INTEGER NOT NULL,
          metering_status TEXT NOT NULL DEFAULT 'unknown',
          reason TEXT NOT NULL DEFAULT '',
          key_group_id TEXT NOT NULL DEFAULT '',
          provider_id TEXT NOT NULL DEFAULT '',
          model_name TEXT NOT NULL DEFAULT '',
          model_role TEXT NOT NULL DEFAULT 'unknown',
          character_id TEXT NOT NULL DEFAULT '',
          conversation_id TEXT NOT NULL DEFAULT '',
          chat_window_id TEXT NOT NULL DEFAULT '',
          status TEXT NOT NULL DEFAULT 'unknown'
        )
        """.trimIndent()
      ),

      // ---- 回填:只把「已经确定的信息」换个表示法,不增加任何新事实 ----
      UsageSql(
        "UPDATE api_call_logs SET price_amount_text = CAST(estimated_amount AS TEXT) " +
          "WHERE estimated_currency = '${Pricing.CURRENCY_CNY}' AND price_amount_text = ''"
      ),

      // ---- 新增字段的索引(多维聚合 / 未计量与未估算筛选都要靠它) ----
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_model_role ON api_call_logs(model_role)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_pricing_status ON api_call_logs(pricing_status)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_metering_status ON api_call_logs(metering_status)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_estimated_currency ON api_call_logs(estimated_currency)"),
      UsageSql("CREATE INDEX IF NOT EXISTS index_call_logs_provider_model ON api_call_logs(provider_id, model_name)"),
      UsageSql(
        "CREATE INDEX IF NOT EXISTS index_unmetered_timestamp ON ${UsageSchema.TABLE_UNMETERED}(timestamp)"
      ),
      UsageSql(
        "CREATE INDEX IF NOT EXISTS index_unmetered_status ON ${UsageSchema.TABLE_UNMETERED}(metering_status)"
      ),
    ),
  )

  private fun addText(column: String, default: String? = null) = alter(column, "TEXT", default)
  private fun addInt(column: String, default: String? = null) = alter(column, "INTEGER", default)
  private fun addReal(column: String, default: String? = null) = alter(column, "REAL", default)

  private fun alter(column: String, type: String, default: String?): UsageSql {
    val tail = if (default == null) "" else " NOT NULL DEFAULT $default"
    return UsageSql("ALTER TABLE ${UsageSchema.TABLE_CALL_LOGS} ADD COLUMN $column $type$tail")
  }
}
