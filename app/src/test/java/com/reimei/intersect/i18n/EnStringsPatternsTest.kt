package com.reimei.intersect.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 带变量的文案规则的单元测试。
 *
 * 这里测的不是「翻得好不好」,而是**规则有没有匹配上**:这类句子的中文由 `${}` 拼出来,
 * 拼完就查不到整句,只能靠正则反查。正则里错一个字符(比如全角/半角逗号写岔)不会编译报错,
 * 界面上的表现只是英文模式下原样显示中文 —— 从别处很难发现。
 */
class EnStringsPatternsTest {

  private val cjk = Regex("[\\u4e00-\\u9fff]")

  /**
   * 直接复用生产逻辑([translate]):整句表 → 规则表 → 分段。
   *
   * 不在这里另抄一份:规则表的顺序与分段兜底都是行为的一部分,抄错了测试照样绿、界面照样漏翻。
   */
  private fun translate(zh: String): String = com.reimei.intersect.i18n.translate(zh)

  /** 传进来的中文是界面真会拼出来的样子;翻完不该还是中文。 */
  private fun assertTranslated(zh: String): String {
    val en = translate(zh)
    assertNotEquals("「$zh」没有匹配到任何规则", zh, en)
    assertFalse("「$zh」翻完仍含中文:$en", cjk.containsMatchIn(en))
    return en
  }

  /**
   * 一批句子一次性验完,失败时把所有漏翻的句子一起报出来。
   *
   * 逐个断言的话一次只会看到第一条失败,改一条跑一遍,几十条句子要跑几十遍。
   */
  private fun assertAllTranslated(samples: List<String>) {
    val failures = samples.mapNotNull { zh ->
      val en = translate(zh)
      when {
        en == zh -> "「$zh」没有匹配到任何规则"
        cjk.containsMatchIn(en) -> "「$zh」翻完仍含中文:$en"
        else -> null
      }
    }
    assertTrue("共 ${failures.size} 处没翻好:\n" + failures.joinToString("\n"), failures.isEmpty())
  }

  @Test
  fun `回滚确认正文会翻译成英文`() {
    // 文案改成整句后不再拼条数,走整句表;标题与确认按钮同名,共用一条
    assertEquals(
      "All messages after this one will be deleted. This cannot be undone. Continue?",
      assertTranslated("将删除此消息之后的所有消息。此操作不可撤销,确定继续吗?")
    )
    assertEquals("Confirm rollback", assertTranslated("确认回滚"))
  }

  @Test
  fun `回滚确认不再有带条数的旧文案`() {
    // 旧的「从这条起的 N 条」规则与条目都要清掉,免得改回去又插值拼出查不到的中文
    assertFalse("整句表里还留着「回滚到这里」", EnStrings.exact.containsKey("回滚到这里"))
    assertTrue(
      "规则表里还留着「从这条起的」",
      EnStrings.patterns.none { it.first.pattern.contains("从这条起的") }
    )
  }

  @Test
  fun `删除确认正文会翻译成英文`() {
    assertEquals(
      "The 4 selected messages will be deleted and cannot be recovered.",
      assertTranslated("选中的 4 条消息将被删除,且无法恢复。")
    )
  }

  @Test
  fun `记忆库的带变量文案都会翻译`() {
    // 轮数、长度上限都由常量拼进来,这里填的是它们实际会拼出的值
    val samples = listOf(
      "正在总结前 20 轮对话...",
      "上次总结失败:timed out",
      "总结失败:HTTP 500",
      "总结完成 · 实际 391 token",
      "上限 400 token · 实际 391 token",
      "最大 400 token",
      "每 20 轮对话自动总结一次;这是长度上限,实际长度在 250 token 到该值之间按内容浮动。",
      "每聊完 20 轮会自动总结一次,总结之后这些轮的原文不再发给模型,只发总结。",
      "占位符:{target} 长度上限、{min} 长度下限(固定 250)。写成空文本会退回内置模板。",
      "已选择 3 条",
      "名称、性格、身份 · 已填写 2 项",
      "已用 1200 / 4000 字符",
    )
    samples.forEach { assertTranslated(it) }
  }

  @Test
  fun `控制台的带变量文案会翻译`() {
    val samples = listOf(
      "已登记 3 件 · 对话提到名称时自动补充简介",
      "已复制 5 行到剪贴板",
      "保存失败:/data/local/tmp/x.txt",
      "已保存:/storage/emulated/0/backup.zip",
      "没有可用的 API KEY。请到「我 → API KEY 管理」里添加一条与 https://api.example.com 地址匹配的配置。",
    )
    samples.forEach { assertTranslated(it) }
  }

  @Test
  fun `回滚确认只翻半句的死条目已经删掉`() {
    // 上一版只登记了「这条消息以及它之后的」这半句:插值拼出来的整句永远查不到它,留着只是坑
    assertFalse(EnStrings.exact.containsKey("这条消息以及它之后的"))
  }

  @Test
  fun `本轮新增的两句提示会翻译`() {
    assertTranslated("这条消息已经不在了。")
    assertTranslated("本轮总结期间删过消息或回滚过,结果已作废")
  }

  @Test
  fun `导演模式面板与会话回显的文案会翻译`() {
    // 面板里的静态标签
    listOf("导演模式", "时间", "地点", "天气", "未设定").forEach { assertTranslated(it) }
    // 拒绝原因与回显(由常量拼出来,只能靠规则反查)
    listOf(
      "时间要写成 2026.5.6 8:22 或 第三纪 +302.5.6 8:22,这次没有写时钟",
      "地点最多 40 个字,这次没有写时钟",
      "场景没有变化,没有写时钟",
      "没有改场景:AI 无权写入时钟:只能给建议,执行必须由导演发起",
      "已更新场景:\n<2026.1.1 8:22变更2026.1.2 9:40>",
    ).forEach { assertTranslated(it) }
  }

  @Test
  fun `世界观与背景相关文案会翻译`() {
    listOf(
      "世界观",
      "背景",
      "法则体系",
      "势力分布",
      "经济架构",
      "历史与重大事件",
      // 角色信息页「世界观」那一行的两种形态(由 Worldview 拼出来,只能靠整句表与规则表反查)
      "还没填写 · 法则体系 / 势力分布 / 经济架构 / 历史与重大事件",
      "已填 2/4 · 法则体系 / 势力分布 / 经济架构 / 历史与重大事件",
      "填写这个角色的来历与处境(可留空)",
      "创建后可用",
      "扮演模式",
      "点选后进入该模式的功能页,完成后按最后进入的模式创建",
      // 创建流程里草稿页的标题带模式名
      "角色信息 · 角色代入",
      "角色信息 · 本体代入",
      // 填写页的占位文案
      "可留空,比如:这个世界没有神,一切力量都要以记忆为代价",
      "可留空,比如:北境军府与商会联盟对峙,教团在两方之间卖消息",
      "可留空,比如:以盐为硬通货,长途贸易全走河运,税按船算",
      "可留空,比如:十七年前的断河之战之后,旧王族再没出现过",
      "可留空,比如:出身铁匠铺,十六岁进城当学徒,如今欠着一笔还不上的债",
      // 两页底部的纪律说明
      "这四项只在本机记录,不会发给模型;你的每一次对话仍只带名称、身份与性格。",
      "只在本机记录,不会发给模型。",
    ).forEach { assertTranslated(it) }
  }

  @Test
  fun `基准时间与纪年相关文案会翻译`() {
    // 角色信息页的时间管理器、它打开的那一页、编辑器提示与错误
    listOf(
      "基准时间(程序设定的)",
      "基准时间",
      "格式不对",
      "看不懂这个时间:年份可带正负号,纪年名不能含数字",
      "正负号 + 纪年 + 年.月.日 时:分,如 第三纪 +302.5.6 8:22",
      "基准时间是程序设定的开局时刻;改它只改当前的时刻,以前的时间记录不会被动。清空就是回到出厂基准 2026.1.1 8:00。",
    ).forEach { assertTranslated(it) }
    // 导演面板的格式提示已换成带纪年的版本
    assertFalse(EnStrings.exact.containsKey("时间要写成 2026.5.6 8:22"))
  }

  @Test
  fun `时间管理器双模式的分字段文案都会翻译`() {
    // 附录 A 的双模式输入:模式名、字段名、提示与校验原因都是界面文案,英文模式下不能留中文
    listOf(
      "现实", "架空", "纪年名", "年", "月", "日", "时", "分", "将保存为",
      "现实:公元纪年,按 公元 年 / 月 / 日 / 时 / 分 填写",
      "架空:填纪年名与 年 / 月 / 日 / 时 / 分",
      "自由文本,最多 10 个字;不含数字,不含「公元前」「公元后」",
      "负数 = 公元前,如 -200;正数可写 +500 或 500",
      "负数 = 该纪年之前,如 -200;正数可写 +500 或 500",
      "纪年名必须填", "纪年名最多 10 个字", "纪年名不能含数字",
      "纪年名不能含「公元前」或「公元后」",
      "年份要填 -9999 到 9999 的整数,可带正负号",
      "月份要填 1 到 12 的整数",
      "这一天在这个月里不存在",
      "小时要填 0 到 23 的整数",
      "分钟要填 0 到 59 的整数",
      "基准时间是程序设定的开局时刻;改它只改当前的时刻,以前的时间记录不会被动。现实用公元纪年,架空用自定义纪年;负数年份表示在那之前。",
      // 附录 B:默认导出路径导出前的授权引导
      "需要文件访问权限",
      "导出会写到 Download/intersect。请先授予「所有文件访问权限」,回来后再导出一次。",
    ).forEach { assertTranslated(it) }
  }

  @Test
  fun `备份页的带变量文案都会翻译`() {
    // 四张卡片的统计行、删除确认、导入标题、恢复结果与导出完成提示都是拼出来的,只能靠规则反查
    val samples = listOf(
      "当前共有 2 条聊天记录(共 20 条消息)。",
      "当前共有 4 个角色卡。",
      "当前共有 31 条记忆(4 个角色)。",
      "当前共有 1 个模型配置。",
      "已清空 2 个会话的全部聊天记录。",
      "本机的 2 个会话及其中的 20 条消息会全部删除,无法恢复。\n\n角色卡、记忆库与模型配置不受影响。",
      "导入聊天记录",
      "导入角色卡",
      "导入记忆库",
      "导入模型配置",
      "应用版本 1.2.3",
      "应用版本 未知",
      // 备份规模概览:一份文件只装一类内容,所以每次只会出现其中一句
      "2 个角色",
      "1 个会话(2 条消息)",
      "31 条记忆",
      "1 个模型配置",
      // 恢复结果
      "角色 +1 / 更新 0",
      "会话 +1 / 补充 2(3 条消息)",
      "记忆 +2",
      "模型配置 +1 / 更新 0",
      // 「我」自己的名片:整包卡片上的补充说明、规模概览与恢复结果
      "还会带上你自己的头像、昵称、签名与在线状态。",
      "你的个人资料",
      "个人资料已恢复",
      "已保存到你选择的位置:\nintersect-chats-20240101-120000.json",
    )
    samples.forEach { assertTranslated(it) }
  }

  @Test
  fun `备份用量提示和恢复结果完整翻译`() {
    val usagePolicy = "覆盖模式也不会清空本机用量。本机调用流水或未计量事件非空时跳过用量恢复;仅前台采样非空时保留采样并恢复用量。备份缺少用量时保留本机数据"
    val descriptions = listOf(
      "合并:保留本机全部数据,只补充备份里多出来的角色、消息与配置;你自己的头像、昵称、签名与在线状态会换成备份里的。" + usagePolicy,
      "覆盖:本机的角色卡、聊天记录(含记忆)与模型配置会被备份内容整份替换;你自己的头像、昵称、签名与在线状态也会换成备份里的。" + usagePolicy,
    )
    descriptions.forEach { zh ->
      val en = assertTranslated(zh)
      assertTrue(en.contains("call logs or unmetered events"))
      assertTrue(en.contains("foreground samples"))
      assertTrue(en.contains("backup lacks usage"))
    }
    assertEquals("Could not read usage records; this backup does not contain them", translate("用量记录读取失败,此备份不包含用量记录"))
    assertAllTranslated(listOf(
      "用量记录未包含在备份中,已保留本机数据",
      "用量记录已恢复 0 条",
      "用量记录已恢复 12 条",
      "用量记录已恢复 12 条;前台采样本机已有记录,已跳过",
      "用量记录已跳过:本机已有调用流水记录",
      "用量记录已跳过:本机已有未计量事件记录",
      "用量记录已跳过:本机已有调用流水 / 未计量事件记录",
      "用量记录恢复失败,已保留本机数据:用量库版本不兼容",
      "用量记录恢复失败,已保留本机数据:用量表字段不兼容: call_logs",
      "角色 +1 / 更新 0 · 用量记录已恢复 12 条",
    ))
    assertEquals("Failed to restore usage records; local data was kept: disk error", translate("用量记录恢复失败,已保留本机数据:disk error"))
  }

  @Test
  fun `备份不再出现加密与口令相关文案`() {
    // 备份已改成明文 .json,这些句子留在表里只会让人以为还有加密功能
    listOf(
      "口令加密",
      "用 6 位数字口令加密整份备份",
      "未加密",
      "备份口令",
      "备份口令必须是 6 位数字",
    ).forEach { assertFalse("翻译表里还留着「$it」", EnStrings.exact.containsKey(it)) }
  }

  @Test
  fun `空间管理器的随行人数会翻成英文`() {
    // 行内数字由 "$followers 人" 拼出来,只能靠规则反查
    assertEquals("3 people", assertTranslated("3 人"))
    assertEquals("0 people", assertTranslated("0 人"))
  }

  @Test
  fun `顶栏状态条的词与好感度都会翻译`() {
    // 数值→词表里的每个词都要登记:顶栏那一行是界面文案,英文模式下不能留中文
    listOf(
      "已逝", "濒死", "濒危", "重伤", "轻伤", "康健",
      "饱足", "微饿", "饥饿", "极度饥饿",
      "未知之地",
    ).forEach { assertTranslated(it) }
    // 好感度是带占位符的模板:整串登记,替换由 t() 完成(所以这里直接查表)
    assertEquals("Affinity {0}", EnStrings.exact["好感 {0}"])
  }

  @Test
  fun `前置模型设置页的文案都会翻译`() {
    // 静态文案:四个取值(三档模式 + 跟随会话)
    listOf(
      "前置模型",
      "关闭(默认)",
      "智能触发",
      "每轮分析",
      "触发间隔",
      "跟随会话",
      "关闭:不跑前置模型,一次请求都不发。",
      "智能触发:每隔若干轮跑一次,间隔在下面选。",
      "每轮分析:每条回复落地后都跑一次,最贵也最细。",
      "它只给出状态提案,正式状态要经过程序校验才会写入;失败或超时都不影响主聊天。",
      "没有可用的 API KEY 时不会运行。",
    ).forEach { assertTranslated(it) }
    // 间隔档位由常量拼出来,只能靠规则反查
    listOf("每 10 轮", "每 20 轮", "每 30 轮", "每 50 轮").forEach { assertTranslated(it) }
    assertEquals("Every 20 rounds", translate("每 20 轮"))
  }

  @Test
  fun `用量页的关闭按钮不会被前置模型的关闭档抢走`() {
    // 中文当 key 的表里同一个「关闭」只能是一个意思:用量页那个是「关掉面板」,不能翻成 Off
    assertEquals("Close", translate("关闭"))
  }

  @Test
  fun `消费统计页的静态文案都会翻译`() {
    // 五个页签、三块旧卡片、设置面板、明细分段:英文模式下不许留中文
    listOf(
      "消费统计", "总览", "角色卡", "趋势", "明细", "统计设置",
      "金额口径", "总 Token", "估算费用", "Token 消耗趋势", "构成占比", "消耗排行", "使用习惯",
      "连续天数", "活跃天数", "前台采样时长", "已计量", "未计量", "未估算", "缓存命中",
      "缓存写入", "推理", "延迟", "流式", "请求结果", "计量状态", "计价状态", "模型角色",
      "原始结算", "现价重算", "导出 JSON", "单价(旧口径兼容)", "价格规则与预设",
      "这段时间没有流水", "这段时间没有未计量事件", "只有一天的数据,不画曲线",
    ).forEach { assertTranslated(it) }
  }

  @Test
  fun `消费统计页带数字的句子靠规则翻译`() {
    // 这些句子由 ${} 拼出来,整句查不到,只能靠 matchEntire 的规则反查
    assertEquals("3 not estimated", assertTranslated("未估算 3 条"))
    assertEquals("2 not metered", assertTranslated("未计量 2 条"))
    assertEquals("7 with no price info", assertTranslated("历史数据无价格 7 条"))
    assertEquals("12 items", assertTranslated("12 条"))
    assertEquals("5 days", assertTranslated("5 天"))
    assertEquals("Longest 9 days", assertTranslated("最长 9 天"))
    assertEquals("4 characters · tap a row for details", assertTranslated("共 4 个角色 · 点一行看详情"))
    assertEquals("2 more not shown", assertTranslated("另有 2 项未显示"))
    assertEquals("Range: This month", assertTranslated("统计范围:本月"))
    assertEquals("Cost (CNY)", assertTranslated("费用(CNY)"))
    assertEquals("Filter 3", assertTranslated("筛选 3"))
    // 「排序按 ...」不再靠规则反查:调用点先把「单币种金额(CNY)」翻好再套外层模板(见下面那条测试)
    assertEquals("Cache hit (selected)", assertTranslated("缓存命中 已选"))
  }

  @Test
  fun `基准时间带具体时刻时只翻前缀`() {
    // 「第三纪」是用户起的纪年名,属于数据不是文案,翻完必须原样保留
    assertEquals("Base time · 第三纪 +302.5.6 8:22", translate("基准时间 · 第三纪 +302.5.6 8:22"))
    // 没起纪年名(公元)时整行没有中文残留
    assertEquals("Base time · -302.5.6 8:22", assertTranslated("基准时间 · -302.5.6 8:22"))
  }

  @Test
  fun `消费统计页拼出来的句子都会翻译`() {
    // 这些都是运行时用 ${} 拼出来的:整句表里查不到,只能靠规则表认。
    // 规则里逗号写成全角、少一个空格,界面表现都只是「英文模式下还是中文」,很难从别处发现。
    listOf(
      "已按现价重算 12 条历史流水(原结算结果保留)",
      "存在 3 种币种,按币种分行,不做跨币种合计",
      "共 7 个角色 · 点一行看详情",
      "今日 · 与列表同一范围",
      "历史数据无价格 4 条",
      "未估算 2 条",
      "未计量 5 条",
      "另有 9 项未显示",
      "最长 21 天",
      "482 条",
      "2048 字节",
      "筛选 2",
      "当前统计范围:近 30 天",
      "统计范围:本月",
      "当前:本周",
      "费用(USD)",
      "输入 1.2k · 输出 800",
      "最高:¥12.34",
      "未知 12.34",
      "缓存命中 1.2k",
      "缓存写入 900",
      "推理 300",
      "输入 1.2k",
      "输出 800",
      // 环形图里被选中那一片:名称 + 「已选」,名称本身要再查一次整句表
      "缓存命中 已选",
    ).forEach { assertTranslated(it) }
    // 币种缺失时金额前面写「未知」,不能留着中文
    assertEquals("Unknown <0.01", assertTranslated("未知 <0.01"))
  }

  @Test
  fun `消费统计页的短标签都有英文`() {
    listOf(
      "总览", "角色卡", "趋势", "明细",
      "服务商", "筛选", "清除", "清除筛选", "应用", "币种",
      "按周", "是", "否",
      "成功", "未知", "未知模型", "请求失败",
      "主模型", "记忆", "修复",
      "已计量", "未计量",
    ).forEach { assertTranslated(it) }
  }

  @Test
  fun `角色卡费用排行未知金额文案翻译`() {
    assertEquals("Amount in this currency is unknown", translate("该币种金额未知"))
    assertEquals("No estimated amounts; cost ranking is unknown", translate("没有已估算金额,费用排行未知"))
  }

  @Test
  fun `消费统计页把模板先翻好再填变量`() {
    // 这几句的中文由调用点先拼出来再交给 Text:不能指望规则表,必须整句表里有模板
    fun template(zh: String, vararg args: String): String {
      val en = EnStrings.exact[zh] ?: return zh
      return args.foldIndexed(en) { index, acc, arg -> acc.replace("{$index}", arg) }
    }
    assertEquals("Sorted by Token; currencies are never added up", template("排序按 {0},不跨币种相加", "Token"))
    assertEquals(
      "Sorted by single-currency amount (USD); currencies are never added up",
      template("排序按 {0},不跨币种相加", template("单币种金额({0})", "USD"))
    )
    assertEquals("Estimated cost: ¥1.23 · $0.40", template("估算费用:{0}", "¥1.23 · $0.40"))
  }

  @Test
  fun `消费统计页的设置面板口径说明整段翻译`() {
    // 四行说明是字符串拼接后一次交给 Text 的,整段查得到才翻得出来
    val zh =
      "· 金额按原始币种分行显示,不同币种不相加,不做汇率换算。\n" +
        "· 未估算的请求没有金额,不显示 0.00(它们不是花了 0 元)。\n" +
        "· 历史流水缺少币种时显示「未知」,不冒充任何一种货币。\n" +
        "· 原始结算结果与「按现价重算」并存,重算不覆盖原始结算。"
    val en = assertTranslated(zh)
    assertEquals(4, en.split("\n").size)
    assertTrue(en.contains("\"Unknown\""))
  }

  @Test
  fun `价格配置页的固定文案都有英文`() {
    listOf(
      "官方预设", "我的规则", "历史结算", "官方价格预设", "我的价格规则",
      "未应用", "已应用", "有新版本", "已被你修改", "复制为我的规则", "恢复默认",
      "新增规则", "规则冲突", "还没有价格规则", "类型", "单价", "生效期",
      "现价重算", "原始结算", "差额", "重算时间", "原始状态",
      "按现价重算", "清除重算结果", "重算记录", "加载更多",
      "新增价格规则", "编辑价格规则", "启用这条规则", "匹配范围", "计价单位",
      "峰谷 / 高级时段", "节假日窗口", "生效日期", "备注", "下一步",
      "确认价格变更", "确认保存", "重算预览", "重算结果", "执行重算",
      "清除后这些记录只显示原始结算金额,想再看得重新重算一次。",
    ).forEach { assertTranslated(it) }
  }
  @Test
  fun `价格配置页的金额与计数摘要能翻`() {
    assertEquals("Preset bundle updated 2026-01-01", translate("预设包更新日期 2026-01-01"))
    assertEquals("Update to v3", translate("更新到 v3"))
    assertEquals("12 recomputed", translate("已重算 12 条"))
    assertEquals("30 in this range", translate("区间内 30 条"))
    assertEquals("Original USD", translate("原始 USD"))
    assertEquals("Recomputed CNY", translate("重算 CNY"))
    assertEquals("per 1000000 tokens · CNY", translate("每 1000000 token · CNY"))
    assertEquals(
      "Input 2 / Hit 0.2 / Output 8 CNY",
      translate("输入 2 / 命中 0.2 / 输出 8 CNY")
    )
    assertEquals("2 windows", translate("2 个时段"))
    assertEquals("3 holiday windows", translate("3 个节假日窗口"))
  }

  @Test
  fun `价格配置页的操作提示会翻译`() {
    // 这些句子由 error.message / 模型名拼出来,整句查不到,只能靠规则反查
    assertAllTranslated(
      listOf(
      "操作失败:disk I/O error",
      "预览失败:disk I/O error",
      "重算失败:disk I/O error",
      "已应用预设 DeepSeek V4 Pro",
      "预设已不存在:deepseek-flash",
      "已复制为我的规则(user:deepseek-flash),可在「我的规则」里改单价",
      "已启用 deepseek-chat",
      "已停用 deepseek-chat(数据保留,随时可开)",
      "已删除规则 deepseek-chat;历史结算不受影响",
      "已清除 12 条重算结果;原始结算一直没被改动",
      "只显示最近 500 条;要看更早的记录,换一个更小的时间区间。",
      "你改过这条规则,官方更新不会覆盖它",
      "已恢复官方默认价",
      "这条预设没有可恢复的官方规则",
      "这条预设还没有应用,先「应用」或「复制」再改",
      "规则已保存",
      "规则未变化",
      "规则已保存;历史结算按原快照保留,可用「历史结算」重算",
      )
    )
  }

  @Test
  fun `价格配置页的一档价与快照行会翻译`() {
    // 四个单价的完整写法:三段式那条正则会把「/ 未命中 X」吞进「输出」,必须先整句匹配到
    assertEquals(
      "Input 2 / cache hit 0.2 / cache miss 0.2 / output 8 CNY per 1000000 tokens",
      assertTranslated("输入 2 / 缓存命中 0.2 / 缓存未命中 0.2 / 输出 8 CNY 每 1000000 token")
    )
    assertEquals(
      "Input 2 / hit 0.2 / miss 0.2 / output 8 CNY per 1000000 tokens",
      assertTranslated("输入 2 / 命中 0.2 / 未命中 0.2 / 输出 8 CNY 每 1000000 token")
    )
    assertEquals(
      "Unit price: input 2 / hit 0.2 / miss 0.2 / output 8 CNY per 1000000 tokens",
      assertTranslated("单价 输入 2 / 命中 0.2 / 未命中 0.2 / 输出 8 CNY 每 1000000 token")
    )
    assertEquals("Input 1200 / cache 300 / output 800", assertTranslated("输入 1200 / 缓存 300 / 输出 800"))
    // 结算行的筛选项与快照(档位名是用户数据,这里换成 ASCII 才验得出「只翻界面文案」)
    assertAllTranslated(
      listOf(
      "区间内 30 条 · 未估算 4 条 · 历史无价格 7 条 · 有未知币种的结算,未参与合计",
      "核实 2026-11-29 · 生效 2026-12-01 · v2",
      "规则 user:p-1 v2",
      "来源 用户配置",
      "档位 Peak",
      "本地时间 2026-01-01 10:00 (Asia/Shanghai)",
      "官方预设 deepseek-flash v1",
      "来源 官方预设 · 核实 2026-11-29",
      "固定价格 · 全天同一档",
      "高峰时段(上午) 09:00-12:00 · 高峰时段(下午) 14:00-18:00",
      "币种不同,不比较",
      "这笔没有价格快照(历史数据)",
      "重算也算不出来",
      "未重算",
      )
    )
  }

  @Test
  fun `价格配置页的时间与星期文案会翻译`() {
    assertAllTranslated(
      listOf(
      "一直有效",
      "最早 起,至 2026-12-31",
      "2026-01-01 起,至 长期",
      "2026-01-01 起,至 2026-12-31",
      "每天",
      "周一",
      "周日",
      "周一,周三",
      "周一,周二,周三,周四,周五",
      "09:00-18:00 · 每天",
      "09:00-18:00 · 周一,周三",
      "22:00-次日 06:00",
      "22:00-次日 06:00 · 每天",
      "第 1 档",
      "第 2 段",
      "启用",
      "已停用",
      )
    )
    assertEquals("Mon,Wed", assertTranslated("周一,周三"))
    assertEquals("22:00–next day 06:00", assertTranslated("22:00-次日 06:00"))
  }

  @Test
  fun `规则编辑器的校验与差异文案会翻译`() {
    assertAllTranslated(
      listOf(
      "「输入价」不是合法数字:abc",
      "「缓存未命中价」不是合法数字:1.2.3",
      "「输出价」不能是负数",
      "「缓存命中价」不能为空",
      "「输入价」不能为空",
      "「输出价」不能为空",
      "计价币种不能为空",
      "计价单位必须是大于 0 的整数",
      "规则 id 不能为空",
      "默认档「输入价」不能为空",
      "时段「第 1 档」「输入价」不能为空",
      "节假日「第 1 段」「输出价」不能是负数",
      "时段「第 1 档」开始时间必须是 HH:mm(00:00-23:59)",
      "时段「第 1 档」结束时间必须是 HH:mm(24:00 表示到当天结束)",
      "时段「第 1 档」开始与结束相同,覆盖不到任何时刻(整天请写 00:00-24:00)",
      "时段「第 1 档」适用星期必须在 1..7",
      "节假日「第 1 段」开始日期必须是 yyyy-MM-dd",
      "节假日「第 1 段」结束日期必须是 yyyy-MM-dd",
      "节假日「第 1 段」开始日期晚于结束日期",
      "时区 'Mars/Base' 不是合法的 IANA ID",
      "生效日期在时区 'Mars/Base' 下落不到具体时刻",
      "失效日期在时区 'Mars/Base' 下落不到具体时刻",
      "生效日期必须是 yyyy-MM-dd",
      "失效日期必须是 yyyy-MM-dd",
      "生效日期必须早于失效日期",
      "规则为停用状态,不会参与计价",
      "时段 id 重复:p-540-1080-all(同一档价请合并成一个时段,或改掉 id)",
      // 差异清单
      "新建规则:任意服务商 · 任意配置 · *",
      "默认档 输入 CNY 2 → CNY 3",
      "默认档 计价单位 每 1000000 → 每 1000 token",
      "默认档 币种 CNY → USD",
      "时段 Peak 09:00-18:00 输入 2 / 缓存命中 0.2 / 缓存未命中 0.2 / 输出 8 CNY 每 1000000 token",
      "新增时段 Morning 09:00-12:00 周一,周二,周三,周四,周五",
      "移除时段 Morning",
      "新增节假日 2026-02-17~2026-02-23",
      "移除节假日 2026-02-17~2026-02-23",
      "节假日 2026-02-17~2026-02-23 输入 2 / 缓存命中 0.2 / 缓存未命中 0.2 / 输出 8 CNY 每 1000000 token",
      "生效期 一直有效 → 2026-01-01 起,至 2026-12-31",
      "范围 任意服务商 · 任意配置 · * → DeepSeek · api.deepseek.com · deepseek-chat",
      "Peak 时段 09:00-18:00 → 22:00-次日 06:00",
      "Peak 适用星期 周一,周二 → 每天",
      "默认档 输入 CNY 2 → USD 3",
      "已启用",
      "已停用",
      )
    )
  }

  @Test
  fun `价格配置页重算与清除面板的文案会翻译`() {
    assertAllTranslated(
      listOf(
      "只清「近 7 天」里 12 条记录上的 recomputed_* 五列;原始结算一分不动。",
      "只清 12 条记录上的 recomputed_* 五列;原始结算一分不动。",
      "金额按 BigDecimal 保存,不做浮点四舍五入;四项都按「每 1000000 token」计。",
      "结束时刻早于开始:这段按「次日 06:00」算。",
      "结束时刻必须晚于开始;跨午夜请让结束时刻小于开始时刻。",
      "规则 id user:p-1 · v0 · 来源 用户配置",
      "01-01 10:00 · 近 7 天 · 扫描 30 / 估算 26 / 未估算 4 / 写入 26",
      "规则分布:user:p-1=3,deepseek-flash=1",
      "· 默认档「输入价」不能为空",
      "重算没有跑完(数据库读写失败)。原始数据未改动。",
      "只写 recomputed_* 五列:原始金额、cost、价格快照都不会被改动。",
      "清除后这些记录只显示原始结算金额,想再看得重新重算一次。其它时间区间的重算结果不受影响。",
      "清除后这些记录只显示原始结算金额,想再看得重新重算一次。",
      "这个区间没有可重算的流水。",
      "空=输入价",
      "输入价",
      "缓存命中价",
      "缓存未命中价",
      "输出价",
      "失效日期",
      )
    )
  }

  @Test
  fun `价格页只翻界面文案不管用户填的名字`() {
    // 档位名、规则 id、模型名都是数据:翻了就等于篡改用户输入
    assertEquals("Tier 高峰", translate("档位 高峰"))
    assertEquals("Rule id user:p-1", translate("规则 id user:p-1"))
    assertEquals("Source Official presets", translate("来源 官方预设"))
  }

  @Test
  fun `规则行的单价与时段数量摘要会翻译`() {
    // UsageRuleItem.rateText 由「一档价 + N 个时段 + N 个节假日窗口」拼成一行,
    // 只能靠「 · 」拆段逐段翻:任何一段翻不出来,英文模式下那一行就留着中文
    assertEquals(
      "Input 2 / cache hit 0.2 / cache miss 0.2 / output 8 CNY per 1000000 tokens · " +
        "2 windows · 3 holiday windows",
      assertTranslated(
        "输入 2 / 缓存命中 0.2 / 缓存未命中 0.2 / 输出 8 CNY 每 1000000 token · 2 个时段 · 3 个节假日窗口"
      )
    )
    // 重算预览的「未估算原因」:状态名 + 条数
    assertEquals("· Not estimated: 4 items", assertTranslated("· 未估算:4 条"))
  }

  @Test
  fun `翻译表里没有重复登记同一句中文`() {
    // 中文原文是 key:同一个 key 出现两次时后者会静默覆盖前者,
    // 而漏掉的往往是前一处页面的语义(如「恢复默认」既被当成 Reset 又被当成 Restore default)。
    val source = java.io.File("src/main/java/com/reimei/intersect/i18n/EnStrings.kt")
    assertTrue("找不到 EnStrings.kt:${source.absolutePath}", source.isFile)
    val text = source.readText()
    val body = text.substring(text.indexOf("val exact"), text.indexOf("val patterns"))
    val key = Regex("^\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s+to\\s", RegexOption.MULTILINE)
    val seen = mutableSetOf<String>()
    val duplicates = mutableListOf<String>()
    key.findAll(body).forEach { match ->
      if (!seen.add(match.groupValues[1])) duplicates.add(match.groupValues[1])
    }
    assertTrue("重复登记的文案:$duplicates", duplicates.isEmpty())
  }
}
