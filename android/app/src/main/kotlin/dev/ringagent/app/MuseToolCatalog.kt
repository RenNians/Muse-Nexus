package dev.ringagent.app

/** 工具参数说明，供帮助页面和提示词生成复用。 */
data class MuseToolParameter(
    val name: String,
    val required: Boolean,
    val description: String,
    val example: String = "",
)

/** Nexus 向云端 Muse 注册的一项原生设备能力。 */
data class MuseToolSpec(
    val id: String,
    val name: String,
    val group: String,
    val summary: String,
    val whenToUse: String,
    val parameters: List<MuseToolParameter>,
    val result: String,
    val limits: String,
    val example: String,
    val sdkDescription: String,
)

/**
 * Nexus 原生工具的唯一事实来源。
 * 官方 device.skills 注册、应用内手册和个性化提示词都从这里取值，避免三处各写一份后逐渐失真。
 */
object MuseToolCatalog {
    val tools: List<MuseToolSpec> = listOf(
        MuseToolSpec(
            id = "nexus.ring",
            name = "给我打电话",
            group = "联系与提醒",
            summary = "让手机弹出全屏来电，接起后直接和 Muse 实时语音。",
            whenToUse = "适合叫醒、重要提醒或想让 Muse 主动开口的场景。",
            parameters = listOf(
                MuseToolParameter("caller_name", false, "来电显示名称", "Muse"),
                MuseToolParameter("mode", false, "normal 为普通来电；alarm_wakeup 为闹钟唤醒式强提醒", "alarm_wakeup"),
                MuseToolParameter("greeting_text", false, "来电页显示的原因或开场说明", "该起床啦"),
            ),
            result = "手机进入响铃状态；接听后由官方实时语音通道接通。",
            limits = "需要已配对、通知与全屏来电权限；是否能跨锁屏全屏取决于系统授权。重拨时机由 Muse 根据用户设定自行决定，App 不维护重呼状态机。",
            example = "模式用 alarm_wakeup，来电原因写“该起床啦”，我接起后你再用官方语音提醒我今天的安排。",
            sdkDescription = "Ring the user's Android phone with a full-screen incoming call screen.",
        ),
        MuseToolSpec(
            id = "nexus.send_voice",
            name = "发一条语音气泡",
            group = "联系与提醒",
            summary = "在 Nexus 对话里留下可播放的官方原声语音消息。",
            whenToUse = "适合不方便看屏幕，或想收到一条能反复听的语音时。",
            parameters = listOf(
                MuseToolParameter("text", false, "语音对应的文字内容", "记得喝水"),
                MuseToolParameter("audio_base64", false, "内联 Base64 音频（MP3/WAV/M4A）", ""),
                MuseToolParameter("message_id", false, "官方云端消息 ID，用于拉取官方原声", ""),
            ),
            result = "生成语音气泡，或把紧接着的文本回复标记为语音气泡。",
            limits = "三个音频相关参数都不填时，仅把接下来约 30 秒内的文本回复渲染为官方原声语音气泡。",
            example = "直接说一句语音晚安，并让它以语音气泡留在对话里。",
            sdkDescription = "Deliver a voice message bubble in Nexus chat. Pass audio_base64 or message_id if available, or call this right before your spoken text reply so Nexus renders your reply as a playable official-voice bubble.",
        ),
        MuseToolSpec(
            id = "nexus.status",
            name = "看看手机状态",
            group = "状态与提醒",
            summary = "读取你已授权的手机状态：电量、充电、网络、亮屏/锁屏与通知转发统计。",
            whenToUse = "适合回答“手机还有多少电”“是不是没连网”“通知有没有在转发”。",
            parameters = emptyList(),
            result = "只返回已授权的字段（battery_percent、charging、network、screen_on、device_locked、机型、系统版本、转发/拦截计数）；未授权或读取不到的键直接省略，不会用 0 或 false 冒充。",
            limits = "所有字段默认关闭，由你在 App 内逐项授权；只读取上述状态，不读取联系人、相册、聊天记录或任意文件，也不能调节电池或网络开关。",
            example = "先帮我看看手机电量、是否在充电，以及通知转发开了没有。",
            sdkDescription = "Read phone battery, charging, network type, screen/lock state, and notification filter counters.",
        ),
        MuseToolSpec(
            id = "nexus.alert",
            name = "灵动岛提醒",
            group = "状态与提醒",
            summary = "在手机顶部弹出短暂的提醒卡片。",
            whenToUse = "适合已经在看手机时的轻提醒，例如喝水、久坐起来活动。",
            parameters = listOf(
                MuseToolParameter("title", true, "简短标题", "喝水时间"),
                MuseToolParameter("message", true, "提醒正文", "起来喝几口水吧"),
                MuseToolParameter("accent", false, "强调色：sky / emerald / amber / rose", "sky"),
                MuseToolParameter("duration_sec", false, "展示时长，整数 3 到 15 秒", "6"),
            ),
            result = "灵动岛显示卡片并记入动态。",
            limits = "是短暂视觉提示，不会像系统闹钟一样持续响铃；需要悬浮窗权限。",
            example = "下午三点用琥珀色提醒我站起来活动一下。",
            sdkDescription = "Show a brief notification card on the phone's top Dynamic Island.",
        ),
        MuseToolSpec(
            id = "nexus.set_alarm",
            name = "设系统闹钟",
            group = "状态与提醒",
            summary = "在手机自带时钟里创建一个真实的系统闹钟。",
            whenToUse = "适合起床、午睡、吃药等必须准时响铃的场景。",
            parameters = listOf(
                MuseToolParameter("hour", true, "小时，24 小时制，0 到 23", "7"),
                MuseToolParameter("minute", true, "分钟，0 到 59", "30"),
                MuseToolParameter("message", false, "闹钟标签", "起床啦"),
            ),
            result = "成功时返回 scheduled 和 24 小时制时间；非法时间返回 invalid_time。",
            limits = "只负责创建下一次系统闹钟，不管理重复周期、贪睡与重呼；具体响铃受系统时钟与厂商策略控制。",
            example = "帮我定明天早上 7:30 的闹钟，标签写“起床啦”。",
            sdkDescription = "Schedule a real Android system alarm on the user's phone.",
        ),
        MuseToolSpec(
            id = "nexus.open_app",
            name = "打开应用",
            group = "手机操作",
            summary = "按应用名称或包名打开手机上已安装的应用。",
            whenToUse = "适合用户说“帮我打开微信/网易云音乐”。",
            parameters = listOf(
                MuseToolParameter("app", true, "中文名、英文别名或 Android 包名", "微信"),
            ),
            result = "成功返回 launched 与包名；找不到返回 not_found。",
            limits = "只能启动已安装应用，不能替用户点击、输入、发送消息或读取应用内容。",
            example = "打开网易云音乐。",
            sdkDescription = "Launch an installed Android app by Chinese/English name or package name.",
        ),
        MuseToolSpec(
            id = "nexus.set_clipboard",
            name = "写入剪贴板",
            group = "手机操作",
            summary = "把一段文字放进手机剪贴板，并弹一条灵动岛提示。",
            whenToUse = "适合把地址、文案或要点交给用户，让用户到别的应用里直接粘贴。",
            parameters = listOf(
                MuseToolParameter("text", true, "要复制的文字", "记得带伞"),
                MuseToolParameter("label", false, "剪贴板标签", "Nexus"),
            ),
            result = "返回 copied 和文字长度。",
            limits = "会覆盖当前剪贴板内容；只有用户主动粘贴到其他应用后才会出现在那里。",
            example = "把这段话复制到剪贴板，方便我粘贴到微信。",
            sdkDescription = "Copy text into the user's Android clipboard and show a Dynamic Island toast.",
        ),
        MuseToolSpec(
            id = "nexus.send_file",
            name = "发送文件到手机",
            group = "手机操作",
            summary = "把文件或图片送到 Nexus 灵动岛，可保存到手机。",
            whenToUse = "适合把图片、文档或资料交给用户随身查看。",
            parameters = listOf(
                MuseToolParameter("file_name", true, "带扩展名的文件名", "plan.pdf"),
                MuseToolParameter("url", false, "直接 HTTPS 下载地址", ""),
                MuseToolParameter("content_base64", false, "小文件的内联 Base64 内容", ""),
                MuseToolParameter("mime_type", false, "MIME 类型", "application/pdf"),
                MuseToolParameter("size_bytes", false, "文件字节数", "1024"),
                MuseToolParameter("caption", false, "灵动岛上显示的短备注", "今日计划"),
            ),
            result = "返回受理状态与 transfer_id，下载进度和确认在灵动岛完成。",
            limits = "url 与 content_base64 至少提供一个；小文件在用户设置的上限内可自动下载，大文件需用户在灵动岛确认。",
            example = "把整理好的行程做成 PDF 发到我手机上。",
            sdkDescription = "Send a file or image to the user's phone Dynamic Island. Small files within cap auto-download; large files prompt confirmation.",
        ),
    )

    val groups: List<String> get() = tools.map { it.group }.distinct()

    /** 给云端 Muse 的紧凑能力速查，只列真实存在的参数与边界。 */
    fun promptCheatSheet(): String = buildString {
        appendLine("【Nexus 手机工具速查】以下能力由你调用 nexus.* 工具完成，不是随口承诺。")
        tools.forEach { tool ->
            val params = tool.parameters.joinToString("，") { p ->
                if (p.required) "${p.name}（必填）" else p.name
            }.ifBlank { "无参数" }
            appendLine("- ${tool.id}｜${tool.summary} 参数：$params。边界：${tool.limits}")
        }
    }
}
