# P1 前置模型入口 —— 现状审查与实施方案

审查范围:`data/world`(`PreModelEngine` / `WorldProposal` / `PreModelConfig`)、设置体系
(`SettingsPage` 及其子页)、`MainViewModel` 里前置模型的全部调用点、`i18n` 登记与 `MainActivity` 初始化。
结论全部以代码为准,带文件与行号(行号取本轮修改前)。

## 1. 现状审查

### 1.1 已有组件

| 组件 | 文件 | 现状 |
|---|---|---|
| `PreModelEngine.generate/apply` | `data/world/PreModelEngine.kt:150/180` | 开局世界(地点 / 物品 / 气象 / 纪元时间)。失败一律降级为 `Blueprint.degraded`,`Result.success` 不抛 |
| `PreModelEngine.propose` | `data/world/PreModelEngine.kt:234` | 运行中的状态提案。任何失败(`null` / 空串 / 解析不出 / 抛异常)都返回 `null`,调用方什么都不做 |
| `PreModelEngine.proposalPrompt` | `data/world/PreModelEngine.kt:206` | 纯函数 prompt:只许输出 JSON、地点只能取已登记清单 |
| `WorldProposal` / `WorldProposalRules` | `data/world/WorldProposal.kt:18/49` | 提案是**不可变数据**,`parse` 与 `validate` 都是纯函数 |
| `PreModelMode` / `PreModelConfig` | `data/world/PreModelConfig.kt:15/52` | 三档模式(出厂 `Off`)、智能触发间隔、用哪条 API KEY,`SharedPreferences` 落盘 |
| `PreModelTrigger.shouldRun` | `data/world/PreModelConfig.kt:126` | **唯一**的发不发请求判定处,纯函数 |
| `PreModelSettingsPage` | `ui/PreModelSettingsPage.kt:42` | 三档单选 + 间隔档位 + API KEY 选择,改完即生效 |
| 设置入口 | `ui/SettingsPage.kt:137` | 「设置 → 前置模型」,`SlideOverlay` 打开子页 |
| `MainViewModel.maybeRunPreModel` | `MainViewModel.kt:1457` | 回复落地后(`MainViewModel.kt:1222`)按配置决定跑不跑,独立协程 |
| `MainViewModel.commitWorldProposal` | `MainViewModel.kt:1493` | 提案 → `WorldProposalRules.validate` → 只写世界状态 |
| `MainViewModel.initializeWorld` | `MainViewModel.kt:1366` | 开局世界灌入;`PreModelConfig.enabled` 为 false 时直接 `onDone(false)`,一次请求都不发 |

结论:**入口、三模式、默认关闭、降级、提案校验这四件事的骨架本来就在**,本轮是「审查 + 补缺陷 + 补测试」,
没有新增重复体系,也没有重命名任何既有结构。

### 1.2 发现的问题

| 编号 | 严重度 | 问题 | 证据 | 处理 |
|---|---|---|---|---|
| D1 | HIGH | `PreModelConfig.init()` **从未被调用**。内存里的 `mode` 永远停在出厂的 `Off`,用户开过「智能触发 / 每轮分析」在冷启动后一律等于没开;而 prefs 里写着 `smart`,设置页还照样显示成 Off | `MainActivity.kt:51-72` 逐个 `init` 了其它 10 个设置对象,唯独没有它 | 已修:在 `MemoryPromptStore.init` 之后补 `PreModelConfig.init(this)` |
| D2 | HIGH | `proposalPrompt` 用 `take(...)` 取对话**开头**一段,与自身的 KDoc「只取尾部一段」相反。对话一长,模型拿到的是几百轮前的旧场景,提案等于瞎猜 | `PreModelEngine.kt:211` | 已修:改 `takeLast(...)`,并由新测试钉住「开头被丢掉、结尾保留」 |
| D3 | MED | 智能触发只判 `atRound - lastRound >= interval`。删消息 / 回滚让轮数变小后差值为负,永远不达标 —— 智能触发会一直哑到轮数重新爬回上一次的水位 | `PreModelConfig.kt:140` | 已修:补 `atRound <= lastRound` 分支并加注释说明为什么必须写 |
| D4 | MED | i18n 表里 `"关闭" to "Off"` 与用量页的 `"关闭" to "Close"` 是**同一个中文 key**。后者被前者覆盖,英文模式下用量页的关闭按钮变成 "Off" | `EnStrings.kt:568` 与 `:667` | 已修:`Off` 档的中文原文改成「关闭(默认)」,登记 `"关闭(默认)" to "Off (default)"`,恢复 `"关闭" to "Close"` |
| D5 | LOW | `preModelRound`(上次分析水位,按角色存的内存 map)未在删角色时清理,同 id 新角色会继承旧水位 | `MainViewModel.deleteFriend` 清了 `WorldStore` / `SpaceStore` / `SummarySkipStore`,漏了它 | 已修:`deleteFriend` 里补 `preModelRound.remove(user.id)` |
| D6 | MED | 顶栏状态条的词(`濒死` / `极度饥饿` / `未知之地`)与「好感 {0}」**都没登记 i18n**,英文模式下这一行显示中文 | `SemanticMapper` 的十个词在 `EnStrings` 里一条都查不到;`ConversationPage.kt:712` 的 `t("好感 {0}")` 模板未登记 | 已修:`worldLabel` 逐词走 `t()`(地点是用户数据不翻),词表与好感模板全部登记 |
| D7 | — | `initializeWorld`(开局世界)在 UI 上**没有入口**,创建角色流程也不调用它 | `grep initializeWorld` 只有定义、无调用方 | **保持不动**,列入待决定项(见第 5 节) |

### 1.3 与需求逐条对照

| 需求 | 现状 |
|---|---|
| 在现有设置体系中增加前置模型配置入口 | 已有:`SettingsPage.kt:137` → `PreModelSettingsPage`,沿用 `SettingsGroup` / `ChoiceRow` / `SlideOverlay`,没有另起一套页面骨架 |
| 支持关闭 / 智能触发 / 每轮分析三模式 | 已有:`PreModelMode` 三档,单选即生效 |
| 支持模型 / API 配置及必要的触发条件设置 | 已有:API KEY 可指定(默认「跟随会话」,不另抄密钥)、智能触发间隔四档(10/20/30/50) |
| 默认关闭,创建角色时不得自动调用 | 已有:出厂 `Off`;`initializeWorld` 首行即 `if (!PreModelConfig.enabled) return`;创建角色流程不调用它 |
| 调用失败降级,不阻塞主聊天 | 已有:请求在回复落地后的独立协程里,`propose` 吞掉异常返回 `null` |
| 只能输出提案,正式状态必须经程序校验与统一提交 | 已有:提案不可变(`WorldProposal` 只有三个字段,无任何写方法),`commitWorldProposal` 先 `validate` 再经 `WorldStore` 单点落盘 |

## 2. 实施方案(本轮实际执行)

1. **修 D1**:`MainActivity.onCreate` 补 `PreModelConfig.init(this)`,位置紧跟 `MemoryPromptStore.init`,
   保证组合之前内存状态与磁盘一致。
2. **修 D2 / D3**:改 `proposalPrompt` 的取值方向与 `PreModelTrigger` 的间隔判定,均保持纯函数、不加参数。
3. **修 D4**:改 `PreModelMode.Off` 的中文原文并修正翻译表,避免跨页面 key 冲突。
4. **修 D5**:删角色时清前置模型水位。
5. **补测试**(这四件事原本一条测试都没有):
   - `PreModelTriggerTest`(10 例):默认关闭零请求、没 KEY 不发、每轮都发、智能触发首次/满间隔/夹取间隔/轮数回滚、模式名往返、间隔夹取、`Off` 文案独立性。
   - `WorldProposalRulesTest`(14 例):围栏与废话容忍、下划线字段、缺项按零、坏结构 null、已登记地点采纳、未登记/带数字/超长地名丢弃、上限等值取舍、数值夹紧、整份拒绝、`WorldProposal` 上不存在写状态的方法。
   - `PreModelProposalTest`(8 例):prompt 带地点清单与增量上限、无地点时写「(暂无)」、只带尾部、`null` / 空串 / 抛异常 / 坏 JSON 一律降级为 null、正常输出可解析、编造的地名过不了校验。
   - `EnStringsPatternsTest`(2 例):设置页全部文案可翻、`每 N 轮` 规则命中、用量页「关闭」不被抢走。
6. **不动的部分**:`Blueprint` 结构与 `generate/apply` 一行未改;设置页布局、三档文案含义、间隔档位、
   落盘键名(`mode` / `interval_rounds` / `api_key_id`)全部保留,老用户的配置照旧读得出来。

## 3. 修改文件清单

| 文件 | 改动 |
|---|---|
| `app/src/main/java/com/reimei/intersect/MainActivity.kt` | 补 `PreModelConfig.init(this)` 与 import |
| `app/src/main/java/com/reimei/intersect/data/world/PreModelConfig.kt` | `Off` 文案改「关闭(默认)」;`shouldRun` 补轮数回滚分支 |
| `app/src/main/java/com/reimei/intersect/data/world/PreModelEngine.kt` | `proposalPrompt` 由 `take` 改 `takeLast` |
| `app/src/main/java/com/reimei/intersect/MainViewModel.kt` | `deleteFriend` 清 `preModelRound`;`worldLabel` 逐词翻译(地点是用户数据,不翻) |
| `app/src/main/java/com/reimei/intersect/i18n/EnStrings.kt` | 去掉重复的 `"关闭" to "Off"`,登记 `"关闭(默认)"`;登记状态条十个词与 `"好感 {0}"` |
| `app/src/test/java/com/reimei/intersect/data/world/PreModelTriggerTest.kt` | 新增 |
| `app/src/test/java/com/reimei/intersect/data/world/WorldProposalRulesTest.kt` | 新增 |
| `app/src/test/java/com/reimei/intersect/data/world/PreModelProposalTest.kt` | 新增 |
| `app/src/test/java/com/reimei/intersect/i18n/EnStringsPatternsTest.kt` | 新增 3 例(前置模型页全部文案 / 状态条词表与好感模板 / 用量页「关闭」不被抢) |

## 4. 测试与结果

| 需求里的验收项 | 对应测试 |
|---|---|
| 默认关闭时不产生前置模型请求 | `PreModelTriggerTest.出厂关闭时一次请求都不发`、`没有可用 API KEY 时三种模式都不发` |
| 用户启用后按配置触发 | `每轮分析每一轮都发`、`智能触发第一次一定跑`、`智能触发满间隔才跑`、`智能触发用夹取后的间隔判定`、`删消息让轮数变小后智能触发不会哑掉` |
| 调用失败不影响主聊天 | `PreModelProposalTest.没有返回内容时降级为 null`、`请求抛异常时降级为 null 而不是把异常抛给聊天`、`输出无法解析时降级为 null` |
| 前置模型不能直接修改正式状态 | `WorldProposalRulesTest.没登记的地名一律丢掉`、`带阿拉伯数字的地名丢掉`、`超长地名丢掉`、`提案本身没有写状态的能力`、`PreModelProposalTest.提案只有在校验通过后才有可用字段` |

结果:`:app:testDebugUnitTest --offline` **706 例 / 0 失败 / 0 跳过**(本轮新增 37 例,
其中前置模型 32 例、i18n 5 例,原有 669 例全部保持通过);`:app:assembleDebug --offline` 通过。

## 5. 未完成 / 待决定

1. **开局世界(`initializeWorld`)仍然没有 UI 入口**。按需求第 5 条「创建角色时不得自动调用」,
   它继续保持不自动跑;要不要在空间管理器或角色信息页给一个「用前置模型生成开局」的手动按钮,
   属于新交互,需要先定入口位置与文案,本轮不动。
2. **智能触发水位只在内存**(`preModelRound`)。进程重启后 `lastRound == null`,下一次聊天必定跑一次。
   这是有意的取舍(宁可多跑一次也不要漏),若要求跨重启保持,需要落盘 —— 那是新存储,不在本轮范围。
3. **没有 API KEY 时不发请求**这条由 `shouldRun` 的 `hasApiKey` 保证;但「跟随会话」取的是会话当前的
   KEY,若会话没有可用 KEY,智能触发同样不发 —— 界面上没有任何提示,只在黑匣子日志里留痕。
   要不要在设置页显式提示「当前没有可用 KEY」,属于 UI 增补,留待决定。
4. **真机验收未做**(见 P1 真机验收任务)。以上全部结论都是「代码 + JVM 单测」层面成立的,
   没有一个是在真机界面上点出来的。
