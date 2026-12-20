package com.reimei.intersect.data.pricing

/**
 * 计量状态 —— 「这次请求的 Token 到底记下来了没有」。
 *
 * 与 [PricingStatus] 是**两件不同的事**,不要合并:
 * - Token 未计量:服务商没回 usage、请求失败、被取消......这时候连 token 数都不知道;
 * - 费用未估算:token 有了,但没有可用的价格规则(或规则冲突、算出错)。
 *
 * 一次请求可以「Token 已计量 + 费用未估算」,也可以「Token 未计量 + 费用自然也没有」。
 * 历史数据两者都无从判断,一律 [UNKNOWN],不猜。
 */
object MeteringStatus {
  /** 成功的服务商 usage 已落进流水。 */
  const val RECORDED = "recorded"

  /** 服务商没返回 usage(流式未开 include_usage、网关不回 usage、极简响应)。 */
  const val MISSING_USAGE = "missing_usage"

  /** 请求失败(HTTP 错误、解析失败、网络异常):没有 usage,任何 token 数都只能靠猜。 */
  const val REQUEST_FAILED = "request_failed"

  /** 请求被取消(用户中断、页面退出)。 */
  const val CANCELLED = "cancelled"

  /** 其它无法完成计量的情况(例如本地 usage 解析出全 0)。 */
  const val UNMEASURABLE = "unmeasurable"

  /** 历史数据 / 未记录。 */
  const val UNKNOWN = "unknown"

  val ALL = listOf(RECORDED, MISSING_USAGE, REQUEST_FAILED, CANCELLED, UNMEASURABLE, UNKNOWN)

  /** 这个状态是不是「Token 没有被记录」——统计页要靠它算未计量占比。 */
  fun isUnmetered(status: String?): Boolean =
    status != null && status != RECORDED && status != UNKNOWN
}

/**
 * 费用(估算)状态 —— 「这笔 Token 折算成钱了吗」。
 *
 * 约定:**未估算不等于 0 元**。未估算的流水金额列保持 0(受 v1 的 `REAL NOT NULL` 限制),
 * 但状态列会明确写 [UNESTIMATED_NO_RULE] 之类,聚合接口必须把这两种情况分开统计,
 * 不许把它们相加后宣称「本期总花费」。
 */
object PricingStatus {
  /** 已算出金额。 */
  const val ESTIMATED = "estimated"

  /** 没有匹配的价格规则(用户没配,或规则不覆盖这个服务商 / 模型 / 时段)。 */
  const val UNESTIMATED_NO_RULE = "unestimated_no_rule"

  /** 同优先级有多条有效规则,无法确定用哪条 —— 明确标记冲突,不随机选一条。 */
  const val UNESTIMATED_CONFLICT = "unestimated_conflict"

  /** 规则里的时区 IANA ID 不合法(不去猜 GMT)。 */
  const val UNESTIMATED_INVALID_TIMEZONE = "unestimated_invalid_timezone"

  /** 计算过程抛了异常(单价写坏、除零等)。 */
  const val UNESTIMATED_ERROR = "unestimated_error"

  /** 历史数据没有价格信息(阶段 1 / 2 的流水)。 */
  const val UNKNOWN = "unknown"

  val ALL = listOf(ESTIMATED, UNESTIMATED_NO_RULE, UNESTIMATED_CONFLICT, UNESTIMATED_INVALID_TIMEZONE, UNESTIMATED_ERROR, UNKNOWN)

  fun isEstimated(status: String?): Boolean = status == ESTIMATED

  /** 是不是「该有金额但没有」——统计完整率里该被单独列出来的那一类。 */
  fun isUnestimated(status: String?): Boolean = status != null && status != ESTIMATED && status != UNKNOWN
}
