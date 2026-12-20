package com.reimei.intersect.i18n

/**
 * 中英对照表。key 是源码里出现的中文原文,value 是英文。
 *
 * 两张表:
 * - [exact]:整句对整句,绝大多数文案都在这里;
 * - [patterns]:带变量的句子(由 ${...} 拼出来,拼完就查不到整句了),用正则取回变量再重排成英文。
 *
 * 新增文案时把中文原样抄进 key,漏抄只会显示中文,不会坏。
 */
internal object EnStrings {
  val exact: Map<String, String> = mapOf(
    // ---- 通用 ----
    "取消" to "Cancel",
    "头像" to "Avatar",
    "返回" to "Back",
    "删除" to "Delete",
    "未命名" to "Untitled",
    "完成" to "Done",
    "当前" to "Current",
    "复制" to "Copy",
    "保存" to "Save",
    "模型" to "Model",
    "备份失败" to "Backup failed",
    "请求体" to "Request body",
    // ---- 附件面板:指令帮助与场景 ----
    "指令帮助" to "Command help",
    "点任意一行,示例就填进输入框" to "Tap a row to put its example into the input box",
    "语法" to "Syntax",
    "场景" to "Scene",
    // ---- 场景面板(原「导演模式」面板) ----
    "导演模式" to "Director mode",
    "时间" to "Time",
    "地点" to "Place",
    "天气" to "Weather",
    "未设定" to "Not set",
    "场景没有变化,没有写时钟" to "Nothing changed; the clock was not updated",
    "时间格式看不懂" to "Could not read that time",
    "时间要写成 2026.5.6 8:22 或 第三纪 +302.5.6 8:22" to
      "Write the time as 2026.5.6 8:22 or Era III +302.5.6 8:22",
    "地点太长" to "Place is too long",
    "天气太长" to "Weather is too long",
    "AI 无权写入时钟:只能给建议,执行必须由导演发起" to
      "the AI may not write to the clock: it can only suggest, the director must execute",
    "已更新场景:" to "Scene updated:",
    // ---- 基准时间(创建角色时的开局时刻,程序设定的) ----
    "基准时间(程序设定的)" to "Base time (set by the program)",
    "基准时间" to "Base time",
    "格式不对" to "Wrong format",
    "看不懂这个时间:年份可带正负号,纪年名不能含数字" to
      "Could not read that time: the year may carry a sign, and the era name may not contain digits",
    "正负号 + 纪年 + 年.月.日 时:分,如 第三纪 +302.5.6 8:22" to
      "Sign + era + year.month.day hour:minute, e.g. Era III +302.5.6 8:22",
    "基准时间是程序设定的开局时刻;改它只改当前的时刻,以前的时间记录不会被动。清空就是回到出厂基准 2026.1.1 8:00。" to
      "The base time is the starting point set by the program. Editing it only changes the current " +
      "moment; earlier time records are left alone. Clearing the field goes back to the factory " +
      "default of 2026.1.1 8:00.",
    // ---- 时间管理器(附录 A:现实 / 架空双模式,按年 / 月 / 日 / 时 / 分分字段填) ----
    "现实" to "Real",
    "架空" to "Fictional",
    "纪年名" to "Era name",
    "年" to "Year",
    "月" to "Month",
    "日" to "Day",
    "时" to "Hour",
    "分" to "Minute",
    "将保存为" to "Will be saved as",
    "现实:公元纪年,按 公元 年 / 月 / 日 / 时 / 分 填写" to
      "Real: AD calendar, filled in as AD year / month / day / hour / minute",
    "架空:填纪年名与 年 / 月 / 日 / 时 / 分" to
      "Fictional: fill in an era name plus year / month / day / hour / minute",
    "自由文本,最多 10 个字;不含数字,不含「公元前」「公元后」" to
      "Free text, at most 10 characters; no digits and no BC or AD words inside the name",
    "负数 = 公元前,如 -200;正数可写 +500 或 500" to
      "Negative = BC, e.g. -200; a positive year may be written +500 or 500",
    "负数 = 该纪年之前,如 -200;正数可写 +500 或 500" to
      "Negative = before that era, e.g. -200; a positive year may be written +500 or 500",
    "纪年名必须填" to "Era name is required",
    "纪年名最多 10 个字" to "Era name may be at most 10 characters",
    "纪年名不能含数字" to "Era name may not contain digits",
    "纪年名不能含「公元前」或「公元后」" to "Era name may not contain the words for BC or AD",
    "年份要填 -9999 到 9999 的整数,可带正负号" to
      "Year must be an integer from -9999 to 9999, optionally signed",
    "月份要填 1 到 12 的整数" to "Month must be an integer from 1 to 12",
    "这一天在这个月里不存在" to "That day does not exist in this month",
    "小时要填 0 到 23 的整数" to "Hour must be an integer from 0 to 23",
    "分钟要填 0 到 59 的整数" to "Minute must be an integer from 0 to 59",
    "基准时间是程序设定的开局时刻;改它只改当前的时刻,以前的时间记录不会被动。现实用公元纪年,架空用自定义纪年;负数年份表示在那之前。" to
      "The base time is the starting point set by the program. Editing it only changes the current " +
      "moment; earlier time records are left alone. Real mode uses the AD calendar, fictional mode " +
      "uses a custom era, and a negative year means before it.",
    // ---- 默认导出路径授权引导(附录 B) ----
    "需要文件访问权限" to "File access permission needed",
    "导出会写到 Download/intersect。请先授予「所有文件访问权限」,回来后再导出一次。" to
      "The export is written to Download/intersect. Please grant All-files access first, then export again.",
    "输出" to "Output",
    "请求失败(原因未知)" to "Request failed (reason unknown)",
    "角色信息" to "Character info",
    "角色代入" to "Avatar-based Role-Play",
    "本体代入" to "Self-insert Role-Play",
    "数据备份" to "Backup",
    "设置" to "Settings",
    // ---- 设置页 / 其二级页 ----
    "语言" to "Language",
    "主题" to "Theme",
    "权限" to "Permissions",
    "文件默认路径" to "Default file path",
    // ---- 调整界面(界面缩放二级页:示例聊天窗口 + 档位滑块) ----
    "调整界面" to "Interface size",
    "界面缩放" to "Interface scale",
    "今天的天气真不错,要不要一起出去走走?" to
      "Nice weather today — want to go for a walk together?",
    "好啊,等我把手上的事做完。" to "Sure, just let me finish what I'm doing.",
    "那我先去楼下等你。" to "Then I'll wait for you downstairs.",
    // ---- 文件默认路径页(导出直接写入该目录,不弹选择器) ----
    "还没拿到「所有文件访问权限」,现在可能浏览不到全部文件夹。" to
      "All-files access is not granted yet, so some folders may not be browsable.",
    "去授权" to "Grant access",
    "当前路径" to "Current path",
    "默认" to "Default",
    "Download(默认)" to "Download (default)",
    "intersect(默认)" to "intersect (default)",
    "没有可写的文件夹" to "No writable folder",
    "选择文件夹" to "Choose a folder",
    "手动输入路径" to "Enter a path",
    "清除设定" to "Clear",
    "已保存到这个文件夹" to "Saved to this folder",
    "已清除设定,导出会直接写进 Download" to
      "Cleared; exports now go straight to Download",
    "已清除设定,导出会直接写进 Download/intersect" to
      "Cleared; exports now go straight to Download/intersect",
    "文件访问授权" to "File access permission",
    "已授权" to "Granted",
    "未授权" to "Not granted",
    "还没有文件访问权限,请先授权" to "File access is not granted yet; please grant it first",
    "这个路径用不了" to "This path cannot be used",
    "上一级" to "Up one level",
    "读取中..." to "Reading...",
    "读取不到这个文件夹,可能是权限不够" to
      "Cannot read this folder; permissions are probably missing",
    "这里没有子文件夹" to "No subfolders here",
    "使用这个文件夹" to "Use this folder",
    "要写完整的绝对路径,比如 /storage/emulated/0/Download/Intersect" to
      "Enter a full absolute path, e.g. /storage/emulated/0/Download/Intersect",
    "路径不能为空" to "The path cannot be empty",
    "路径里有不合法的字符" to "The path contains an illegal character",
    "要写完整的绝对路径,比如 /storage/emulated/0/Download" to
      "Enter a full absolute path, e.g. /storage/emulated/0/Download",
    "不能把整个存储根目录当成保存位置" to "The storage root itself cannot be the save folder",
    "这个路径是一个文件,不是文件夹" to "That path is a file, not a folder",
    "备份文件是明文 .json,不加密。" to "Backup files are plain .json and are not encrypted.",
    "保存位置:" to "Save folder:",
    "版本" to "Version",
    "实验性功能" to "Experimental features",
    "记忆修复" to "Memory repair",
    "记忆修复:全量重建" to "Memory repair: full rebuild",
    "记忆修复:选择角色" to "Memory repair: pick a character",
    "选择角色" to "Pick a character",
    "还没有任何角色。" to "There are no characters yet.",
    "备份并重建" to "Back up and rebuild",
    "重建中..." to "Rebuilding...",
    "恢复" to "Restore",
    // ---- 记忆修复弹窗(全量重建流水线) ----
    "按现有聊天记录重建这个角色的大总结与微总结。请求只在你点下确认之后才会发出;" +
      "聊天记录会发送给所选服务商,费用以服务商计费为准。" to
      "Rebuilds this character's node and micro summaries from the existing chat log. " +
      "No request is sent until you tap confirm; the chat log is sent to the provider you pick, " +
      "and the provider bills you for it.",
    "正在统计聊天记录与现有记忆..." to "Counting chat rounds and existing memories...",
    "读取记忆现状失败:{0}" to "Could not read the current memory state: {0}",
    "现状" to "Current state",
    "对话 {0} 轮;记忆覆盖到第 {1} 轮(落后 {2} 轮);现有微总结 {3} 条、大总结 {4} 条;" +
      "检测到脏大总结 {5} 条。" to
      "{0} rounds of chat; memory covers up to round {1} ({2} rounds behind); " +
      "{3} micro summaries and {4} node summaries; {5} dirty node summaries found.",
    "没有找到这个角色的聊天记录,无法重建。" to "No chat log for this character, nothing to rebuild.",
    "聊天记录里还没有可重建的轮次。" to "The chat log has no rebuildable rounds yet.",
    "这次要做的事" to "What this run does",
    "全量重建第 1-{0} 轮:微总结 {1} 次请求(每 {2} 轮一条)+ 大总结 {3} 次请求" +
      "(每 {4} 条微总结一条),共 {5} 次。" to
      "Rebuild rounds 1-{0}: {1} micro-summary requests (one per {2} rounds) plus " +
      "{3} node-summary requests (one per {4} micro summaries) — {5} calls in total.",
    "输入约 {0} token(估算,不含协议开销),输出上限 {1} token;" +
      "超长原文按轮截断,与实时总结同一口径。" to
      "About {0} input tokens (estimated, protocol overhead excluded) and an output ceiling of " +
      "{1} tokens; oversized text is truncated per round, same rule as live summaries.",
    "选模型与估价(输入按未命中缓存、输出按上限算)" to
      "Pick a model and estimate (input counted as cache misses, output at the ceiling)",
    "约 {0}" to "About {0}",
    "还没有配置 API KEY,先去「我 → API KEY 管理」加一条。" to
      "No API KEY configured yet — add one under Me → API KEY management.",
    "代价与边界" to "Cost and limits",
    "重建成功后会替换这个角色现有的全部微总结与大总结;滚动状态(好感 / 生命 / 饥饿 / 时间 / 地点)保持不变。" +
      "重建前自动把现有记忆备份成文件(保留最近 {0} 份);中途任何一步失败都会中止,库里的记忆原样保留。" to
      "A successful rebuild replaces every micro and node summary of this character; the rolling state " +
      "(affinity / health / hunger / time / place) stays as it is. Existing memories are backed up to a " +
      "file first (the latest {0} are kept); any failing step aborts the run and leaves the database untouched.",
    "备份(可恢复)" to "Backups (restorable)",
    "{0} · {1} 条微总结 / {2} 条大总结" to "{0} · {1} micro summaries / {2} node summaries",
    "{0} · 文件读不出来" to "{0} · file unreadable",
    "正在恢复备份..." to "Restoring the backup...",
    "正在备份现有记忆..." to "Backing up the current memories...",
    "已恢复 {0} 条微总结 + {1} 条大总结" to "Restored {0} micro summaries + {1} node summaries",
    "已恢复 {0} 条微总结 + {1} 条大总结;恢复前的记忆已存为 {2}" to
      "Restored {0} micro summaries + {1} node summaries; the pre-restore memories were saved as {2}",
    "恢复失败:写库出错,记忆未改动" to "Restore failed: the database write errored and memories are unchanged",
    "正在总结记忆,先等它结束再恢复(记忆未改动)" to
      "A summary is still running; restore once it finishes (memories unchanged)",
    "要恢复这份备份吗" to "Restore this backup?",
    "恢复会把当前记忆整个换成这份备份(微总结 ×{0} / 大总结 ×{1} / 滚动状态)。" +
      "恢复前会先把当前记忆另存一份备份,点错了还能再恢复回来。" to
      "Restoring replaces the current memories with this backup ({0} micro summaries, {1} node summaries, " +
      "and the rolling state). The current memories are backed up first, so a wrong tap can be undone.",
    "恢复这份备份" to "Restore this backup",
    "微总结 第 {0}-{1} 轮" to "Micro summary, rounds {0}-{1}",
    "大总结 第 {0}-{1} 轮" to "Node summary, rounds {0}-{1}",
    "{0}({1}/{2})" to "{0} ({1}/{2})",
    "已重建 {0} 条微总结 + {1} 条大总结(调用 {2} 次,用量 {3} + {4} token)。备份:{5}" to
      "Rebuilt {0} micro summaries + {1} node summaries ({2} calls, {3} + {4} tokens). Backup: {5}",
    "重建失败:{0}" to "Rebuild failed: {0}",
    "进度条只是示意:修复要发几十次请求,真实进度看上面的计数,长会话可能要几分钟。" to
      "The progress bar is only an indication: a repair sends dozens of requests, so read the counter " +
      "above for real progress. Long chats can take several minutes.",
    // ---- 记忆修复:失败与拒绝的文案(数据层只给种类,句子在这里拼) ----
    "已有总结在跑,记忆修复没有开始(记忆未改动);等它结束再点一次" to
      "A summary is already running, so the memory repair did not start (memories unchanged); " +
      "tap again once it finishes",
    "备份失败,未开始重建:{0}(记忆未改动)" to
      "Backup failed, the rebuild did not start: {0} (memories unchanged)",
    "备份写盘失败,未开始重建:{0}(记忆未改动)" to
      "Could not write the backup file, the rebuild did not start: {0} (memories unchanged)",
    "重建期间聊天记录变了(新增 / 删除 / 回滚),已中止,记忆未改动" to
      "The chat log changed during the rebuild (added / deleted / rolled back); aborted, memories unchanged",
    "第 {0}-{1} 轮重建失败:{2};已中止,记忆未改动" to
      "Rebuilding rounds {0}-{1} failed: {2}; aborted, memories unchanged",
    "第 {0}-{1} 轮返回的正文不可用(清洗后汉字不足 {2} 个),已中止,记忆未改动" to
      "The text returned for rounds {0}-{1} is unusable (fewer than {2} Chinese characters left " +
      "after cleanup); aborted, memories unchanged",
    "第 {0}-{1} 轮的大总结失败:{2};已中止,记忆未改动" to
      "The node summary for rounds {0}-{1} failed: {2}; aborted, memories unchanged",
    "第 {0}-{1} 轮的大总结不可用(清洗后汉字不足 {2} 个),已中止,记忆未改动" to
      "The node summary for rounds {0}-{1} is unusable (fewer than {2} Chinese characters left " +
      "after cleanup); aborted, memories unchanged",
    "写库失败,记忆未改动:{0}" to "Writing the database failed, memories unchanged: {0}",
    "没有可重建的内容" to "There is nothing to rebuild",
    "API KEY、模型名或接口地址无效" to "The API KEY, model name or endpoint is invalid",
    "仅支持 HTTPS,以保护 API KEY 和聊天记录不被明文泄露" to
      "Only HTTPS is supported, so the API KEY and chat log are never sent in plain text",
    "模型返回不完整或不是约定的 JSON,已作废" to
      "The model returned an incomplete or unexpected JSON payload; discarded",
    "分析中..." to "Analyzing...",
    "落后 {0} 轮 · 脏 {1} 条" to "{0} rounds behind · {1} dirty",
    "脏大总结 {0} 条" to "{0} dirty node summaries",
    "落后 {0} 轮" to "{0} rounds behind",
    "已同步 · 共 {0} 轮" to "In sync · {0} rounds",
    "动态触卡" to "Dynamic touch cards",
    "表情包" to "Stickers",
    "人物管理器" to "Character manager",
    "调试模式" to "Debug mode",
    "反馈" to "Feedback",
    "日志报告" to "Log report",
    "待开发" to "Coming soon",
    "后台常驻" to "Keep running in background",
    "无法读取这张图片,请换一张试试" to "Could not read this image, try another one",
    "昵称" to "Nickname",
    "签名" to "Signature",
    "添加 API KEY" to "Add API KEY",
    "名称" to "Name",
    "选择模型" to "Choose a model",
    "无法读取" to "Cannot read",
    "未知错误" to "Unknown error",
    "角色身份" to "Character identity",
    "聊天信息" to "Chat info",
    "我" to "Me",
    "未填写模型" to "No model set",
    "报文" to "Raw payload",
    "通讯录" to "Contacts",
    "开发者" to "Developer",
    "保存失败" to "Save failed",
    "还没有调用记录" to "No usage yet",
    "范围分析" to "Range analysis",
    "已经开启电池无限制了吗?" to "Is battery usage already unrestricted?",
    "已开启" to "Enabled",
    "还没开启" to "Not yet",
    "仍然进入" to "Enter anyway",
    "继续授权" to "Continue granting",
    "开源协议及隐私政策" to "Privacy Policy & Licenses",
    "开启必要权限" to "Grant required permissions",
    "已完成全部授权" to "All permissions granted",
    "可稍后再授权" to "You can grant these later",
    "继续" to "Continue",
    "请先完成授权" to "Please grant permissions first",
    "访问所有文件" to "All files access",
    "读写手机中的图片、视频与文档" to "Read and write images, videos and documents on this device",
    "电池无限制" to "Unrestricted battery",
    "后台常驻,避免被系统省电策略清理" to "Stay in background so the system power saver does not kill the app",
    "自启动" to "Auto start",
    "开机或被清理后台后能自动恢复" to "Recover automatically after a reboot or being killed",
    "信息通知" to "Notifications",
    "收到新消息时及时提醒" to "Get notified as soon as new messages arrive",
    "未开启" to "Off",
    "已设置" to "Set",
    "应用通知管理" to "App notification settings",
    "千问 Qwen" to "Qwen",
    "小米 MiMo" to "Xiaomi MiMo",
    "已取消" to "Cancelled",
    "请仅回复数字1" to "Reply with the number 1 only",
    "接口地址不要带 ? 或 # 参数,请只填到 /v1 这一级" to
      "Do not put ? or # parameters in the endpoint; enter it up to the /v1 level only",
    "该地址" to "That address",

    // ---- 备份(明文 .json,不加密) ----
    "无法写入所选位置" to "Cannot write to the selected location",
    "写入后文件仍是空的" to "The file is still empty after writing",
    "无法读取所选文件" to "Cannot read the selected file",
    "聊天记录" to "Chat history",
    "合并" to "Merge",
    "覆盖" to "Replace",
    "这不是有效的备份文件:内容不是 JSON" to "Not a valid backup file: the content is not JSON",
    "这不是 intersect 的备份文件" to "This is not an intersect backup file",
    "备份文件缺少版本号" to "The backup file has no version number",
    "备份文件由更新版本的应用生成,请先升级应用" to
      "This backup was created by a newer version of the app; please update the app first",
    "这是旧版 .ibk 备份,新版不再支持;请用旧版本应用恢复后重新导出 .json" to
      "This is an old .ibk backup, which is no longer supported; restore it with the previous " +
      "version of the app and export a .json again",
    "备份内容与文件头不一致" to "The backup content does not match its header",
    "未知时间" to "Unknown time",
    "没有可恢复的内容" to "Nothing to restore",
    "Base64 长度不合法" to "Invalid Base64 length",

    // ---- 对话 / 请求 ----
    "你是" to "You are",
    "对方" to "the other party",
    "。身份:" to ". Identity: ",
    "。性格:" to ". Personality: ",
    "还没有注册 API KEY,先去「我 → API KEY 管理」添加一条" to
      "No API KEY registered yet; add one under 「Me → API KEY」 first",
    "这条 API KEY 没有填模型名,先在 API KEY 里选一个模型" to
      "This API KEY has no model; pick one in the API KEY first",
    "这条 API KEY 的接口地址不对,要以 http:// 或 https:// 开头" to
      "This API KEY's endpoint is invalid; it must start with http:// or https://",
    "这条 API KEY 没有填 KEY" to "This API KEY has no key",
    "没有可以发送的内容" to "Nothing to send",
    "未设置模型" to "No model set",
    "intersect日志" to "intersect log",
    "没有可写的外部目录" to "No writable external directory",
    "API KEY管理" to "API KEYs",
    "API KEY 管理" to "API KEYs",
    "Token统计" to "Token usage",
    "支持开发者" to "Support the developer",
    // ---- 支持开发者页 ----
    "作者头像" to "Author avatar",
    "开源仓库" to "GitHub repository",
    "QQ 邮箱" to "QQ mail",
    "抖音" to "Douyin",
    "intersect 作者 · 欢迎来仓库看看" to "Author of intersect · drop by the repository",
    "点击任一项会在浏览器或对应的应用里打开" to
      "Tap any item to open it in your browser or the matching app",
    "隐私政策" to "Privacy Policy & Licenses",
    "撤销授权" to "Revoke consent",
    "清空本机记录的同意状态并退出应用,不会删除任何数据;下次打开需重新同意本协议" to
      "Clear the consent recorded on this device and exit. No data is deleted; you will need to accept this agreement again next time",
    "确认撤销授权?" to "Revoke consent?",
    "撤销后应用会立即退出,不会删除你的角色、聊天记录或 API KEY。下次打开需要重新阅读并同意本协议才能进入。" to
      "The app will close right away. Your characters, chats and API KEYs are kept; next time you open the app you must read and accept this agreement again",
    "撤销并退出" to "Revoke and exit",
    "用户9527" to "User9527",
    "平行宇宙没有交点......" to "Parallel universes never intersect...",
    "没有可写的目录" to "No writable directory",

    // ---- 用量统计 ----
    "全部" to "All",
    "密钥组" to "Key group",
    "聊天窗口" to "Chat",
    "每日" to "Daily",
    "每周" to "Weekly",
    "累计" to "Cumulative",
    "全部时间" to "All time",
    "在线" to "Online",
    "忙碌" to "Busy",
    "勿扰" to "Do not disturb",
    "离开" to "Away",
    "摸鱼中" to "Slacking off",
    "工作中" to "Working",
    "学习中" to "Studying",
    "通勤中" to "Commuting",
    "运动中" to "Working out",
    "休息中" to "Resting",
    "听歌中" to "Listening to music",
    "想聊天" to "Up for a chat",
    "保持应用在后台运行" to "Keep the app running in the background",
    "intersect 正在后台运行" to "intersect is running in the background",
    "保持在线,及时接收消息" to "Stay online and receive messages promptly",

    // ---- 角色 / 资料 ----
    "添加角色" to "Add character",
    "还没有添加 API KEY" to "No API KEY added yet",
    "先在上面的「模型」里选一个再测试" to "Choose a model above before testing",
    "先把 URL 填成 http:// 或 https:// 开头" to "First make the URL start with http:// or https://",
    "先把 KEY 填好" to "Fill in the KEY first",
    "接口没有返回模型" to "The endpoint returned no models",
    "修改 API KEY" to "Edit API KEY",
    "必须以 http:// 或 https:// 开头" to "Must start with http:// or https://",
    "删除这条 API KEY" to "Delete this API KEY",
    "删除这条 API KEY?" to "Delete this API KEY?",
    "删除后无法恢复,使用它的对话将无法调用服务。" to
      "This cannot be undone; chats using it will no longer be able to call the service.",
    "测试连接" to "Test connection",
    "测试中..." to "Testing...",
    "测试成功" to "Test succeeded",
    "失败" to "Failed",
    "选择或填写模型" to "Pick or enter a model",
    "隐藏" to "Hide",
    "显示" to "Show",
    "拉取模型" to "Fetch models",
    "使用填写的模型" to "Use the entered model",
    "导出未完成" to "Export not finished",
    "已经选好位置,但待写入的备份找不到了。\n\n请重新点一次「导出」。" to
      "A location was chosen, but the pending backup is gone.\n\nPlease tap 「Export」 again.",
    "导出完成" to "Export complete",
    "无法打开该文件" to "Cannot open that file",
    "它可能不是本应用的备份文件" to "It is probably not a backup file of this app",
    "打不开文件选择器" to "Cannot open the file picker",
    "无法打开文件选择器" to "Cannot open the file picker",
    "导出" to "Export",
    "导入" to "Import",
    "正在导出..." to "Exporting...",
    "导出失败" to "Export failed",
    "好" to "OK",
    "备份文件不合法" to "Invalid backup file",
    "恢复失败" to "Restore failed",
    "恢复方式" to "Restore mode",
    "正在恢复..." to "Restoring...",
    "已删除" to "Deleted",
    "导出时由你选择保存位置,文件是可直接打开的 .json。" to
      "You choose where to save it; the file is a .json you can open directly.",
    "备份文件是明文 .json,不加密,导出时由你选择保存位置。" to
      "Backup files are plain .json and are not encrypted. You choose where to save them.",
    "角色卡" to "Characters",
    "按角色导出,记忆随聊天记录一起带走" to
      "Exported per character; memory travels with the chat history",
    "备份与恢复角色卡配置" to "Back up and restore character profiles",
    "跨配置备份与恢复,保持思维链一致" to
      "Back up and restore across setups, keeping the reasoning chain consistent",
    "模型配置" to "Model settings",
    "没有内容" to "Nothing",
    "软件备份" to "Full backup",
    "把本机全部数据打成一份,换机时用" to
      "Pack all data on this device into one file, for moving to a new phone",
    "还会带上你自己的头像、昵称、签名与在线状态。" to
      "It also carries your own avatar, name, signature and status.",
    "你的个人资料" to "your profile",
    "个人资料已恢复" to "Profile restored",
    "合并:保留本机全部数据,只补充备份里多出来的角色、消息与配置;你自己的头像、昵称、签名与在线状态会换成备份里的" to
      "Merge: keep all data on this device and only add the extra characters, messages and settings from the backup; " +
      "your own avatar, name, signature and status are replaced by the backup",
    "覆盖:本机的角色卡、聊天记录(含记忆)与模型配置会被备份内容整份替换;你自己的头像、昵称、签名与在线状态也会换成备份里的" to
      "Replace: characters, chat history (including memory) and model settings on this device are replaced by the backup; " +
      "your own avatar, name, signature and status are replaced too",
    "合并:保留本机全部数据,只补充备份里多出来的角色、消息与配置;你自己的头像、昵称、签名与在线状态会换成备份里的。覆盖模式也不会清空本机用量。本机调用流水或未计量事件非空时跳过用量恢复;仅前台采样非空时保留采样并恢复用量。备份缺少用量时保留本机数据" to
      "Merge: keep local data and add extra characters, messages and settings from the backup; your avatar, name, signature and status are replaced by the backup. " +
      "Even Replace mode does not clear local usage. Usage restoration is skipped if local call logs or unmetered events exist; if only foreground samples exist, those samples are kept and usage is restored. Local data is kept if the backup lacks usage.",
    "覆盖:本机的角色卡、聊天记录(含记忆)与模型配置会被备份内容整份替换;你自己的头像、昵称、签名与在线状态也会换成备份里的。覆盖模式也不会清空本机用量。本机调用流水或未计量事件非空时跳过用量恢复;仅前台采样非空时保留采样并恢复用量。备份缺少用量时保留本机数据" to
      "Replace: local characters, chat history (including memory) and model settings are replaced by the backup; your avatar, name, signature and status are replaced too. " +
      "Even Replace mode does not clear local usage. Usage restoration is skipped if local call logs or unmetered events exist; if only foreground samples exist, those samples are kept and usage is restored. Local data is kept if the backup lacks usage.",
    "用量记录读取失败,此备份不包含用量记录" to "Could not read usage records; this backup does not contain them",
    "用量记录未包含在备份中,已保留本机数据" to "Usage records are not included in the backup; local data was kept",
    "用量库版本不兼容" to "Incompatible usage database version",
    "用量记录字段数不匹配" to "Usage record field count does not match",
    "用量字段编码必须是字符串" to "Usage field encoding must be a string",
    "用量字段编码无效" to "Invalid usage field encoding",
    "用量整数字段无效" to "Invalid usage integer field",
    "用量浮点字段无效" to "Invalid usage floating-point field",
    "用量二进制字段无效" to "Invalid usage binary field",
    "未知用量字段类型" to "Unknown usage field type",
    // P0 —— 调价倒计时
    "新价格即将生效" to "A new price takes effect soon",
    // P1 —— memory.db 备份与恢复
    "记忆数据库未包含在备份中,已保留本机数据" to
      "Memory database is not included in the backup; local data was kept",
    "这不是记忆数据库快照" to "This is not a memory database snapshot",
    "记忆数据库快照版本不兼容" to "Memory database snapshot version is incompatible",
    "记忆记录字段数不匹配" to "Memory record field count does not match",
    "记忆字段编码必须是字符串" to "Memory field encoding must be a string",
    "记忆字段编码无效" to "Invalid memory field encoding",
    "记忆整数字段无效" to "Invalid memory integer field",
    "记忆浮点字段无效" to "Invalid memory floating-point field",
    "记忆二进制字段无效" to "Invalid memory binary field",
    "未知记忆字段类型" to "Unknown memory field type",
    // P0 —— JSON 账单
    "这不是账单文件" to "This is not a billing bill file",
    "账单版本不兼容" to "Bill version is incompatible",
    "账单缺少价格规则" to "The bill has no price rules",
    "备份与恢复所有模型设置,包括 API 密钥和参数" to
      "Back up and restore every model setting, including the API key and parameters",
    "合并:保留本机已有角色,补充备份里多出来的;同 id 的角色以备份为准" to
      "Merge: keep the characters on this device and add the extra ones from the backup; " +
      "a character with the same id follows the backup",
    "覆盖:本机多出来的角色会被清掉,只留备份里的角色卡" to
      "Replace: characters that exist only on this device are removed, leaving only the backup",
    "合并:保留本机会话,只补充备份里多出来的消息;本机还没总结过记忆的角色会补上备份里的记忆" to
      "Merge: keep the chats on this device and only add the messages found in the backup; " +
        "characters whose memory is still empty here get the memory from the backup",
    "覆盖:本机多出来的会话会被清掉,只留备份里的聊天记录;备份里没带记忆的会话,本机记忆也会清掉" to
      "Replace: chats that exist only on this device are removed, leaving only the backup; " +
        "chats whose backup carries no memory also lose their memory here",
    "合并:只补本机还没有记忆的角色,已有记忆保持不动" to
      "Merge: only fill in characters that have no memory on this device; existing memory is kept",
    "覆盖:本机所有角色的记忆都会被替换成备份里的内容" to
      "Replace: every character's memory on this device is replaced by the backup",
    "合并:保留本机配置,补充备份里多出来的;同 id 的配置以备份为准" to
      "Merge: keep the settings on this device and add the extra ones from the backup; " +
      "a setting with the same id follows the backup",
    "覆盖:本机多出来的配置会被清掉,只留备份里的模型配置" to
      "Replace: settings that exist only on this device are removed, leaving only the backup",
    "记忆库" to "Memory",
    "即时记忆 / 引导线索 / 长期记忆" to "Immediate memory / Clues / Long-term memory",
    "即时记忆层" to "Immediate memory",
    "引导线索层" to "Clue layer",
    "长期记忆层" to "Long-term memory",
    "还没有引导线索" to "No clues yet",
    "即将上线" to "Coming soon",
    "记忆设置" to "Memory settings",
    "通讯录里还没有角色:先添加角色再来调长度上限;提示词是全局的,现在就能改。" to
      "No characters yet: add one to change the length cap; the prompt is global and can be edited now.",
    "控制台" to "Console",
    "危险操作" to "Danger zone",
    "这里调的是记忆总结的行为(提示词 / 长度上限);记忆库页只展示总结出来的数据。" to
      "This page tunes how summaries are produced (prompt / length cap); the memory page only shows the data.",
    "把选中目标的全部总结、错误日志都删掉(滑块值与当前进度保留),删除后无法恢复。" to
      "Deletes every summary and error log of the selected target (the slider value and progress are kept); " +
        "this cannot be undone.",
    "清空这些记忆?" to "Clear this memory?",
    "只作用于旧版归档总结;新记忆库的总结固定用内置模板。" to
      "Only affects the legacy archive summaries; summaries in the new memory store always use the built-in template.",
    "把每段记忆按发生时间排成一条线,方便按时间回看角色经历过什么。" to
      "Lines every memory up by the time it happened, so you can look back at what the character has been through.",
    "把反复出现的人、地点与约定沉淀成长期设定,不必每次都从总结里推断。" to
      "Distills recurring people, places and promises into long-term settings instead of inferring them from summaries.",
    "总结长度上限" to "Max summary length",
    "每 20 轮对话自动总结一次;这是长度上限,实际长度在 250 token 到该值之间按内容浮动。" to
      "Summarizes automatically every 20 rounds; this is the length cap, and the actual length lands between " +
        "250 tokens and the cap depending on the content.",
    "重试" to "Retry",
    "还没有即时记忆" to "No immediate memory yet",
    "每聊完 20 轮会自动总结一次,总结之后这些轮的原文不再发给模型,只发总结。" to
      "Every 20 rounds are summarized automatically; after that those rounds are no longer sent verbatim, only the summary is.",
    "开发者面板" to "Developer panel",
    "当前轮数" to "Rounds so far",
    "距下次总结" to "Rounds until next summary",
    "上次总结时间" to "Last summary",
    "手动触发总结" to "Summarize now",
    "还没有发过请求。下面是按现在的总结算出来的记忆块(下一轮会注入这一份):" to
      "No request sent yet. Below is the memory block built from the current summaries (it will be injected next round):",
    "上一轮请求里没有记忆块(那时还没有总结):system 仍带着记忆使用规则,记忆块整块省略。" to
      "The last request had no memory block (there was no summary yet); the system prompt still carried the memory rules.",
    "清空即时记忆" to "Clear immediate memory",
    "这一层里的全部总结、错误日志都会删掉(滑块值与当前进度保留),删除后无法恢复;之后新聊的轮次从头开始攒。" to
      "All summaries and the error log in this layer are deleted (slider value and current progress are kept). This cannot be undone; new rounds start counting from scratch.",
    "错误日志" to "Error log",
    "注入格式:system(角色卡 + 记忆规则) → 未总结原文 → 一条独立的记忆块 → 当前输入。" to
      "Injection order: system (character card + memory rules) → raw unsummarized history → a separate memory block → current input.",
    "还没有可以总结的轮次" to "No rounds to summarize yet",
    "空间管理器" to "Space manager",
    "全选" to "Select all",
    "取消全选" to "Deselect all",
    "回滚" to "Roll back",
    "确认回滚" to "Confirm rollback",
    "将删除此消息之后的所有消息。此操作不可撤销,确定继续吗?" to
      "All messages after this one will be deleted. This cannot be undone. Continue?",
    "退出多选" to "Exit multi-select",
    "自定义总结提示词" to "Custom summary prompt",
    "当前:自定义" to "Current: custom",
    "当前:内置模板" to "Current: built-in template",
    "打开后可以把总结请求的 system 换成自己写的一段(比如要求按时间线写、保留情绪变化)。" to
      "Turn this on to replace the summary request's system prompt with your own (e.g. write along a timeline, keep emotional shifts).",
    "已改用自定义提示词" to "Now using the custom prompt",
    "已回到内置模板" to "Back to the built-in template",
    "恢复默认" to "Restore default",
    "已恢复内置模板" to "Built-in template restored",
    "已保存,下次总结生效" to "Saved; takes effect on the next summary",
    "只影响这个角色的记忆,其他角色各自独立。" to
      "Only affects this character's memory; every other character keeps its own settings.",
    "只对这个角色生效(其他角色各自独立)。" to
      "Applies to this character only (every other character keeps its own).",
    "清空这个角色的即时记忆" to "Clear this character's immediate memory",
    "只清这个角色:总结与错误日志全删(滑块值与当前进度保留),删除后无法恢复。" to
      "Clears this character only: every summary and error log is deleted (the slider value and current progress " +
        "are kept). This cannot be undone.",
    "已清空,之后新聊的轮次从头开始攒" to
      "Cleared; rounds from now on will be collected from scratch",
    "总结提示词" to "Summary prompt",
    "自定义" to "Custom",
    "内置模板" to "Built-in template",
    "物品管理器" to "Inventory",
    // ---- 空间管理器页 ----
    "当前地点" to "Current place",
    "还没有设定" to "Not set",
    "还没有登记空间" to "No spaces registered yet",
    "对话里用 <*地点名> 改地点时会自动登记,也可以在这里先建好" to
      "Using <*place> in a chat registers it automatically; you can also create one here first",
    "添加空间" to "Add space",
    "随行" to "Party",
    "描述" to "Description",
    "可留空,记一句这个空间的样子" to "Optional — one line about what this place looks like",
    "删除这个空间?" to "Delete this space?",
    "已有同名空间" to "A space with this name already exists",
    "只把它从清单里移除,当前地点不会跟着改;要换地点点清单里的另一行。" to
      "This only removes it from the list; the current place stays as is. Tap another row to move there.",
    "地点清单 · 设为当前地点 · 随行人数" to "Place list · set current place · follower count",
    "时间管理器" to "Time manager",
    "世界观" to "Worldview",
    "背景" to "Background",
    "法则体系" to "Laws",
    "势力分布" to "Factions",
    "经济架构" to "Economy",
    "历史与重大事件" to "History & major events",
    "还没填写 · 法则体系 / 势力分布 / 经济架构 / 历史与重大事件" to
      "Not filled in yet · Laws / Factions / Economy / History & major events",
    "可留空,比如:这个世界没有神,一切力量都要以记忆为代价" to
      "Optional, e.g. there are no gods here; every power has to be paid for with memory",
    "可留空,比如:北境军府与商会联盟对峙,教团在两方之间卖消息" to
      "Optional, e.g. the northern garrison faces off against the merchant league, while the order sells word between them",
    "可留空,比如:以盐为硬通货,长途贸易全走河运,税按船算" to
      "Optional, e.g. salt is hard currency, long-distance trade goes by river, taxes are counted per boat",
    "可留空,比如:十七年前的断河之战之后,旧王族再没出现过" to
      "Optional, e.g. the old royal line has not been seen since the Battle of the Broken River seventeen years ago",
    "可留空,比如:出身铁匠铺,十六岁进城当学徒,如今欠着一笔还不上的债" to
      "Optional, e.g. raised in a smithy, apprenticed in the city at sixteen, now carrying a debt that cannot be repaid",
    "创建后可用" to "Available once created",
    "点选后进入该模式的功能页,完成后按最后进入的模式创建" to
      "Tap a mode to open its feature page; the last one you enter is what gets created",
    "扮演模式" to "Role-playing mode",
    "填写这个角色的来历与处境(可留空)" to "Where this character comes from and where they stand (optional)",
    "这四项只在本机记录,不会发给模型;你的每一次对话仍只带名称、身份与性格。" to
      "These four fields stay on this device and are not sent to the model; each request still carries only name, identity and personality.",
    "只在本机记录,不会发给模型。" to "Kept on this device only; not sent to the model.",
    "名称、性格、身份都已填写" to "Name, personality and identity are all filled in",
    "开发中" to "In development",
    "不能为空" to "Cannot be empty",
    "性格" to "Personality",
    "可留空,比如:说话简短直接,偶尔吐槽,不喜欢寒暄" to
      "Optional, e.g. speaks briefly and directly, occasionally snarky, dislikes small talk",
    "身份" to "Identity",
    "可留空,比如:本软件的向导,负责带新用户上手" to
      "Optional, e.g. a guide of this app who helps new users get started",
    "查询聊天记录" to "Search chat history",
    "输入关键词" to "Enter a keyword",
    "删除该好友" to "Delete this contact",
    "删除好友" to "Delete contact",
    "会同时清除与该好友的聊天记录,且无法恢复。" to
      "The chat history with this contact will be deleted too, and cannot be recovered.",
    "还没有注册 API KEY" to "No API KEY registered yet",
    " · 跟随默认" to " · Follow default",
    "跟随默认" to "Follow default",
    "删除聊天记录" to "Delete chat history",
    "这条消息将被删除,且无法恢复。" to "This message will be deleted and cannot be recovered.",
    "还没有聊天记录,打个招呼吧" to "No messages yet — say hi",
    "对方正在输入..." to "Typing...",
    "知道了" to "Got it",
    "附件" to "Attach",
    "全部显示" to "Show all",
    "收起全部" to "Hide all",
    "发送" to "Send",
    "多选" to "Select",
    "已选择" to "Selected",
    "开发者控制台" to "Developer console",
    "error: 没有可用的 API KEY" to "error: no API KEY available",
    "(没有响应体)" to "(no response body)",
    "日志" to "Log",
    "正在请求..." to "Requesting...",
    "清空" to "Clear",
    "还没有请求" to "No requests yet",
    "响应" to "Response",
    "重置默认" to "Reset to default",
    "URL 必须以 http:// 或 https:// 开头" to "The URL must start with http:// or https://",
    "请求体不是合法的 JSON 对象" to "The request body is not a valid JSON object",
    "请求体里缺少 model 字段" to "The request body has no model field",
    "裁切图片" to "Crop image",
    "处理中" to "Processing",
    "确定" to "OK",
    "更多" to "More",
    "+ 状态" to "+ Status",
    "选择状态" to "Choose a status",
    "清除状态" to "Clear status",
    "功能开发中" to "Coming soon",
    "添加" to "Add",
    "朋友" to "Friend",
    "个人资料" to "Profile",
    "还没有聊天记录" to "No messages yet",
    "这里还没有可以导出的内容。" to "Nothing to export here yet.",

    // ---- 设置 ----
    "界面语言" to "Language",
    "跟随系统" to "Follow system",
    "切换界面语言" to "Change interface language",
    "浅色模式" to "Light mode",
    "深色模式" to "Dark mode",
    "外观" to "Appearance",
    "开发者模式" to "Developer mode",
    "从最近任务隐藏" to "Hide from recent tasks",
    "聊天" to "Chat",

    // ---- 用量页 ----
    "不足 1 分钟" to "Less than a minute",
    "趋势" to "Trend",
    "Token 使用统计" to "Token usage",
    "保存中" to "Saving",
    "已保存到本地" to "Saved locally",
    "关闭" to "Close",
    "复制路径" to "Copy path",
    "周期总览" to "Period overview",
    "总费用" to "Total cost",
    "峰值 Token" to "Peak tokens",
    "总请求次数" to "Total requests",
    "缓存率" to "Cache rate",
    "活跃记录" to "Activity",
    "Token 构成" to "Token breakdown",
    "缓存读取" to "Cache read",
    "未缓存输入" to "Uncached input",
    "模型累计" to "By model",
    "(未知模型)" to "(unknown model)",
    "趋势分析" to "Trend analysis",
    "配置详情" to "Configuration details",
    "收起" to "Collapse",
    "展开" to "Expand",
    "这个范围内没有调用记录" to "No usage in this range",
    "统计设置" to "Statistics settings",
    "总计币种" to "Total currency",
    "汇率设置" to "Exchange rate",
    "已手动设置" to "Set manually",
    "模型单价" to "Model prices",
    "每百万 token" to "Per million tokens",
    "正在统计..." to "Aggregating...",
    "还没有消耗记录" to "No usage recorded yet",
    "清除筛选条件" to "Clear filters",
    "费用" to "Cost",
    "请求" to "Requests",
    "统计范围" to "Range",
    "单价设置" to "Price settings",
    "美元汇率" to "USD exchange rate",
    "元" to "CNY",
    "$/百万" to "$/1M",
    "¥/百万" to "¥/1M",
    "输入" to "Input",
    "缓存读" to "Cache read",
    "保存时重算历史费用" to "Recalculate past costs on save",
    "全部范围" to "All ranges",
    "简介" to "Description",
    "添加物品" to "Add item",
    "还没有添加物品" to "No items added yet",
    "删除这件物品?" to "Delete this item?",
    "删除后无法恢复。" to "Cannot be recovered after deletion.",
    "登记物品,对话提到名称时自动补充简介" to "Register items; their descriptions are filled in when mentioned",
    "可留空,补充这件物品的说明" to "Optional, describe this item",

    // ---- 记忆库 / 开发者控制台(补充) ----
    "控制台角色模式" to "Console character mode",
    "模式" to "Mode",
    "本次请求体" to "This request",
    "报文不是合法的 JSON 对象" to "The payload is not a valid JSON object",
    "未命名角色" to "Unnamed character",
    "还没有填写角色设定" to "No character prompt yet",
    "这就是这一轮真正要发出去的报文,可以逐字改:再点「发送」才发出,点「取消」则整轮作废(原文回填输入框)。改动不写回「请求体」配置。" to
      "This is the exact payload for this round. Edit it word by word if you like: tap Send again to send it, " +
      "or Cancel to discard the whole round (the original text goes back to the input box). " +
      "Edits are not written back to the Request body configuration.",
    "角色设定在「角色」页填写,发送时会作为一条 system 消息插到最前面;这里只放请求体本身。" +
      "模型与两个开关也是改这份请求体,改完点下面的「保存」才落盘。" to
      "The character prompt is set on the Character page and is inserted as the first system message when sending; " +
      "only the payload itself goes here. The model and the two switches also edit this payload — " +
      "tap Save below to keep the changes.",
    // ---- 开发者控制台的请求配置(模型 / 深度思考 / 联网搜索) ----
    "深度思考" to "Deep thinking",
    "收起深度思考" to "Hide deep thinking",
    "自动折叠" to "Auto-collapse",
    "不显示思考" to "Hide thinking",
    "深度思考:开" to "Deep thinking: On",
    "深度思考:关" to "Deep thinking: Off",
    "深度思考:不支持" to "Deep thinking: N/A",
    "联网搜索" to "Web search",
    "{0}:开" to "{0}: On",
    "{0}:关" to "{0}: Off",
    "{0}:不支持" to "{0}: N/A",
    "写进请求体:{0}" to "Written into the request body: {0}",
    "打开时模型切到 {0}" to "Switches the model to {0} when on",
    "该服务商未内置这个参数,可以在请求体里手写" to
      "This provider has no built-in parameter for it; write it in the request body instead",
    "还没写内容,现在用的是内置模板;写一段再点保存。" to
      "Nothing written yet, so the built-in template is used; write something and tap Save.",
    "这条消息已经不在了。" to "This message is no longer here.",
    "本轮总结期间删过消息或回滚过,结果已作废" to
      "Messages were deleted or rolled back during this summary, so the result was discarded",
    // ---- 阻塞式记忆总结(模块四)与世界状态(模块二) ----
    "【正在固化记忆,请稍候...】" to "[Solidifying memories, please wait...]",
    "记忆固化失败" to "Failed to solidify memories",
    "强制跳过" to "Force skip",
    "重试会再请求一次总结;强制跳过会把这一段当作已总结,不再拦你。" to
      "Retry sends the summary request again; Force skip marks this range as summarized and stops blocking you.",
    "要回退时间吗" to "Roll the time back?",
    "回退" to "Roll back",
    "不用" to "No need",
    "时间已回退到上一轮对话" to "Time rolled back to the previous round",
    // 记忆流水线抛出的原因(会直接显示在失败弹窗里)
    "没有可用的 API KEY,无法固化记忆" to "No usable API KEY, cannot solidify memories",
    "上一次总结还没结束,请稍后重试" to "The previous summary is still running; try again in a moment",
    "总结请求失败" to "The summary request failed",
    "总结失败" to "Summary failed",
    "总结结果已作废:这段时间的消息被删过,或这一段已经总结过" to
      "The summary result was discarded: messages were deleted, or this range was already summarized",
    // ---- 前置模型设置页(P1) ----
    "前置模型" to "Pre-model",
    "什么是前置模型?" to "What is the pre-model?",
    "每轮分析:每次主模型请求前运行,会产生额外请求。" to "Every round: runs before the main model request and makes an additional API call.",
    "前置结果经程序校验后用于本轮聊天;请求或解析失败时继续主聊天。" to "The result is validated for this turn; chat continues if the request or parsing fails.",
    // ---- 数值→词表(中文词同时是注入模型用的那一套,这里只翻界面这一侧) ----
    // 顶栏那行现在已经只留好感度,这些词暂时没有界面在用;表留着是因为注入侧仍在用同一套中文词,
    // 以后要在界面上显示时不必再补一遍(EnStringsPatternsTest 也仍然钉着它们)。
    "已逝" to "Gone",
    "濒死" to "Near death",
    "濒危" to "Critical",
    "重伤" to "Badly hurt",
    "轻伤" to "Lightly hurt",
    "康健" to "Healthy",
    "饱足" to "Full",
    "微饿" to "A bit hungry",
    "饥饿" to "Hungry",
    "极度饥饿" to "Starving",
    "未知之地" to "Unknown place",
    // 顶栏最左侧的好感度,带变量:模板按整串登记,替换在 t() 里做
    "好感 {0}" to "Affinity {0}",
    // 前置模型的「关闭」档必须与用量页的「关闭」按钮区分:同一个中文 key 只能翻一个意思
    "关闭(默认)" to "Off (default)",
    "智能触发" to "Smart trigger",
    "每轮分析" to "Analyze every round",
    "触发间隔" to "Trigger interval",
    "跟随会话" to "Follow the chat",
    "关闭:不跑前置模型,一次请求都不发。" to "Off: the pre-model never runs and sends no request.",
    "智能触发:每隔若干轮跑一次,间隔在下面选。" to
      "Smart trigger: runs once every few rounds; pick the interval below.",
    "每轮分析:每条回复落地后都跑一次,最贵也最细。" to
      "Every round: runs after each reply lands; finest and most expensive.",
    "它只给出状态提案,正式状态要经过程序校验才会写入;失败或超时都不影响主聊天。" to
      "It only proposes state; official state is written only after program checks. " +
      "A failure or timeout never affects the main chat.",
    "没有可用的 API KEY 时不会运行。" to "It does not run when no API KEY is available.",
    // ---- 消费统计(阶段 4 五 Tab:总览 / 角色卡 / API / 趋势 / 明细 / 设置) ----
    "今日" to "Today",
    "本周" to "This week",
    "本月" to "This month",
    "明细" to "Details",
    "消费统计" to "Usage stats",
    "全部用量概览" to "All usage overview",
    "请求次数" to "Requests",
    "金额口径" to "Amount rules",
    "总 Token" to "Total tokens",
    "估算费用" to "Estimated cost",
    "估算费用:未估算" to "Estimated cost: not estimated",
    "价格规则" to "Price rule",
    "价格规则与预设" to "Price rules & presets",
    "官方预设" to "Official presets",
    "官方预设 · 我的规则" to "Official presets · My rules",
    "低→高" to "Low → high",
    "高→低" to "High → low",
    "使用习惯" to "Usage habits",
    "使用趋势" to "Usage trend",
    "保存到本机" to "Save to this device",
    "保存时按现价重算历史费用" to "Recompute historical cost at current prices when saving",
    "前台采样时长" to "Foreground sampling time",
    "加载更多" to "Load more",
    "区间构成" to "Range composition",
    "单价(旧口径兼容)" to "Unit price (legacy)",
    "单点数据" to "Single data point",
    "历史数据无价格信息" to "No price info for historical data",
    "历史重算结果" to "Recompute results",
    "原始合计" to "Original total",
    "原始结算" to "Original charge",
    "只有一天的数据,不画曲线" to "Only one day of data; no line is drawn",
    "只有一格数据,不画曲线" to "Only one bucket of data; no line is drawn",
    "只读" to "Read-only",
    "可对比" to "Comparable",
    "含当前范围" to "Includes current range",
    "导出 JSON" to "Export JSON",
    "差额" to "Difference",
    "已估算" to "Estimated",
    "已按周聚合" to "Aggregated by week",
    "已计量" to "Metered",
    "已重算" to "Recomputed",
    "延迟" to "Latency",
    "按 API 请求的 host 统计 · 点一行看它下面的配置" to "Grouped by request host · tap a row to see its configs",
    "按原币种分开展示,不做汇率换算" to "Shown per original currency, no conversion",
    "按日" to "Daily",
    "推理" to "Reasoning",
    "数据完整率" to "Data completeness",
    "无 Token 数据" to "No token data",
    "无价格规则" to "No price rule",
    "无匹配价格规则" to "No matching price rule",
    "无法计量" to "Cannot be metered",
    "时区非法" to "Invalid time zone",
    "服务商未返回 Usage" to "Provider returned no usage",
    "未估算" to "Not estimated",
    "未估算(有 token,没价格)" to "Not estimated (tokens but no price)",
    "未知服务商" to "Unknown provider",
    "未知角色(历史数据)" to "Unknown character (legacy data)",
    "未知配置" to "Unknown config",
    "未计量" to "Not metered",
    "未计量 = 服务商没回 usage / 请求失败 / 已取消。它们没有 Token,不参与 Token 排序与合计" to "Not metered = the provider returned no usage / the request failed / it was cancelled. They have no tokens and stay out of token sorting and totals",
    "未计量(连 token 都没有)" to "Not metered (no tokens at all)",
    "未计量事件" to "Unmetered events",
    "未记录" to "Not recorded",
    "未返回 Usage" to "No usage returned",
    "构成占比" to "Composition",
    "模型与角色" to "Models & roles",
    "模型排行" to "Model ranking",
    "模型角色" to "Model role",
    "模型角色分布" to "Model role breakdown",
    "每周柱状" to "Weekly bars",
    "每日柱状" to "Daily bars",
    "每百万 token · 汇率" to "Per 1M tokens · FX",
    "每百万 token 的参考价;新统计页按阶段 3 的价格规则算钱,不读这里的折算" to "Reference price per 1M tokens; the new stats page prices with the stage-3 rules and ignores this conversion",
    "没有符合筛选的流水" to "No records match the filter",
    "活跃天数" to "Active days",
    "活跃记录(累计活跃天数)" to "Activity (cumulative active days)",
    "流式" to "Streaming",
    "消耗排行" to "Spending ranking",
    "点一下图上的点可以看那一格的数值" to "Tap a point to see that bucket's value",
    "仅显示已记录的模型 Token;未计量请求不计入" to "Only recorded model tokens are shown; unmetered requests are excluded",
    "周数据仅包含选中范围内的日期" to "Weekly data includes only dates in the selected range",
    "看全部时间" to "See all time",
    "筛选明细" to "Filter records",
    "累计活跃天数" to "Cumulative active days",
    "统计只读本地流水与心跳表;改这里的任何设置都不会删改原始记录。" to "Stats only read the local request log and heartbeat tables; changing settings here never rewrites raw records.",
    "缓存写入" to "Cache write",
    "缓存命中" to "Cache hit",
    "覆盖率" to "Coverage",
    "角色卡用量" to "Character usage",
    "计价状态" to "Pricing status",
    "计算异常" to "Calculation error",
    "计费时段" to "Billing period",
    "计费本地时间" to "Billing local time",
    "计量状态" to "Metering status",
    "诊断" to "Diagnostic",
    "该区间没有金额(未估算)" to "No amount in this range (not estimated)",
    "请求总数" to "Total requests",
    "请求数" to "Requests",
    "请求明细" to "Request details",
    "请求结果" to "Request result",
    "读取失败" to "Failed to load",
    "费用趋势" to "Cost trend",
    "输入 / 输出构成" to "Input / output split",
    "输入(未缓存)" to "Input (uncached)",
    "返回服务商" to "Back to providers",
    "返回配置" to "Back to configs",
    "还没有重算过历史流水" to "No historical records recomputed yet",
    "这个服务商下没有可归属的 API 配置" to "No API config belongs to this provider",
    "这个配置下没有已计量的模型流水" to "No metered model records under this config",
    "这段区间没有已估算的金额" to "No estimated amount in this range",
    "这段时间没有 API 调用记录" to "No API calls in this period",
    "这段时间没有可选项" to "No options in this period",
    "这段时间没有按天的记录" to "No daily records in this period",
    "这段时间没有未计量事件" to "No unmetered events in this period",
    "这段时间没有流水" to "No records in this period",
    "这段时间没有角色卡用量" to "No character usage in this period",
    "这段时间没有记录" to "Nothing recorded in this period",
    "连续天数" to "Streak",
    "重算不修改原始结算结果" to "Recomputing never changes the original charge",
    "重算也算不出来" to "Still cannot be computed",
    "重算入口在阶段 4-B 的价格配置页提供" to "The recompute action arrives on the price page in stage 4-B",
    "重算只写 recomputed_* 列,原始结算结果不变" to "Recompute only writes recomputed_* columns; the original charge stays",
    "重算合计" to "Recomputed total",
    "重算时间" to "Recomputed at",
    "暂无趋势数据" to "No trend data yet",
    "Token 消耗趋势" to "Token usage trend",
    "Token 趋势" to "Token trend",
    "API 配置" to "API config",
    "API 配置分布" to "API config breakdown",
    "· 金额按原始币种分行显示,不同币种不相加,不做汇率换算。\n· 未估算的请求没有金额,不显示 0.00(它们不是花了 0 元)。\n· 历史流水缺少币种时显示「未知」,不冒充任何一种货币。\n· 原始结算结果与「按现价重算」并存,重算不覆盖原始结算。" to "· Amounts are shown per original currency; different currencies are never added and never converted.\n· Unestimated requests have no amount and never show 0.00 (they did not cost zero).\n· Historical records without a currency show \"Unknown\" instead of posing as any currency.\n· The original charge and the recomputed price coexist; recomputing never overwrites the original charge.",
    // ---- 消费统计(阶段 4):五 Tab 里那些一两个字的标签与按钮 ----
    "总览" to "Overview",
    "服务商" to "Provider",
    "筛选" to "Filter",
    "清除" to "Clear",
    "清除筛选" to "Clear filter",
    "应用" to "Apply",
    "币种" to "Currency",
    "是" to "Yes",
    "否" to "No",
    "按周" to "Weekly",
    "成功" to "Success",
    "未知" to "Unknown",
    "未知模型" to "Unknown model",
    "请求失败" to "Request failed",
    "主模型" to "Main model",
    "记忆" to "Memory",
    "修复" to "Repair",
    // 拼出来的短语:{0} 由调用点先翻好再填进来,英文语序才能自洽
    "排序按 {0},不跨币种相加" to "Sorted by {0}; currencies are never added up",
    "单币种金额({0})" to "single-currency amount ({0})",
    "该币种金额未知" to "Amount in this currency is unknown",
    "没有已估算金额,费用排行未知" to "No estimated amounts; cost ranking is unknown",
    // ---- 消费统计(阶段 4-B:价格配置与历史结算管理) ----
    "我的规则" to "My rules",
    "历史结算" to "Settlements",
    "官方价格预设" to "Official price presets",
    "我的价格规则" to "My price rules",
    "预设是只读参考:必须「应用」或「复制」后才会参与计价。官方更新不会覆盖你改过的规则。" to
      "Presets are read-only references: they only price requests after you apply or copy one. An official update never overwrites a rule you edited.",
    "没有可用的官方预设" to "No official presets available",
    "本地预设文件为空:不编造价格。你仍然可以在「我的规则」里手写单价。" to
      "The local preset file is empty, so no prices are invented. You can still type your own rates under My rules.",
    "未提供出处" to "No source given",
    "核实日期" to "Verified on",
    "未标注" to "Not stated",
    "生效日期" to "Effective from",
    "官方未公布" to "Not published",
    "计价" to "Priced",
    "默认档" to "Default tier",
    "时段" to "Windows",
    "与本地配置的差异:" to "Differences from the local config:",
    "未应用" to "Not applied",
    "已应用" to "Applied",
    "有新版本" to "Update available",
    "已被你修改" to "Edited by you",
    "已是最新" to "Up to date",
    "被改过" to "Edited",
    "复制为我的规则" to "Copy as my rule",
    "修改" to "Edit",
    "没有规则 = 没有价格 = 未估算(不是 0 元)。停用的规则不参与匹配,数据会保留。" to
      "No rule means no price, which means not estimated (never 0). A disabled rule is skipped when matching, and its data is kept.",
    "新增规则" to "Add rule",
    "规则冲突" to "Rule conflicts",
    "冲突的规则在同一时刻抢同一次请求:这些请求会被标成「规则冲突」而未估算,不会随便挑一条算。" to
      "Conflicting rules claim the same request at the same moment; those requests are marked as a rule conflict and left unestimated instead of picking one at random.",
    "还没有价格规则" to "No price rules yet",
    "可以先在上面「官方预设」里应用一份,也可以新增一条自己的规则。" to
      "Apply one of the official presets above, or add a rule of your own.",
    "任意服务商" to "Any provider",
    "任意配置" to "Any config",
    "类型" to "Type",
    "单价" to "Rates",
    "生效期" to "Effective period",
    "档位" to "Tier",
    "节假日" to "Holiday",
    "你改过这条规则:官方预设更新不会覆盖它。" to
      "You edited this rule, so an official preset update will not overwrite it.",
    "编辑" to "Edit",
    "现价重算" to "Recomputed at current prices",
    "未估算(重算也算不出来)" to "Not estimated (recompute cannot price it either)",
    "原始状态" to "Original status",
    "原因" to "Reason",
    "收起价格快照" to "Hide the price snapshot",
    "查看价格快照" to "Show the price snapshot",
    "金额按原始币种分行,不同币种不相加、不换算。重算只写 recomputed_* 列。" to
      "Amounts are listed per original currency; currencies are never added or converted. Recompute only writes the recomputed_* columns.",
    "这个范围里没有可显示的结算金额" to "No settlement amounts to show in this range",
    "重算中..." to "Recomputing...",
    "按现价重算" to "Recompute at current prices",
    "清除重算结果" to "Clear recompute results",
    "重算记录" to "Recompute log",
    "这个区间没有历史结算" to "No settlements in this range",
    "这个筛选条件下没有记录" to "No records match this filter",
    "换一个时间区间或筛选条件试试。" to "Try another time range or filter.",
    "原始结算与重算结果并排显示:重算只写 recomputed_* 列,cost / 原始金额 / 价格快照都不会变。" to
      "The original charge and the recomputed price are shown side by side: recompute only writes recomputed_* columns, so cost, original amounts and price snapshots stay unchanged.",
    "当前没有任何价格规则:重算只会把记录标成「未估算」,不会写 0 元。" to
      "There is no price rule at all, so recomputing only marks records as not estimated and never writes 0.",
    "未重算" to "Not recomputed",
    // 规则编辑器
    "新增价格规则" to "Add a price rule",
    "编辑价格规则" to "Edit the price rule",
    "没有匹配到任何规则的请求会显示「未估算」,不会按 0 元记账。" to
      "Requests that match no rule show as not estimated instead of being charged 0.",
    "保存前会先给你看改了什么;历史结算按当时的快照保留,不会被改动。" to
      "You will see exactly what changed before saving; historical settlements keep their snapshots and are never modified.",
    "启用这条规则" to "Enable this rule",
    "正在参与计价" to "Currently used for pricing",
    "停用后不参与匹配,数据保留" to "Disabled: skipped when matching, data kept",
    "匹配范围" to "Match scope",
    "留空 = 不限定;三者都留空且模型为 * 就是兜底规则。" to
      "Empty means unrestricted; leaving all three empty with model * makes it the fallback rule.",
    "服务商 id" to "Provider id",
    "留空 = 任意服务商" to "Empty = any provider",
    "API 配置 id" to "API config id",
    "留空 = 任意配置" to "Empty = any config",
    "如 deepseek-chat 或 *" to "e.g. deepseek-chat or *",
    "任意角色" to "Any role",
    "计价单位" to "Pricing unit",
    "金额一律按原币种保存,不做隐式换汇。" to
      "Amounts are stored in their original currency; no implicit conversion is ever applied.",
    "计价单位 token" to "Unit tokens",
    "默认档单价(没被任何时段 / 节假日命中时用它)" to
      "Default tier rates (used when no window or holiday matches)",
    "规则类型" to "Rule type",
    "只影响展示与默认档位的含义,计价引擎按档位实际覆盖时刻判断。" to
      "Only affects labelling and what the default tier means; the engine prices by which tier actually covers the moment.",
    "时区" to "Time zone",
    "时区非法时这笔不会估算(不退回 GMT 编一个时间)。" to
      "An invalid time zone leaves the request unestimated instead of falling back to GMT and inventing a time.",
    "IANA 时区" to "IANA time zone",
    "峰谷 / 高级时段" to "Peak / off-peak windows",
    "按星期 + 起止时间切档;结束时刻早于开始时刻即为跨午夜(显示为「次日」)。空集 = 每天。" to
      "Tiers switch by weekday plus start/end time; an end earlier than the start means it wraps midnight (shown as next day). No weekday selected = every day.",
    "还没有时段:全天用默认档单价。" to "No windows yet: the default tier prices the whole day.",
    "档位名称" to "Tier name",
    "如 高峰" to "e.g. Peak",
    "适用星期(不选 = 每天)" to "Weekdays (none = every day)",
    "开始 HH:mm" to "Start HH:mm",
    "结束 HH:mm" to "End HH:mm",
    "结束时刻必须晚于开始;跨午夜请让结束时刻小于开始时刻。" to
      "The end must be later than the start; to wrap midnight, make the end earlier than the start.",
    "新增时段" to "Add a window",
    "节假日窗口" to "Holiday windows",
    "日期为闭区间,必须真实存在(yyyy-MM-dd);区间内全天用这段单价。" to
      "Dates are inclusive and must exist (yyyy-MM-dd); the whole span uses these rates.",
    "没有节假日窗口。" to "No holiday windows.",
    "如 春节" to "e.g. Spring Festival",
    "开始日期" to "Start date",
    "结束日期(含)" to "End date (inclusive)",
    "新增节假日窗口" to "Add a holiday window",
    "两侧留空 = 一直有效;日期含当天,按规则的时区换算。" to
      "Empty on both sides means always valid; dates include the day itself and use the rule's time zone.",
    "留空 = 最早" to "Empty = from the start",
    "留空 = 长期" to "Empty = indefinitely",
    "备注" to "Note",
    "给未来的自己一句话" to "One line for your future self",
    "下一步" to "Next",
    "确认价格变更" to "Confirm the price change",
    "这些改动会立刻影响之后的新请求;历史结算按原快照保留,需要重算才会变。" to
      "These changes affect new requests immediately; historical settlements keep their snapshots and only change if you recompute.",
    "确认保存" to "Save",
    "重算预览" to "Recompute preview",
    "重算结果" to "Recompute result",
    "扫描" to "Scanned",
    "可估算" to "Priceable",
    "实际写入" to "Written",
    "未估算原因" to "Why rows were not estimated",
    "这个区间没有可重算的流水。" to "No records to recompute in this range.",
    "重算结果已在「历史结算」里与原结算并排显示;不想要可以随时清除。" to
      "The recompute result now sits next to the original charge under Settlements; you can clear it any time.",
    "预览只计算、不写库:这一步之后数据没有任何变化。" to
      "The preview only computes and writes nothing: no data has changed at this point.",
    "最近的重算记录" to "Recent recompute runs",
    "执行重算" to "Run the recompute",
    "清除后这些记录只显示原始结算金额,想再看得重新重算一次。" to
      "After clearing, these records show only the original charge; you would need to recompute to see it again.",
    "确认清除" to "Clear",
    "只保存在本机(最近 20 次),不建表、不加迁移。" to
      "Stored on this device only (last 20 runs); no table and no migration.",
    "还没有重算过。" to "Nothing has been recomputed yet.",
    "规则分布:" to "Rule breakdown: ",
    // ---- 消费统计(阶段 4-B):规则编辑器的字段名、校验文案与操作结果 ----
    "输入价" to "Input price",
    "缓存命中价" to "Cache-hit price",
    "缓存未命中价" to "Cache-miss price",
    "输出价" to "Output price",
    "失效日期" to "End date",
    "空=输入价" to "Empty = input price",
    "如 2" to "e.g. 2",
    "如 8" to "e.g. 8",
    "启用" to "Enabled",
    "已启用" to "Enabled",
    "已停用" to "Disabled",
    "每天" to "Every day",
    "最早" to "the beginning",
    "长期" to "no end",
    "周一" to "Mon",
    "周二" to "Tue",
    "周三" to "Wed",
    "周四" to "Thu",
    "周五" to "Fri",
    "周六" to "Sat",
    "周日" to "Sun",
    // 规则类型的枚举名(编辑器的类型 chip 与结算快照都用它)
    "固定价格" to "Flat price",
    "时段价格" to "Time-of-day price",
    "多档价格" to "Tiered price",
    "缓存差异价格" to "Cache-tiered price",
    // 规则来源的枚举名
    "官方预设(已应用)" to "Official preset (adopted)",
    "用户配置" to "User config",
    "内置参考价" to "Built-in reference price",
    // 官方预设里的档位名与说明(数据在 assets/price_presets.json,文案仍要能翻)
    "高峰时段(上午)" to "Peak hours (morning)",
    "高峰时段(下午)" to "Peak hours (afternoon)",
    "空闲时段价 = 高峰时段价的一半。高峰时段为北京时间周一至周五 09:00-12:00、14:00-18:00(不含中国法定节假日);" +
      "其余时段(含周末与法定节假日全天)为空闲价。法定节假日每年由国务院公告,软件不自行推断 —— " +
      "需要用节假日价请在规则里手配节假日窗口。" to
      "The off-peak rate is half the peak rate. Peak hours are 09:00-12:00 and 14:00-18:00 Beijing time, " +
      "Monday to Friday (Chinese public holidays excluded); every other time (weekends and holidays included) " +
      "is charged at the off-peak rate. Public holidays are announced by the State Council each year and this " +
      "app never guesses them; add a holiday window to the rule if you want holiday pricing.",
    // 校验文案
    "「输入价」不能为空" to "The input price is required",
    "「输出价」不能为空" to "The output price is required",
    "计价币种不能为空" to "The currency is required",
    "计价单位必须是大于 0 的整数" to "Unit tokens must be a positive integer",
    "规则 id 不能为空" to "The rule id is required",
    "生效日期必须是 yyyy-MM-dd" to "The effective date must be yyyy-MM-dd",
    "失效日期必须是 yyyy-MM-dd" to "The end date must be yyyy-MM-dd",
    "生效日期必须早于失效日期" to "The effective date must be earlier than the end date",
    "规则为停用状态,不会参与计价" to "The rule is disabled, so it prices nothing",
    // 价格页的操作结果提示
    "你改过这条规则,官方更新不会覆盖它" to "You edited this rule, so an official update will not overwrite it",
    "已恢复官方默认价" to "Restored the official default price",
    "这条预设没有可恢复的官方规则" to "This preset has no official rule to restore",
    "这条预设还没有应用,先「应用」或「复制」再改" to
      "This preset is not applied yet; apply or copy it before editing",
    "已启用规则" to "Rule enabled",
    "已停用规则" to "Rule disabled",
    "已删除规则" to "Rule deleted",
    "规则已保存" to "Rule saved",
    "规则未变化" to "Rule unchanged",
    "规则已保存;历史结算按原快照保留,可用「历史结算」重算" to
      "Rule saved; historical settlements keep their snapshots and can be recomputed from Settlements",
    // 价格页的说明与结算细节
    "固定价格 · 全天同一档" to "Flat price · one tier all day",
    "币种不同,不比较" to "Different currencies, not compared",
    "这笔没有价格快照(历史数据)" to "No price snapshot (historical record)",
    "重算没有跑完(数据库读写失败)。原始数据未改动。" to
      "The recompute did not finish (database read/write failed). Nothing was modified.",
    "只写 recomputed_* 五列:原始金额、cost、价格快照都不会被改动。" to
      "Only the five recomputed_* columns are written: original amounts, cost and price snapshots are never touched.",
    "其它时间区间的重算结果不受影响。" to "Recompute results in other time ranges are unaffected.",
    "清除后这些记录只显示原始结算金额,想再看得重新重算一次。其它时间区间的重算结果不受影响。" to
      "After clearing, these records show only the original charge; you would need to recompute to see it again. " +
      "Recompute results in other time ranges are unaffected.",
    "估算费用:{0}" to "Estimated cost: {0}",
    // 生效期两端都留空时的一句话
    "一直有效" to "Always valid",
    // 结算行 / 规则行里单独出现的标签(与带变量的规则并存:整句先查这里,查不到再走规则表)
    "来源" to "Source",
    "缓存未命中" to "Cache miss",
    // 写操作提示的兜底文案(写库成功但没给具体结果时用)
    "已复制为我的规则" to "Copied as your rule",
    "已复制为停用的规则;请调整范围或停用冲突规则后再启用" to "Copied as a disabled rule; adjust its scope or disable conflicting rules before enabling it.",
    "已清除重算结果" to "Recompute results cleared",
    // 预设没写生效日期时的兜底(与「官方未公布」不是同一句,来源行里用它)
    "未公布" to "Not published",
    // 统计范围的四档预设:「近 N 天」的 N 是固定几档,整句登记就能被内层 inner() 查到
    "近 7 天" to "Last 7 days",
    "近 30 天" to "Last 30 days",
    "近 90 天" to "Last 90 days",
    // ---- 记忆修复:确认页四项(P0-U3) ----
    "本次修复" to "This repair",
    "范围:全量重建第 1-{0} 轮" to "Scope: rebuild rounds 1-{0} from scratch",
    "预计请求次数:{0} 次" to "Estimated requests: {0}",
    "预计请求次数:{0} 次(含报告 1 次)" to "Estimated requests: {0} (including 1 for the report)",
    "预计费用约 {0}(输入按未命中缓存、输出按上限算)" to
      "Estimated cost: about {0} (input uncached, output at max)",
    "替换风险:成功后这个角色现有的全部微总结与大总结会被替换;滚动状态(好感 / 生命 / 饥饿 / 时间 / 地点)保持不变。重建前自动把现有记忆备份成文件(保留最近 {0} 份);中途任何一步失败都会中止,库里的记忆原样保留。" to
      "Replacement risk: this character's micro and node summaries will be replaced; the rolling state (affinity / health / hunger / time / place) stays unchanged. Existing memories are backed up first (last {0} kept); any failure aborts and the library stays as it was.",
    "详情" to "Details",
    "收起详情" to "Hide details",
    // ---- 记忆修复报告(P0-U3) ----
    "修复报告" to "Repair report",
    "修复完成后可以生成一份报告,用大白话说明整理前后的记忆变了哪里。" to
      "After a repair you can generate a plain-language report on what changed in the memories.",
    "待处理:整理后的记忆已经保存,报告还没生成。" to
      "Pending: the repaired memories are saved, but the report has not been generated yet.",
    "正在生成报告..." to "Generating the report...",
    "正在生成修复报告..." to "Generating the repair report...",
    "生成失败:{0};记忆不受影响,可以单独重试。" to
      "Generation failed: {0}; your memories are unaffected and you can retry just the report.",
    "无需调整" to "No changes needed",
    "生成报告" to "Generate report",
    "报告档位:" to "Report mode:",
    "每次询问" to "Ask each time",
    "总是生成" to "Always generate",
    "每次询问:修复前问一次;总是生成:修复成功后直接生成一份报告(多一次模型请求,计入上面的预计费用)。" to
      "Ask each time: ask once before a repair; Always generate: generate a report right after a repair succeeds (one extra model request, counted in the estimate above).",
    "要生成修复报告吗" to "Generate a repair report?",
    "报告会用这次的 API KEY 与同一个模型,对整理前后的记忆做一次对比说明;它只读整理前后的快照,不会改动记忆库。" to
      "The report uses this API KEY and the same model to compare the memories before and after; it only reads the snapshots and never modifies the memory library.",
    "报告会额外产生一次模型请求,预计费用约 {0}。" to
      "The report costs one extra model request, estimated at about {0}.",
    "拒绝" to "No thanks",
    "仅一次" to "Just this once",
    "总是" to "Always",
    "报告没有生成成功,可以再点一次重试;记忆不受影响。" to
      "The report was not generated; tap again to retry. Your memories are unaffected.",
    "报告没有生成成功:{0}" to "The report was not generated: {0}",
    "整理前后的快照读不出来" to "The before/after snapshots could not be read",
    "没有可用的快照内容" to "There is no snapshot content to use",
    "模型返回不完整或为空,已作废" to "The model returned an incomplete or empty response; discarded",
    // ---- 开发者页:向量基准(P3) ----
    "向量基准" to "Embedding benchmark",
    "探测中..." to "Probing...",
    "还没有数据 · 点一下探测" to "No data yet · tap to probe",
  )
  /**
   * 一行场景变更:`<旧值变更新值>`。两侧是日期/地点/天气原文(用户内容,不翻),
   * 只把中间的「变更」换成箭头。声明在 [patterns] 之前:规则表初始化时就要用它。
   */
  private val SCENE_CHANGE = Regex("<(.+?)变更(.+?)>")

  /** 场景回显正文:逐行处理变更行,其余行按整句表反查。 */
  private fun sceneBody(zh: String): String = zh.lines().joinToString("\n") { line ->
    val m = SCENE_CHANGE.matchEntire(line)
    if (m != null) "<${m.g(1)} → ${m.g(2)}>" else inner(line)
  }

  /**
   * 由变量拼出来的句子。
   *
   * 顺序有讲究:更具体的规则放前面(如「内置角色不能删除」这类句子要在通用规则之前)。
   */
  val patterns: List<Pair<Regex, (MatchResult) -> String>> = listOf(
    // 前置模型的触发间隔:只有「每 N 轮」这五个字,走通用规则
    Regex("每 (\\d+) 轮") to { m -> "Every ${m.g(1)} rounds" },
    // Activation
    Regex("还有 (.+?) 项未开启") to { m -> "Still ${m.g(1)} not enabled" },
    Regex("接口返回了空响应\\(HTTP (.+?)\\)") to { m -> "The endpoint returned an empty response (HTTP ${m.g(1)})" },
    Regex("响应不是可识别的模型列表:(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "The response is not a recognizable model list: ${m.g(1)}"
    },
    Regex("解析不到域名 (.+?):检查地址拼写,或换个网络再试") to { m ->
      "Cannot resolve the host ${m.g(1)}: check the address spelling, or try another network"
    },
    Regex("连不上 (.+?):这个地址在当前网络下不通,可能需要代理") to { m ->
      "Cannot reach ${m.g(1)}: this address is not reachable on the current network, a proxy may be needed"
    },
    Regex("连不上 (.+?):建连超时,该域名可能被网络拦截,或需要代理") to { m ->
      "Cannot reach ${m.g(1)}: connection timed out; the domain may be blocked by the network or need a proxy"
    },
    Regex("已连上 (.+?),但一直没有返回数据:模型可能太慢,或服务端在排队") to { m ->
      "Connected to ${m.g(1)}, but no data came back: the model may be too slow or the server is queued"
    },
    Regex("请求超时\\((.+?) 秒没有响应\\):地址可能不可达,或被网络/代理拦截") to { m ->
      "Request timed out (no response in ${m.g(1)}s): the address may be unreachable, or blocked by the network/proxy"
    },
    Regex("(.+?) 秒内没有返回:可能模型响应慢,也可能是地址或网络不通") to { m ->
      "No response within ${m.g(1)}s: either the model is slow, or the address/network is unreachable"
    },

    // 备份(明文 .json)
    Regex("用量记录已恢复 (\\d+) 条;前台采样本机已有记录,已跳过") to { m ->
      "Restored ${m.g(1)} usage records; existing local foreground samples were skipped"
    },
    Regex("用量记录已恢复 (\\d+) 条") to { m -> "Restored ${m.g(1)} usage records" },
    Regex("用量记录已跳过:本机已有(调用流水|未计量事件|调用流水 / 未计量事件)记录") to { m ->
      val labels = m.g(1).replace("调用流水", "call logs").replace("未计量事件", "unmetered events")
      "Usage records skipped: local $labels already exist"
    },
    Regex("用量记录恢复失败,已保留本机数据:(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Failed to restore usage records; local data was kept: ${deep(m.g(1))}"
    },
    Regex("用量表字段不兼容: (.*)") to { m -> "Incompatible usage table fields: ${m.g(1)}" },
    Regex("用量表缺失: (.*)") to { m -> "Missing usage table: ${m.g(1)}" },
    // P0 —— 调价倒计时:精确到小时的倒计时横幅
    Regex("新价格即将生效:距生效还剩 (\\d+) 小时\\((.+?) 生效\\)") to { m ->
      "A new price takes effect soon: in ${m.g(1)} hours (at ${m.g(2)})"
    },
    // P1 —— memory.db 备份恢复结果
    Regex("记忆数据库已恢复 (\\d+) 条") to { m -> "Restored ${m.g(1)} memory database rows" },
    Regex("记忆数据库已合并 (\\d+) 条\\(本机已有记录的角色已跳过\\)") to { m ->
      "Merged ${m.g(1)} memory database rows (characters already present locally were skipped)"
    },
    Regex("记忆数据库恢复失败,已保留本机数据:(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Failed to restore the memory database; local data was kept: ${deep(m.g(1))}"
    },
    Regex("记忆表字段不兼容: (.*)") to { m -> "Incompatible memory table fields: ${m.g(1)}" },
    Regex("记忆表缺失: (.*)") to { m -> "Missing memory table: ${m.g(1)}" },
    // P0 —— 账单恢复结果
    Regex("账单已恢复:价格规则 (\\d+) 条") to { m -> "Bill restored: ${m.g(1)} price rules" },
    Regex("账单恢复失败,已保留本机计费配置:(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Failed to restore the bill; local billing settings were kept: ${deep(m.g(1))}"
    },
    Regex("只写入了 (.+?) 字节") to { m -> "Only ${m.g(1)} bytes were written" },
    Regex("(.+?) 个角色") to { m -> "${m.g(1)} characters" },
    Regex("(.+?) 个会话\\((.+?) 条消息\\)") to { m -> "${m.g(1)} chats (${m.g(2)} messages)" },
    Regex("(.+?) 条记忆") to { m -> "${m.g(1)} memories" },
    Regex("(.+?) 个模型配置") to { m -> "${m.g(1)} model settings" },
    Regex("当前共有 (.+?) 条聊天记录\\(共 (.+?) 条消息\\)。") to { m ->
      "There are ${m.g(1)} chats (${m.g(2)} messages) on this device."
    },
    Regex("当前共有 (.+?) 个角色卡。") to { m ->
      "There are ${m.g(1)} characters on this device."
    },
    Regex("当前共有 (.+?) 条记忆\\((.+?) 个角色\\)。") to { m ->
      "There are ${m.g(1)} memories (${m.g(2)} characters) on this device."
    },
    Regex("当前共有 (.+?) 个模型配置。") to { m ->
      "There are ${m.g(1)} model settings on this device."
    },
    Regex("已清空 (.+?) 个会话的全部聊天记录。") to { m ->
      "Cleared all chat history of ${m.g(1)} chats."
    },
    Regex(
      "本机的 (.+?) 个会话及其中的 (.+?) 条消息会全部删除,无法恢复。\\n\\n角色卡、记忆库与模型配置不受影响。",
      RegexOption.DOT_MATCHES_ALL
    ) to { m ->
      "All ${m.g(1)} chats and their ${m.g(2)} messages will be deleted and cannot be recovered." +
        "\n\nCharacters, memory and model settings are not affected."
    },
    Regex("导入(聊天记录|角色卡|记忆库|模型配置|软件备份)") to { m ->
      "Import " + when (m.g(1)) {
        "聊天记录" -> "chat history"
        "角色卡" -> "characters"
        "记忆库" -> "memory"
        "软件备份" -> "full backup"
        else -> "model settings"
      }
    },
    Regex("导出(聊天记录|角色卡|记忆库|模型配置|软件备份)") to { m ->
      "Export " + when (m.g(1)) {
        "聊天记录" -> "chat history"
        "角色卡" -> "characters"
        "记忆库" -> "memory"
        "软件备份" -> "full backup"
        else -> "model settings"
      }
    },
    Regex("会把 (.+?) 个角色、(.+?) 个会话\\((.+?) 条消息\\)与 (.+?) 个模型配置一起打包。") to { m ->
      "Packs ${m.g(1)} characters, ${m.g(2)} chats (${m.g(3)} messages) and " +
        "${m.g(4)} model settings into one file."
    },
    Regex("应用版本 (.+)") to { m ->
      "App version " + if (m.g(1) == "未知") "unknown" else m.g(1)
    },
    Regex("备份文件的 (.+?) 缺失") to { m -> "The backup file is missing the ${m.g(1)} field" },
    Regex("备份文件的 (.+?) 不合法") to { m -> "The backup file has an invalid ${m.g(1)} field" },
    Regex("角色 \\+(.+?) / 更新 (.+)") to { m -> "Characters +${m.g(1)} / updated ${m.g(2)}" },
    Regex("会话 \\+(.+?) / 补充 (.+?)\\((.+?) 条消息\\)") to { m ->
      "Chats +${m.g(1)} / merged ${m.g(2)} (${m.g(3)} messages)"
    },
    Regex("记忆 \\+(.+)") to { m -> "Memories +${m.g(1)}" },
    Regex("模型配置 \\+(.+?) / 更新 (.+)") to { m -> "Model settings +${m.g(1)} / updated ${m.g(2)}" },
    Regex("Base64 含非法字符: (.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Base64 contains an illegal character: ${m.g(1)}"
    },
    // 导出完成的「保存到哪」是独立一段,不和规模信息拼成一整串(拼了查不到翻译)
    Regex("已保存到你选择的位置:\n(.+)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Saved to the location you chose:\n${m.g(1)}"
    },
    // 设了文件默认路径之后的两种落点提示:写进了默认目录 / 默认目录写不进去而回退到选择器
    Regex("已保存到默认路径:\n(.+)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Saved to the default folder:\n${m.g(1)}"
    },
    Regex("默认位置写不进去,这次改由你选择位置:\n(.+)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Could not write to the default folder, so this file goes where you choose:\n${m.g(1)}"
    },
    Regex("无法创建这个文件夹:(.+)") to { m -> "Cannot create this folder: ${m.g(1)}" },
    Regex("这个文件夹不可写:(.+)") to { m -> "This folder is not writable: ${m.g(1)}" },
    Regex("(.+?)完成\n(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "${m.g(1)} complete\n${m.g(2)}" },

    // 请求 / 响应
    Regex("请求没有发出去:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "The request was not sent: ${m.g(1)}" },
    Regex("响应不是合法 JSON:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "The response is not valid JSON: ${m.g(1)}" },
    Regex("响应里没有正文:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "The response has no body: ${m.g(1)}" },

    // 用量
    Regex("近 (.+?) 天") to { m -> "Last ${m.g(1)} days" },
    Regex("(.+?) 天 (.+?) 小时") to { m -> "${m.g(1)}d ${m.g(2)}h" },
    Regex("(.+?) 小时 (.+?) 分钟") to { m -> "${m.g(1)}h ${m.g(2)}m" },
    Regex("(.+?) 分钟") to { m -> "${m.g(1)}m" },

    // 字符数 / 数量
    Regex("最多 (.+?) 个字符") to { m -> "At most ${m.g(1)} characters" },
    Regex("至少 (.+?) 个字符") to { m -> "At least ${m.g(1)} characters" },
    Regex("(.+?) 个字符以内") to { m -> "Up to ${m.g(1)} characters" },
    Regex("名称、性格、身份 · 已填写 (.+?) 项") to { m -> "Name, personality, identity · ${m.g(1)} filled in" },
    Regex("已填 (.+?)/4 · 法则体系 / 势力分布 / 经济架构 / 历史与重大事件") to { m ->
      "Filled ${m.g(1)}/4 · Laws / Factions / Economy / History & major events"
    },
    Regex("找到 (.+?) 条记录") to { m -> "${m.g(1)} records found" },
    Regex("没有找到包含「(.*?)」的记录") to { m -> "No records containing “${m.g(1)}”" },
    Regex("已选择 (.+?) 条") to { m -> "${m.g(1)} selected" },
    Regex("选中的 (.+?) 条消息将被删除,且无法恢复。") to { m ->
      "The ${m.g(1)} selected messages will be deleted and cannot be recovered."
    },
    // 记忆库:总结进行中 / 结果 / 状态条与说明(轮数、长度上限都由常量拼出来)
    Regex("正在总结前 (.+?) 轮对话\\.\\.\\.") to { m -> "Summarizing the last ${m.g(1)} rounds..." },
    Regex("上次总结失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Last summary failed: ${m.g(1)}" },
    Regex("总结失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Summary failed: ${m.g(1)}" },
    Regex("总结完成 · 实际 (.+?) token") to { m -> "Summary done · ${m.g(1)} tokens" },
    Regex("上限 (.+?) token · 实际 (.+?) token") to { m -> "Cap ${m.g(1)} tokens · actual ${m.g(2)} tokens" },
    Regex("最大 (.+?) token") to { m -> "Max ${m.g(1)} tokens" },
    Regex("每 (.+?) 轮对话自动总结一次;这是长度上限,实际长度在 (.+?) token 到该值之间按内容浮动。") to { m ->
      "Summarizes every ${m.g(1)} rounds; this is the length cap, and the actual length lands between " +
        "${m.g(2)} tokens and the cap depending on the content."
    },
    Regex("每聊完 (.+?) 轮会自动总结一次,总结之后这些轮的原文不再发给模型,只发总结。") to { m ->
      "After every ${m.g(1)} rounds a summary is generated automatically; from then on those raw rounds are no " +
        "longer sent to the model, only the summary."
    },
    Regex("占位符:(.+?) 长度上限、(.+?) 长度下限\\(固定 (.+?)\\)。写成空文本会退回内置模板。") to { m ->
      "Placeholders: ${m.g(1)} for the length cap, ${m.g(2)} for the lower bound (fixed at ${m.g(3)}). " +
        "An empty text falls back to the built-in template."
    },
    Regex("已登记 (.+?) 件 · 对话提到名称时自动补充简介") to { m ->
      "${m.g(1)} items registered · descriptions are filled in when mentioned"
    },
    // 空间管理器行内的随行人数:「N 人」由 $followers 拼出来,只能走规则反查
    Regex("(\\d+) 人") to { m -> "${m.g(1)} people" },
    Regex("已用 (.+?) / (.+?) 字符") to { m -> "Using ${m.g(1)} / ${m.g(2)} characters" },
    Regex("已复制 (.+?) 行到剪贴板") to { m -> "Copied ${m.g(1)} lines to the clipboard" },
    Regex("已保存:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Saved: ${m.g(1)}" },
    Regex("保存失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Save failed: ${m.g(1)}" },
    // 开发者模式里 AI 回复下那条记忆索引(角色 UID / 用户 UID / 落盘时间)
    Regex("记忆索引:角色 UID (.+?) · 用户 UID (.+?) · 存入 (.+)") to { m ->
      "Memory index: character UID ${m.g(1)} · user UID ${m.g(2)} · stored ${m.g(3)}"
    },
    Regex("没有可用的 API KEY。请到「我 → API KEY 管理」里添加一条与 (.+?) 地址匹配的配置。") to { m ->
      "No API KEY available. Go to 「Me → API KEY」 and add one that matches the ${m.g(1)} endpoint."
    },
    Regex("测试中 (.+?)s · 取消") to { m -> "Testing ${m.g(1)}s · Cancel" },
    Regex("取消 (.+?)s") to { m -> "Cancel ${m.g(1)}s" },
    Regex("失败 · HTTP (.+)") to { m -> "Failed · HTTP ${m.g(1)}" },
    Regex("从接口拉取 \\((.+?)\\)") to { m -> "Fetch from endpoint (${m.g(1)})" },
    Regex("已按新单价重算 (.+?) 条历史流水") to { m -> "Recalculated ${m.g(1)} past records with the new price" },
    Regex("(.+?) 字节") to { m -> "${m.g(1)} bytes" },
    Regex("当前连续 (.+?) 天") to { m -> "Current streak ${m.g(1)} days" },
    Regex("最长连续 (.+?) 天") to { m -> "Longest streak ${m.g(1)} days" },
    Regex("按天统计 · 峰值 (.+?) Token") to { m -> "Daily · peak ${m.g(1)} tokens" },
    Regex("按周统计 · 峰值 (.+?) Token") to { m -> "Weekly · peak ${m.g(1)} tokens" },
    Regex("累计到每天为止的合计 · 日峰值 (.+?) Token") to { m -> "Cumulative total by day · daily peak ${m.g(1)} tokens" },
    Regex("(.+?) 个模型") to { m -> "${m.g(1)} models" },
    Regex("(.+?) 个配置") to { m -> "${m.g(1)} configurations" },
    Regex("(.+?) 次 · (.+?) tokens · 最后 (.*)") to { m ->
      "${m.g(1)} calls · ${m.g(2)} tokens · last ${m.g(3)}"
    },
    Regex("(.+?)趋势") to { m -> "${inner(m.g(1))} trend" },
    Regex("点击柱子查看单个(.+?)的数据") to { m -> "Tap a bar to see the data of one ${inner(m.g(1))}" },
    Regex("已选中一(.+?),再点一次其它柱子可切换") to { m ->
      "One ${inner(m.g(1))} selected; tap another bar to switch"
    },
    Regex("这段时间里没有(.+?)维度的流水") to { m -> "No usage for the ${inner(m.g(1))} dimension in this range" },
    Regex("(.+?):全部(.+?)") to { m -> "${inner(m.g(1))}: all ${inner(m.g(2))}" },
    Regex("全部(.+)") to { m -> "All ${inner(m.g(1))}" },
    // 导演模式面板与会话回显。顺序要紧:「最多 N 个字,这次没有写时钟」两条具体规则必须排在
    // 通用收尾「...,这次没有写时钟」前面,否则内层那句带变量的中文查不到(inner 只查整句表)。
    Regex("地点最多 (.+?) 个字,这次没有写时钟") to { m ->
      "Place is at most ${m.g(1)} characters; the clock was not updated"
    },
    Regex("天气最多 (.+?) 个字,这次没有写时钟") to { m ->
      "Weather is at most ${m.g(1)} characters; the clock was not updated"
    },
    Regex("(.+?),这次没有写时钟") to { m -> "${inner(m.g(1))}; the clock was not updated" },
    Regex("已更新场景:\n(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "Scene updated:\n${sceneBody(m.g(1))}"
    },
    SCENE_CHANGE to { m -> "<${m.g(1)} → ${m.g(2)}>" },
    Regex("基准时间 · (.+)") to { m -> "Base time · ${m.g(1)}" },
    Regex("角色信息 · (.+)") to { m -> "Character info · ${inner(m.g(1))}" },
    Regex("没有改场景:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Scene not changed: ${inner(m.g(1))}" },
    Regex("没有改时钟:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Clock not changed: ${inner(m.g(1))}" },
    // 模块一 / 模块四的新文案(带变量的两句)
    Regex("你已经离开 (.+?) 分钟。把时间拨回上一轮对话的时刻吗\\?") to { m ->
      "You have been away for ${m.g(1)} minutes. Roll the time back to the previous round?"
    },
    Regex("\\[导演模式:(.+?)\\]") to { m -> "[Director: ${inner(m.g(1))}]" },
    // ---- 消费统计(阶段 4):带数字的句子,由 ${} 拼出来后只剩规则能认 ----
    Regex("已按现价重算 (\\d+) 条历史流水\\(原结算结果保留\\)") to { m ->
      "Recomputed ${m.g(1)} historical records at current prices (original charges kept)"
    },
    Regex("存在 (\\d+) 种币种,按币种分行,不做跨币种合计") to { m ->
      "${m.g(1)} currencies present; shown per currency, never summed across currencies"
    },
    Regex("共 (\\d+) 个角色 · 点一行看详情") to { m ->
      "${m.g(1)} characters · tap a row for details"
    },
    Regex("(.+) · 与列表同一范围") to { m -> "${inner(m.g(1))} · same range as the list" },
    Regex("历史数据无价格 (\\d+) 条") to { m -> "${m.g(1)} with no price info" },
    Regex("未估算 (\\d+) 条") to { m -> "${m.g(1)} not estimated" },
    Regex("未计量 (\\d+) 条") to { m -> "${m.g(1)} not metered" },
    Regex("另有 (\\d+) 项未显示") to { m -> "${m.g(1)} more not shown" },
    Regex("最长 (\\d+) 天") to { m -> "Longest ${m.g(1)} days" },
    Regex("(\\d+) 天") to { m -> "${m.g(1)} days" },
    Regex("(\\d+) 条") to { m -> "${m.g(1)} items" },
    Regex("(\\d+) 字节") to { m -> "${m.g(1)} bytes" },
    Regex("筛选 (\\d+)") to { m -> "Filter ${m.g(1)}" },
    Regex("当前统计范围:(.+)") to { m -> "Current range: ${inner(m.g(1))}" },
    Regex("统计范围:(.+)") to { m -> "Range: ${inner(m.g(1))}" },
    Regex("当前:(.+)") to { m -> "Current: ${inner(m.g(1))}" },
    Regex("费用\\((.+?)\\)") to { m -> "Cost (${m.g(1)})" },
    Regex("输入 (\\S+) · 输出 (\\S+)") to { m -> "Input ${m.g(1)} · Output ${m.g(2)}" },
    Regex("近 (\\d+) 天") to { m -> "Last ${m.g(1)} days" },
    Regex("最高:(.+)") to { m -> "Peak: ${inner(m.g(1))}" },
    // 「未知 12.34」:币种缺失时金额前面那半句
    Regex("未知 (.+)") to { m -> "Unknown ${m.g(1)}" },
    // 环形图/图例选中态必须在下面那批「输入 xxx」之前:
    // 否则「缓存命中 已选」会被当成「缓存命中 + 值」,值里那条「已选」就没人翻了
    Regex("(.+) 已选") to { m -> "${inner(m.g(1))} (selected)" },
    // ---- 一档价的完整写法(输入 / 命中 / 未命中 / 输出 × 每 N token) ----
    // 必须排在三段式之前:那条会把「/ 未命中 X」整段吞进「输出」的变量里,英文模式下就留着中文了。
    Regex("单价 输入 (.+) / 命中 (.+) / 未命中 (.+) / 输出 (.+) (.+) 每 (.+) token") to { m ->
      "Unit price: input ${m.g(1)} / hit ${m.g(2)} / miss ${m.g(3)} / output ${m.g(4)} ${m.g(5)} " +
        "per ${m.g(6)} tokens"
    },
    Regex("输入 (.+) / 缓存命中 (.+) / 缓存未命中 (.+) / 输出 (.+) (.+) 每 (.+) token") to { m ->
      "Input ${m.g(1)} / cache hit ${m.g(2)} / cache miss ${m.g(3)} / output ${m.g(4)} ${m.g(5)} " +
        "per ${m.g(6)} tokens"
    },
    Regex("输入 (.+) / 命中 (.+) / 未命中 (.+) / 输出 (.+) (.+) 每 (.+) token") to { m ->
      "Input ${m.g(1)} / hit ${m.g(2)} / miss ${m.g(3)} / output ${m.g(4)} ${m.g(5)} per ${m.g(6)} tokens"
    },
    // 结算行的 token 摘要:「输入 120 / 缓存 300 / 输出 800」
    Regex("输入 (\\S+) / 缓存 (\\S+) / 输出 (\\S+)") to { m ->
      "Input ${m.g(1)} / cache ${m.g(2)} / output ${m.g(3)}"
    },
    // 价格页的一档价摘要(输入 / 命中 / 输出)必须在下面「输入 xxx」之前整句匹配
    Regex("输入 (.+) / 命中 (.+) / 输出 (.+) (.+)") to { m ->
      "Input ${m.g(1)} / Hit ${m.g(2)} / Output ${m.g(3)} ${m.g(4)}"
    },
    // ---- 消费统计(阶段 4-B):规则编辑器与结算细节拼出来的句子 ----
    Regex("「(.+?)」不是合法数字:(.*)", RegexOption.DOT_MATCHES_ALL) to { m ->
      "“${deep(m.g(1))}” is not a valid number: ${m.g(2)}"
    },
    Regex("「(.+?)」不能是负数") to { m -> "“${deep(m.g(1))}” must not be negative" },
    Regex("「(.+?)」不能为空") to { m -> "“${deep(m.g(1))}” is required" },
    Regex("默认档 (.+)") to { m -> "Default tier ${deep(m.g(1))}" },
    Regex("默认档(.+)") to { m -> "Default tier ${deep(m.g(1))}" },
    Regex("时段「(.+?)」(.+)") to { m -> "Window “${deep(m.g(1))}” ${deep(m.g(2))}" },
    Regex("节假日「(.+?)」(.+)") to { m -> "Holiday “${deep(m.g(1))}” ${deep(m.g(2))}" },
    Regex("第 (\\d+) 档") to { m -> "tier ${m.g(1)}" },
    Regex("第 (\\d+) 段") to { m -> "window ${m.g(1)}" },
    Regex("时区 '(.+?)' 不是合法的 IANA ID") to { m -> "'${m.g(1)}' is not a valid IANA time zone id" },
    Regex("(生效|失效)日期在时区 '(.+?)' 下落不到具体时刻") to { m ->
      "The ${if (m.g(1) == "生效") "effective" else "end"} date does not resolve to a moment " +
        "in zone '${m.g(2)}'"
    },
    Regex("时段 id 重复:(.+?)\\(同一档价请合并成一个时段,或改掉 id\\)") to { m ->
      "Duplicate window id ${m.g(1)} (merge windows that share the same rates, or change the id)"
    },
    // 规则差异清单(保存前的确认面板)
    Regex("新建规则:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "New rule: ${deep(m.g(1))}" },
    Regex("时段 (.+?) (.+?) (输入 .* 每 \\d+ token)") to { m ->
      "Window ${m.g(1)} ${deep(m.g(2))} ${deep(m.g(3))}"
    },
    Regex("新增时段 (.+?) (.+?) (每天|周[一二三四五六日](?:,周[一二三四五六日])*)") to { m ->
      "Add window ${m.g(1)} ${deep(m.g(2))} ${deep(m.g(3))}"
    },
    Regex("移除时段 (.+)") to { m -> "Remove window ${m.g(1)}" },
    Regex("新增节假日 (.+?)~(.+)") to { m -> "Add holiday ${m.g(1)}–${m.g(2)}" },
    Regex("移除节假日 (.+?)~(.+)") to { m -> "Remove holiday ${m.g(1)}–${m.g(2)}" },
    Regex("节假日 (.+?)~(.+?) (输入 .* 每 \\d+ token)") to { m ->
      "Holiday ${m.g(1)}–${m.g(2)} ${deep(m.g(3))}"
    },
    Regex("生效期 (.+) → (.+)") to { m -> "Effective ${deep(m.g(1))} → ${deep(m.g(2))}" },
    Regex("范围 (.+) → (.+)") to { m -> "Scope ${deep(m.g(1))} → ${deep(m.g(2))}" },
    Regex("(.+) 适用星期 (.+) → (.+)") to { m ->
      "${m.g(1)} weekdays ${deep(m.g(2))} → ${deep(m.g(3))}"
    },
    Regex("(.+) 时段 (.+) → (.+)") to { m -> "${m.g(1)} window ${deep(m.g(2))} → ${deep(m.g(3))}" },
    Regex("(.+) 计价单位 每 (\\d+) → 每 (\\d+) token") to { m ->
      "${deep(m.g(1))} pricing unit every ${m.g(2)} → every ${m.g(3)} tokens"
    },
    Regex("(.+) 币种 (.+) → (.+)") to { m -> "${deep(m.g(1))} currency ${m.g(2)} → ${m.g(3)}" },
    Regex("(.+) (输入|缓存命中|缓存未命中|输出) (\\S+) (\\S+) → (\\S+) (\\S+)") to { m ->
      "${deep(m.g(1))} ${deep(m.g(2))} ${m.g(3)} ${m.g(4)} → ${m.g(5)} ${m.g(6)}"
    },
    // 生效期:两侧留空时写「最早」「长期」
    Regex("最早 起,至 (.+)") to { m -> "From the beginning to ${deep(m.g(1))}" },
    Regex("(.+?) 起,至 长期") to { m -> "From ${deep(m.g(1))} with no end" },
    Regex("(.+?) 起,至 (.+)") to { m -> "From ${deep(m.g(1))} to ${deep(m.g(2))}" },
    // 时段窗口与适用星期:「09:00-次日 06:00」「周一,周三」
    Regex("(\\d{2}:\\d{2})-次日 (\\d{2}:\\d{2})") to { m -> "${m.g(1)}–next day ${m.g(2)}" },
    Regex("周[一二三四五六日](?:,周[一二三四五六日])*") to { m ->
      m.value.split(",").joinToString(",") { inner(it) }
    },
    // 官方预设的峰谷行:「高峰时段(上午) 09:00-12:00」
    Regex("(.+?) (\\d{2}:\\d{2}-(?:次日 )?\\d{2}:\\d{2})") to { m ->
      "${deep(m.g(1))} ${deep(m.g(2))}"
    },
    // 价格页的操作结果提示
    Regex("操作失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Action failed: ${m.g(1)}" },
    Regex("预览失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Preview failed: ${m.g(1)}" },
    Regex("重算失败:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Recompute failed: ${m.g(1)}" },
    Regex("预设已不存在:(.+)") to { m -> "That preset no longer exists: ${m.g(1)}" },
    Regex("已应用预设 (.+)") to { m -> "Preset applied: ${m.g(1)}" },
    Regex("已复制为我的规则\\(user:(.+?)\\),可在「我的规则」里改单价") to { m ->
      "Copied as your rule (user:${m.g(1)}); you can edit its rates under My rules"
    },
    Regex("已启用 (.+)") to { m -> "Enabled ${m.g(1)}" },
    Regex("已停用 (.+?)\\(数据保留,随时可开\\)") to { m ->
      "Disabled ${m.g(1)} (data kept, turn it back on any time)"
    },
    Regex("已删除规则 (.+);历史结算不受影响") to { m ->
      "Deleted the rule ${m.g(1)}; historical settlements are unaffected"
    },
    Regex("已清除 (\\d+) 条重算结果;原始结算一直没被改动") to { m ->
      "Cleared ${m.g(1)} recompute results; the original charges were never modified"
    },
    Regex("只显示最近 (\\d+) 条;要看更早的记录,换一个更小的时间区间。") to { m ->
      "Only the latest ${m.g(1)} records are shown; pick a narrower time range to see older ones."
    },
    // 结算行的价格快照与筛选摘要
    Regex("本地时间 (.+)") to { m -> "Local time ${m.g(1)}" },
    Regex("规则 id (.+)") to { m -> "Rule id ${deep(m.g(1))}" },
    Regex("规则 (.+)") to { m -> "Rule ${deep(m.g(1))}" },
    Regex("来源 (.+)") to { m -> "Source ${deep(m.g(1))}" },
    Regex("档位 (.+)") to { m -> "Tier ${deep(m.g(1))}" },
    Regex("官方预设 (.+) v(\\d+)") to { m -> "Official preset ${m.g(1)} v${m.g(2)}" },
    Regex("核实 (.+)") to { m -> "Verified ${deep(m.g(1))}" },
    Regex("生效 (.+)") to { m -> "Effective ${deep(m.g(1))}" },
    Regex("扫描 (\\d+) / 估算 (\\d+) / 未估算 (\\d+) / 写入 (\\d+)") to { m ->
      "scanned ${m.g(1)} / priceable ${m.g(2)} / not estimated ${m.g(3)} / written ${m.g(4)}"
    },
    Regex("规则分布:(.*)", RegexOption.DOT_MATCHES_ALL) to { m -> "Rule breakdown: ${m.g(1)}" },
    // 编辑器里的问题清单:「· 默认档「输入价」不能为空」
    Regex("· (.+)") to { m -> "· ${deep(m.g(1))}" },
    // 清除重算结果的确认正文(带区间 / 不带区间两种写法)
    Regex("只清「(.+?)」里 (\\d+) 条记录上的 recomputed_\\* 五列;原始结算一分不动。") to { m ->
      "Only the recomputed_* columns on ${m.g(2)} records inside “${deep(m.g(1))}” are cleared; " +
        "the original charges are untouched."
    },
    Regex("只清 (\\d+) 条记录上的 recomputed_\\* 五列;原始结算一分不动。") to { m ->
      "Only the recomputed_* columns on ${m.g(1)} records are cleared; the original charges are untouched."
    },
    Regex("金额按 BigDecimal 保存,不做浮点四舍五入;四项都按「每 (.+?) token」计。") to { m ->
      "Amounts are stored as BigDecimal with no floating-point rounding; " +
        "all four rates are per ${m.g(1)} tokens."
    },
    Regex("结束时刻早于开始:这段按「次日 (.+?)」算。") to { m ->
      "The end is earlier than the start, so this window runs into the next day until ${m.g(1)}."
    },
    // 明细条目里单列的 token 数:「缓存命中 1.2k」
    Regex("缓存命中 (.+)") to { m -> "Cache hit ${m.g(1)}" },
    Regex("缓存写入 (.+)") to { m -> "Cache write ${m.g(1)}" },
    Regex("推理 (.+)") to { m -> "Reasoning ${m.g(1)}" },
    Regex("输入 (.+)") to { m -> "Input ${m.g(1)}" },
    Regex("输出 (.+)") to { m -> "Output ${m.g(1)}" },
    // ---- 消费统计(阶段 4-B):价格页里由变量拼出来的句子 ----
    Regex("预设包更新日期 (.+)") to { m -> "Preset bundle updated ${m.g(1)}" },
    Regex("更新到 v(\\d+)") to { m -> "Update to v${m.g(1)}" },
    Regex("已重算 (\\d+) 条") to { m -> "${m.g(1)} recomputed" },
    Regex("区间内 (\\d+) 条") to { m -> "${m.g(1)} in this range" },
    Regex("有未知币种的结算,未参与合计") to { m -> "settlements with an unknown currency are excluded from the totals" },
    Regex("原始 (.+)") to { m -> "Original ${m.g(1)}" },
    Regex("重算 (.+)") to { m -> "Recomputed ${m.g(1)}" },
    Regex("每 (\\d+) token · (.+)") to { m -> "per ${m.g(1)} tokens · ${m.g(2)}" },
    // 时段窗口 + 星期(PriceText.window / days 拼出来的一行)
    Regex("(.+) · 每天") to { m -> "${deep(m.g(1))} · every day" },
    Regex("(.+) · 次日 (.+)") to { m -> "${m.g(1)} · next day ${m.g(2)}" },
    Regex("(.+) · (周[一二三四五六日](?:,周[一二三四五六日])*)") to { m ->
      "${deep(m.g(1))} · ${deep(m.g(2))}"
    },
    Regex("(\\d+) 个时段") to { m -> "${m.g(1)} windows" },
    Regex("(\\d+) 个节假日窗口") to { m -> "${m.g(1)} holiday windows" },
    // ---- 消费统计(阶段 4-B):规则编辑器校验文案的后半句 ----
    // 这些句子在模型里是「时段「第 1 档」+ 这里的一句」拼起来的,外层只翻前缀,
    // 后半句要靠 deep() 再走一遍规则表才翻得出来。
    Regex("开始时间必须是 HH:mm\\(00:00-23:59\\)") to { "start time must be HH:mm (00:00-23:59)" },
    Regex("结束时间必须是 HH:mm\\(24:00 表示到当天结束\\)") to {
      "end time must be HH:mm (24:00 means the end of the day)"
    },
    Regex("开始与结束相同,覆盖不到任何时刻\\(整天请写 00:00-24:00\\)") to {
      "start and end are identical, so this window covers no moment (write 00:00-24:00 for the whole day)"
    },
    Regex("适用星期必须在 1\\.\\.7") to { "weekdays must be within 1..7" },
    Regex("开始日期必须是 yyyy-MM-dd") to { "start date must be yyyy-MM-dd" },
    Regex("结束日期必须是 yyyy-MM-dd") to { "end date must be yyyy-MM-dd" },
    Regex("开始日期晚于结束日期") to { "start date is later than the end date" },
    // 差异清单里「默认档 + 半个句子」:外层规则已经吃掉前缀,这里补剩下的变量部分
    Regex("计价单位 每 (\\d+) → 每 (\\d+) token") to { m ->
      "pricing unit every ${m.g(1)} → every ${m.g(2)} tokens"
    },
    Regex("币种 (\\S+) → (\\S+)") to { m -> "currency ${m.g(1)} → ${m.g(2)}" },
    Regex("时区 (.+) → (.+)") to { m -> "Time zone ${m.g(1)} → ${m.g(2)}" },
    // 结算合计行的「历史无价格 N 条」(与「历史数据无价格 N 条」是两个调用点)
    Regex("历史无价格 (\\d+) 条") to { m -> "${m.g(1)} with no price info" },
    // 重算预览的「未估算原因」是「· 状态名:N 条」,状态名要先翻
    Regex("(.+?):(\\d+) 条") to { m -> "${deep(m.g(1))}: ${m.g(2)} items" },
  )
}
