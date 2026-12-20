# 阶段三 交付报告:价格规则 · 计价引擎 · 历史重算

日期:2026-11-29 | DB Schema `VERSION = 3` | 预设 `price_presets.json` v1 | 分支:当前工作区

构建验证(全部用 `--offline`):

```
sh gradlew :app:compileDebugKotlin        → BUILD SUCCESSFUL
sh gradlew :app:testDebugUnitTest         → BUILD SUCCESSFUL,745 tests / 0 failed
sh gradlew :app:assembleDebug             → BUILD SUCCESSFUL
```

产物:`app/build/outputs/apk/debug/app-debug.apk`(33,470,256 B)

按项目约定,本次只交付数据层与聚合查询接口,**未**真机启动 App、未做截图验证、未清数据;
instrumented 迁移测试(`UsageMigrationDbTest` / `UsageRealDbMigrationTest` / `UsageCompatDbTest`)
未在本机执行,见第 5 节。

## 1. 交付项

| 编号 | 任务 | 状态 | 落点 |
| --- | --- | --- | --- |
| 3-01 | 十进制运算基础设施 | 完成 | `data/pricing/Decimal.kt`(定点文本、DECIMAL128、Double 只在边界转换) |
| 3-02 | 价格规则数据模型 | 完成 | `data/pricing/PriceRule.kt`(`PriceRate` / `PricePeriod` / `PriceRule` / 模型 glob) |
| 3-03 | 匹配引擎 | 完成 | `data/pricing/PriceRuleMatcher.kt`(5 级优先级、冲突检测、非法时区、时段/节假日档位选择) |
| 3-04 | 费用计算引擎 | 完成 | `data/pricing/PriceCalculator.kt`(缓存命中/未命中/输出三路拆分,唯一公式) |
| 3-05 | 计价总入口 + 状态 | 完成 | `data/pricing/PriceEngine.kt`、`PricingStatus.kt`(`MeteringStatus` 与 `PricingStatus` 分离) |
| 3-06 | 配置存储与预设 | 完成 | `PriceRuleConfig.kt`、`PriceRuleJson.kt`、`PriceRuleStore.kt`、`OfficialPresets.kt` |
| 3-07 | 时区/峰谷 | 完成 | `data/pricing/PricingClock.kt`(`TimeZone` + `GregorianCalendar`,minSdk 21 兼容) |
| 3-08 | DB v3 迁移 | 完成 | `data/UsageSchema.kt`、`UsageMigrator.kt`、`UsageDb.kt` |
| 3-09 | 写入链路接入快照 | 完成 | `data/UsageWriter.kt`、`UsageDb.kt`(`UsageLog.record`)、`PriceResolver.kt` |
| 3-10 | 未计量事件 | 完成 | `data/UsageUnmetered.kt` + 表 `usage_unmetered_events` |
| 3-11 | 聚合查询接口 | 完成 | `data/UsageAnalytics.kt`(7 维、覆盖率、明细、重算概览)、`UsageAggregator` |
| 3-12 | 历史重算 | 完成 | `data/UsageRecompute.kt`(只写 `recomputed_*`,旧 `PriceConfigStore.recompute` 已改为委托) |
| 3-13 | 官方预设资源 | 完成 | `app/src/main/assets/price_presets.json`(DeepSeek Flash / V4 Pro 峰谷价) |
| 3-14 | 单元测试 | 完成 | `app/src/test/java/com/reimei/intersect/data/` 14 个类、134 例,全通过 |
| 3-15 | 文档 | 完成 | 本文件 |

## 2. 数据模型与迁移

`UsageSchema.VERSION = 3`。`onCreate` 先建 v1 再逐版迁移,`onUpgrade` 先备份再迁移,降级直接拒绝;
新装与升级后的最终结构一致(由 `UsageMigrationV3Test` 的列集合比对保证)。

v3 新增:

- 价格快照:`price_rule_id` / `price_rule_version` / `price_rule_type` / `price_rule_source` /
  `price_period_id` / `price_period_label` / `price_unit_input` / `price_unit_cache_hit` /
  `price_unit_cache_miss` / `price_unit_output` / `price_unit_tokens` / `price_unit_currency` /
  `price_preset_id` / `price_preset_version`、`price_amount_text`(定点原文);
- 计价上下文:`pricing_time_zone` / `pricing_local_time` / `pricing_status`;
- 计量状态:`metering_status`;
- 重算列:`recomputed_amount` / `recomputed_amount_text` / `recomputed_currency` /
  `recomputed_at` / `recomputed_rule_id`;
- 独立表 `usage_unmetered_events`(未计量事件:没有 usage 的请求、失败、取消、无法计量),
  与 `api_call_logs` 分开,避免未计量请求把「平均花费」拉低;
- 索引:`pricing_status`、`metering_status`、`estimated_currency`、`(provider_id, model_name)`、
  `model_role`、未计量表的时间与状态。

迁移不做 DROP、不重建表;全部走 `ALTER TABLE ... ADD COLUMN`(不写默认值 ⇒ NULL = 显式未知)。

历史回填口径:**未知就留未知**。`pricing_status = unknown`、`metering_status = unknown`、
单价/规则/时区/本地时刻为空或 0、重算列为空;不伪造历史价格或 Token。

## 3. 口径与不变量(测试钉住的部分)

1. **金额只走十进制**:全部 `BigDecimal` + `MathContext.DECIMAL128`;`REAL` 列只在写 v1 兼容列时降级
   Double,不参与任何中间运算。
2. **未估算 ≠ 0 元**:`PricingSnapshot.amount` / `PricingOutcome.originalAmount` 为 `null`,
   `price_amount_text` 为空串;`cost` / `estimated_amount` 的 REAL 列因 v1 的 `NOT NULL` 只能留 0,
   但状态列明确 `unestimated_*`,聚合接口按状态分开统计,不许相加后宣称「本期总花费」。
3. **未计量 ≠ 未估算**:`MeteringStatus`(Token 有没有记下来)与 `PricingStatus`(费用算没算出来)
   两套独立状态,只在 `unknown` 上重合(`UsageAggregatorTest` 用集合交集断言钉死)。
4. **历史费用稳定**:每条流水落库时保存价格快照;用户改价、删规则、官方预设更新都不影响既有行。
   `UsageRecompute` 只写 `recomputed_*`,原始结算列与快照一个字节不动,两套数字可并排看。
5. **匹配不随机**:同优先级多条有效规则返回 `Conflict`(`unestimated_conflict`);非法 IANA 时区返回
   `unestimated_invalid_timezone` 而不退回 GMT;全都不命中才走阶段 1/2 内置参考价兜底
   (`builtin:<model>`),再没有就是 `unestimated_no_rule`。
6. **无汇率不换算**:`FxPolicy.rates` 只放用户明确配置过的汇率;缺汇率时 `estimated_*` 按原币种记,
   汇总按币种分组,绝不乘一个猜出来的汇率。
7. **异常不外溢**:`PriceEngine.price` / `PriceResolver.resolve` / `UsageRecompute.run` /
   `UsageWriter.write` 全部 `runCatching`,任何异常只变成 `unestimated_error` 或 `false`,
   不影响聊天主流程。
8. **峰谷**:`PricePeriod` 用半开区间 `[start, end)`,跨午夜用 `end <= start` 表示;
   DeepSeek 预设只列高峰时段,低峰走 `baseRate`(= 高峰价的一半);节假日不自行推断,需用户手配窗口。

## 4. 官方预设(assets/price_presets.json)

只读参考资料:**必须用户显式「应用」或「复制」后才参与计价**。每档价带 `source_url` 与
`verified_on: 2026-11-29`;官方更新遇到 `userModified` 的规则返回 `SKIPPED_USER_MODIFIED`,不覆盖用户配置。

| 预设 | 币种/单位 | 高峰(周一至周五 09:00–12:00、14:00–18:00) | 空闲(其余时段) |
| --- | --- | --- | --- |
| `deepseek-flash` | CNY / 百万 Token | 命中 0.04 · 未命中 2 · 输出 8 | 命中 0.02 · 未命中 1 · 输出 4 |
| `deepseek-v4-pro` | CNY / 百万 Token | 命中 0.30 · 未命中 9.0 · 输出 27.0 | 命中 0.15 · 未命中 4.5 · 输出 13.5 |

时区 `Asia/Shanghai`。未收录其它服务商:抓不到有效官方价格的服务商不编价(P2 待补)。

## 5. 测试清单

`sh gradlew :app:testDebugUnitTest --offline` → **745 tests / 0 failed / 0 skipped**(模块内全部测试,
含阶段 1/2 存量)。阶段 3 新增部分:

| 测试类 | 例数 | 覆盖点 |
| --- | --- | --- |
| `pricing/PriceCalculatorTest` | 9 | 三路拆分、缓存命中不重复计费、脏数据收敛、单位 Token 换算、定点精度 |
| `pricing/PriceRuleMatcherTest` | 19 | 5 级优先级、冲突检测、非法时区、glob、时段/跨午夜/节假日、规则校验 |
| `pricing/PricingClockTest` | 8 | IANA 时区、星期/分钟、跨午夜、DST 真实偏移、非法 ID 返回 null |
| `pricing/PriceEngineTest` | 15 | 峰谷、周末、时区切换、多币种、快照不可变、未估算金额为 null、异常兜底 |
| `pricing/OfficialPresetsTest` | 6 | 预设解析、应用/复制/恢复、`userModified` 保护、差异比较 |
| `pricing/PriceRuleConfigTest` | 15 | upsert 版本递增、编辑官方规则标记 userModified、删除不影响历史 |
| `UsagePricingSnapshotTest` | 8 | 快照逐字段落列、「未估算不写 0 元」、多币种原值+汇率分列、旧 `cost` 公式逐位一致 |
| `UsageRecomputeTest` | 11 | 用现价重算、算不出留空、冲突、兜底 builtin、峰谷取当前时刻、只读事实列、单条失败不中断整批 |
| `UsageAggregatorTest` | 8 | 7 维切片合并、币种分开累加、未估算不进金额、未计量与未估算分离、覆盖率 0 不为 100% |
| `UsageMigrationV3Test` | 9 | v1→v3 / v2→v3 列集合与默认值、未计量表与索引、降级拒绝、语句幂等 |

回归:`UsageCoverageTest`(8)、`UsageDaysTest`(8)、`UsageMigrationTest`(14)、
`UsageWriterTest`(13)全部通过,阶段 1/2 口径未漂移。

## 6. 明确未做 / 风险

- **未真机跑迁移**:instrumented 测试(`UsageMigrationDbTest`、`UsageRealDbMigrationTest`、
  `UsageCompatDbTest`)需要设备执行环境,本机按约定未安装/未启动 App,因此这部分**未验证**。
  风险:真实用户库(v1/v2)升级只在单元测试层面证明语句正确,设备上首次升级未实测。
- **统计 UI 未重构**(按任务书本阶段范围):价格规则/预设的查看、应用、复制、恢复默认仍只有数据层 API,
  没有页面入口。`UsagePage` 的「保存并重算」已切到新口径(只写 `recomputed_*`),
  提示文案改为「已按现价重算 N 条历史流水(原结算结果保留)」,但**重算结果的展示未接入**。
- **只收录 DeepSeek 预设**:其它服务商缺权威出处,P2 待补。
- **节假日价不自动**:法定节假日需用户手配窗口,软件不推断。
- 未做 `test_coverage` 覆盖率统计(kover 未在本模块接入后的完整跑数),故不报覆盖率数字。
