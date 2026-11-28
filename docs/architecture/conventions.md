# Intersect 代码约定

本文只写四条已经收口过的公共设施,以及新代码必须怎么接。规范之外的东西(比如某个模块内部
怎么组织)不在这里管 —— 这份文档的用途是防止同一段设施被第四次抄一遍。

自查脚本:`tools/deadcode_scan.py`(顶层零引用声明、未使用 import、未引用资源与文案 key、
14 行窗口的重复块)。脚本发现问题也只输出报告,不阻断构建。

## 1 存储

- Store 的对外形状固定为三个函数:`load(context, id)` / `save(context, id, value)` /
  `remove(context, id)`。角色维度一律是**参数**,不在 Store 里藏"当前角色";
  `InspectDao` 更进一步,接口上就不存在 `all()` 这种无参查询。
- 取 SharedPreferences 只走 `Context.appPrefs(NAME)`(`data/Prefs.kt`),key 的拼接只走
  `PrefKeys.friendScoped(prefix, id)`(前缀直接接 id,中间不加分隔符)。
- 新 Store 禁止手写 `context.getSharedPreferences(...)`。
  - 文件名(`PREFS` 常量)留在各自的 Store 里:它是对外契约,用户数据按文件名存着,不能跟着搬家。
  - 既有例外保持原样:冻结名单里的 `MemoryStore` / `MemoryJobs` / `MemorySummarizer`,
    以及 `ui/` 里直接取 `PREFS_NAME` 的激活流程页。

## 2 HTTP

- 地址归一化只走 `OpenAiProtocol`:用户填的地址可能带首尾空白与尾斜杠,
  `normalize` 负责规整,`chatEndpoint` / `modelsEndpoint` 负责补全路径。
  不要在调用点自己拼 `/chat/completions` 或 `trimEnd('/')`。
- 请求体模板只走 `OpenAiProtocol.singleUserPayload` / `OpenAiProtocol.testPayload`。
  字段名写错编译期看不出来,只有发出去才会被服务端拒绝,所以模板只留一处。
- 协议对象只做纯字符串与 JSON 拼接,不碰 Context、不发请求 —— 这样 JVM 单测能直接覆盖。

## 3 JSON

- 需要 JVM 单测的领域用纯 Kotlin codec(现有实现见 `data/time/MiniJson.kt` 与它的访问器
  `strField` / `longField` / `intField`)。`org.json` 在 JVM 单测里是空实现(`Method ... not mocked`),
  凡是被单测盯着的编解码都不能用它。
- 其余场景(只跑在设备上的读写)用 `org.json`。
- 不引入第三套 JSON 实现。

## 4 文案

- 界面文字必须走 `t()`。界面里写的 `Text("...")` 是 `i18n/Text.kt` 的替身,内部先过 `t()`
  再交给 material 的 `Text`,所以调用点照旧写中文原文即可;`AnnotatedString` 原样透传,不查表。
- 中文原文就是 key:对照表里查不到时原样显示中文,漏翻一处只会露出中文,不会露出占位符。
- 新增中文 key 必须同时进 `i18n/EnStrings.kt` 的 `exact`(整句)或 `patterns`(带变量的句式)。
  带变量的文案在中文与英文里共用 `{0}` / `{1}` 占位符。
- 拼出来的句子(如「规模 A · B · C」)按 ` · ` 拆段各翻各的,不额外建 key。
