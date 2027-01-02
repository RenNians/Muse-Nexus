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
            summary = "在 Nexus 对话里播放 Muse 回复自带的官方原声，或发送一段已经明确拿到的音频。",
            whenToUse = "仅当调用方已经拿到现成的音频数据（audio_base64）时用于发送；普通语音回复由 Muse 官方原生语音返回，不需要调用本工具。",
            parameters = listOf(
                MuseToolParameter("text", false, "音频对应的文字稿（可选）", "记得喝水"),
                MuseToolParameter("audio_base64", false, "已拿到的 Base64 音频字节（MP3/WAV/M4A）", ""),
            ),
            result = "仅当提供有效音频时生成本机可播放的语音气泡；没有音频数据时返回 audio_required 错误，不修改对话。",
            limits = "本工具不把文本转成语音，不按消息 ID 拉取音频，也不会把下一条文本回复标记成语音。Muse 原生语音回复自带的官方音频由 App 直接下载并播放；手动朗读旧消息仍可能因官方未提供原声而不可用。",
            example = "上游已提供 Base64 音频时，可填 audio_base64 发送；只是想让 Muse 用语音回答时，直接使用官方语音模式，无需调用本工具。",
            sdkDescription = "Deliver caller-supplied audio_base64 as a playable voice bubble. Never call without real audio bytes or to make a future/text reply voice; for spoken replies use Muse native voice mode directly.",
        ),
        MuseToolSpec(
            id = "nexus.status",
            name = "看看手机状态",
            group = "状态与提醒",
            summary = "读取你已授权的手机状态：电量、充电、网络、亮屏/锁屏、响铃与勿扰、蓝牙音频出口、媒体播放与通知转发统计。",
            whenToUse = "适合回答“手机还有多少电”“现在是不是静音/勿扰”“连没连蓝牙耳机”“通知有没有在转发”。",
            parameters = emptyList(),
            result = "只返回已授权的字段（battery_percent、charging、network、screen_on、device_locked、ringer_mode、audio_output、media_playing、机型、系统版本、转发/拦截计数）；未授权或读取不到的键直接省略，不会用 0 或 false 冒充。",
            limits = "所有字段默认关闭，由你在 App 内逐项授权；只读取上述状态，不读取联系人、相册、蓝牙设备名、正在播放的歌名、聊天记录或任意文件，也不能调节电池或网络开关。",
            example = "先帮我看看手机电量、现在是不是静音或连着蓝牙耳机，以及通知转发开了没有。",
            sdkDescription = "Read authorized phone status fields including battery, charging, network, screen/lock, ringer/DND mode, audio output, media playback, and notification counters.",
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
        MuseToolSpec(
            id = "sound.play",
            name = "播放官方音效",
            group = "联系与提醒",
            summary = "在手机扬声器或耳机播放云端 Muse 工作区中的短 MP3 提示音或音效。",
            whenToUse = "适合任务完成提示音、轻音乐提醒或情景短音效。",
            parameters = listOf(
                MuseToolParameter("path", true, "云端 VM 上的 MP3 文件路径", "workspace/chime.mp3"),
            ),
            result = "返回 queued、字节数与播放时长（最长截断至 30 秒）。",
            limits = "仅播放不超过 512 KiB、30 秒以内的 MP3 音频；播放期间自动抑制离线语音唤醒以防回声误触发，通话期间自动静音让路。",
            example = "完成整理后播放一段轻快的提示音告诉我。",
            sdkDescription = "Play an MP3 sound clip from this VM, up to 512 KiB and 30 seconds.",
        ),
        MuseToolSpec(
            id = "nexus.vibrate",
            name = "手机震动反馈",
            group = "状态与提醒",
            summary = "按预设节奏让手机震动，支持轻敲、双震、紧急提醒与找手机强震。",
            whenToUse = "适合静音开会时的无声轻提醒，或者帮用户快速定位放在身边的手机。",
            parameters = listOf(
                MuseToolParameter("pattern", false, "震动波形：tap / double / urgent / find_phone", "double"),
                MuseToolParameter("message", false, "可选提醒文字，非空时同步在灵动岛短暂展示", "该起身喝水啦"),
            ),
            result = "返回 vibrated 与实际执行的震动波形名称。",
            limits = "仅触发预设有限时长波形，不会持续无限震动；若设备无马达或系统禁止震动则返回 unsupported。",
            example = "我现在在开会静音，五分钟后轻震两下提醒我。",
            sdkDescription = "Vibrate the user's phone using a preset pattern (tap, double, urgent, or find_phone) with optional Dynamic Island note.",
        ),
        MuseToolSpec(
            id = "nexus.set_timer",
            name = "设系统倒计时",
            group = "状态与提醒",
            summary = "在手机自带时钟里启动一个真实的系统倒计时。",
            whenToUse = "适合番茄钟、煮面、敷面膜或短时等待等按秒/分钟倒计时的场景。",
            parameters = listOf(
                MuseToolParameter("seconds", true, "倒计时总秒数，整数 1 到 86400（24 小时）", "900"),
                MuseToolParameter("message", false, "倒计时标签", "番茄钟"),
            ),
            result = "成功时返回 timer_started、秒数与中文时长标签。",
            limits = "只创建新的系统倒计时，不读取或删除已有计时器；实际响铃受系统时钟与应用权限策略控制。",
            example = "帮我开一个 25 分钟的番茄钟倒计时。",
            sdkDescription = "Start a real Android system countdown timer for 1 to 86400 seconds.",
        ),
        MuseToolSpec(
            id = "nexus.flashlight",
            name = "手电筒开关",
            group = "手机操作",
            summary = "打开、关闭、切换手机后置闪光灯手电筒，或闪烁 3 次提示。",
            whenToUse = "适合夜间找东西、停电照明，或重要提醒时闪灯辅助提示。",
            parameters = listOf(
                MuseToolParameter("action", true, "控制动作：on / off / toggle / blink", "on"),
            ),
            result = "返回 ok、动作与当前手电筒状态（on / off / blinking）。",
            limits = "无需相机权限即可控制闪光灯；若相机正被其他应用占用或设备无闪光灯，将如实返回失败。",
            example = "帮我打开手机手电筒。",
            sdkDescription = "Turn the phone rear flashlight on, off, toggle it, or blink three times.",
        ),
        MuseToolSpec(
            id = "nexus.media_control",
            name = "控制媒体播放",
            group = "手机操作",
            summary = "向当前活跃的音乐或音视频播放器发送播放/暂停、上一首、下一首指令。",
            whenToUse = "适合听歌或听播客时语音或文字让 Muse 帮忙暂停、继续或切歌。",
            parameters = listOf(
                MuseToolParameter("action", true, "播放控制动作：play_pause / play / pause / next / previous", "play_pause"),
            ),
            result = "返回 dispatched 与实际派发的控制动作。",
            limits = "仅派发系统标准媒体按键，不读取当前歌名、播放列表或播放器页面内容。",
            example = "帮我暂停正在放的音乐。",
            sdkDescription = "Send standard Android media key controls (play_pause, play, pause, next, previous) to the active media player.",
        ),
        MuseToolSpec(
            id = "nexus.set_volume",
            name = "调节媒体音量",
            group = "手机操作",
            summary = "按百分比、相对增减或静音方式调节手机媒体音量，并弹出系统音量条。",
            whenToUse = "适合听歌/看视频时觉得声音太大或太小，让 Muse 帮忙调音量。",
            parameters = listOf(
                MuseToolParameter("level_percent", false, "目标音量百分比（整数 0 到 100）", "40"),
                MuseToolParameter("delta_percent", false, "相对增减百分比（整数 -100 到 100）", "-15"),
                MuseToolParameter("mute", false, "true 表示直接静音，false 表示恢复可听音量", "false"),
            ),
            result = "返回 updated、调节后的音量百分比与系统档位。",
            limits = "仅调节媒体音量（STREAM_MUSIC），不修改通话或闹钟音量；每次调节都会显示系统音量条以便用户直观确认。",
            example = "把手机媒体音量调小一点。",
            sdkDescription = "Adjust Android media volume by target level_percent (0..100), delta_percent (-100..100), or mute flag.",
        ),
        MuseToolSpec(
            id = "nexus.create_event",
            name = "预填系统日程",
            group = "状态与提醒",
            summary = "在系统日历中预填好标题、时间与地点，打开确认页交由用户点击保存。",
            whenToUse = "适合聊到会议、看病、聚餐或行程安排时，快速帮你建好日历草稿。",
            parameters = listOf(
                MuseToolParameter("title", true, "日程标题", "牙科复诊"),
                MuseToolParameter("start_time", true, "开始时间，支持 YYYY-MM-DD HH:mm 或 ISO-8601", "2027-01-05 15:00"),
                MuseToolParameter("duration_minutes", false, "持续分钟数（5 到 1440，默认 60）", "60"),
                MuseToolParameter("location", false, "地点（可选）", "市中心口腔诊所"),
                MuseToolParameter("description", false, "备注说明（可选）", "记得带医保卡"),
            ),
            result = "返回 draft_opened 与解析后的起止时间戳，需用户在系统日历中点击保存。",
            limits = "仅拉起日历新建草稿页，不申请日历读取权限，无法查看、修改或删除你手机里原有的任何日程。",
            example = "帮我在周五下午 3 点建一个“牙科复诊”的日历日程。",
            sdkDescription = "Open the Android system calendar event draft prefilled with title, start_time, optional duration_minutes, location, and description for user confirmation.",
        ),
        MuseToolSpec(
            id = "nexus.open_url",
            name = "打开 HTTPS 网页",
            group = "手机操作",
            summary = "使用手机默认浏览器打开经过安全校验的公网 HTTPS 网页。",
            whenToUse = "适合用户明确要求在手机浏览器中直接打开某篇文档、项目主页或攻略链接。",
            parameters = listOf(
                MuseToolParameter("url", true, "合法的公网 https:// 网址", "https://github.com"),
                MuseToolParameter("title", false, "灵动岛提示中显示的网页简称（可选）", "GitHub"),
            ),
            result = "返回 opened、域名与规范化 URL；非安全协议或本地内网地址会被直接拒绝。",
            limits = "严格仅放行公网 https:// 链接，拦截 http、javascript、file、intent 以及 localhost/内网 IP；会在灵动岛展示打开域名。",
            example = "帮我在手机浏览器里直接打开这个开源项目主页。",
            sdkDescription = "Open a validated public https:// URL in the phone's default browser.",
        ),
        MuseToolSpec(
            id = "nexus.navigate",
            name = "通用地图导航",
            group = "手机操作",
            summary = "通过系统通用 geo: 协议唤起手机已安装的地图应用（高德/百度/腾讯/Google 等）定位或导航。",
            whenToUse = "适合查完餐厅、景点或地址后，直接帮用户在手机地图里打开目的地。",
            parameters = listOf(
                MuseToolParameter("destination", false, "目的地名称或详细地址", "上海虹桥火车站"),
                MuseToolParameter("latitude", false, "目标纬度（-90 到 90，可选）", "31.1940"),
                MuseToolParameter("longitude", false, "目标经度（-180 到 180，可选）", "121.3204"),
            ),
            result = "返回 opened、目的地标签与 geo URI；若手机未安装任何地图应用返回 no_map_app。",
            limits = "destination 与经纬度至少提供一项；不绑定特定地图厂商，也不会读取你的实时定位坐标。",
            example = "帮我打开地图导航到附近评分最高的拉面馆。",
            sdkDescription = "Launch an installed Android map app via standard geo: URI using destination name and/or latitude/longitude coordinates.",
        ),
        MuseToolSpec(
            id = "nexus.ui_inspect",
            name = "读取当前界面结构",
            group = "实验性手机操控",
            summary = "读取白名单前台应用的脱敏扁平控件树，并为可交互元素分配紧凑编号 ref。",
            whenToUse = "在用户明确要求代操作白名单应用时，先观察当前屏幕有哪些按钮、输入框和文本，再决定下一步动作。",
            parameters = emptyList(),
            result = "返回当前包名、引擎、屏幕尺寸与脱敏后的 elements 列表（含 ref、text、desc、id、bounds、flags），并标注界面文字属不可信数据。",
            limits = "受 6B 实验性总开关与应用白名单约束；锁屏、金融支付、系统安全设置、Nexus 自身始终硬拦截，密码/验证码节点强制脱敏。",
            example = "帮我看看当前白名单应用页面里有哪些可点的菜单项。",
            sdkDescription = "Inspect the foreground whitelisted Android app's redacted UI tree with compact ref indices. Blocked on lockscreen, banking, payment, password, and non-whitelisted apps.",
        ),
        MuseToolSpec(
            id = "nexus.ui_tap",
            name = "点击界面控件",
            group = "实验性手机操控",
            summary = "按 ref 编号（推荐）、控件文字/ID 或屏幕坐标点击白名单应用内的目标位置。",
            whenToUse = "读取界面后点击具体按钮、列表项或输入框；执行后旧 ref 自动失效。",
            parameters = listOf(
                MuseToolParameter("ref", false, "最近一次 nexus.ui_inspect 返回的控件编号（优先推荐）", "12"),
                MuseToolParameter("text", false, "按按钮文字或无障碍描述匹配点击", "搜索"),
                MuseToolParameter("resource_id", false, "按控件资源 ID 匹配点击", "btn_search"),
                MuseToolParameter("x", false, "兜底横坐标（像素或 0..1 归一化坐标）", "0.5"),
                MuseToolParameter("y", false, "兜底纵坐标（像素或 0..1 归一化坐标）", "0.5"),
            ),
            result = "返回执行引擎、实际落点坐标与当前会话步数；命中高危动作时需等待用户在灵动岛确认。",
            limits = "禁止点击密码框与硬黑名单页面；资金支付、永久删除与系统提权始终强制在灵动岛弹窗确认，用户点击红色急停立刻锁死会话。",
            example = "帮我在白名单外卖应用里点一下搜索框。",
            sdkDescription = "Tap an element in a whitelisted Android app by ref index (preferred), text, resource_id, or x/y coordinates. Sensitive payment/system actions require confirmation.",
        ),
        MuseToolSpec(
            id = "nexus.ui_swipe",
            name = "滑动当前页面",
            group = "实验性手机操控",
            summary = "按方向（up/down/left/right）或起止坐标平滑滑动白名单应用页面。",
            whenToUse = "需要翻页浏览列表、下滑刷新或左右切换标签页时使用。",
            parameters = listOf(
                MuseToolParameter("direction", false, "语义滑动方向：up / down / left / right", "up"),
                MuseToolParameter("start_x", false, "自定义起点横坐标（像素或 0..1 归一化）", "0.5"),
                MuseToolParameter("start_y", false, "自定义起点纵坐标（像素或 0..1 归一化）", "0.75"),
                MuseToolParameter("end_x", false, "自定义终点横坐标（像素或 0..1 归一化）", "0.5"),
                MuseToolParameter("end_y", false, "自定义终点纵坐标（像素或 0..1 归一化）", "0.25"),
                MuseToolParameter("duration_ms", false, "滑动手势耗时毫秒数（120 到 1200，默认 320）", "320"),
            ),
            result = "返回执行引擎、滑动方向与当前会话步数。",
            limits = "仅在白名单非黑名单前台应用中可用，受步间节流与单次会话步数上限约束。",
            example = "帮我把当前列表向下翻一页。",
            sdkDescription = "Swipe or scroll the current whitelisted Android screen by direction (up/down/left/right) or start/end coordinates.",
        ),
        MuseToolSpec(
            id = "nexus.ui_input",
            name = "向输入框填入文本",
            group = "实验性手机操控",
            summary = "向白名单应用内的非密码输入框填入中英文或 Unicode 文本。",
            whenToUse = "在搜索框、聊天输入框或表单里代填文字时使用；无障碍引擎原生写入，ADB/Root 引擎走安全剪贴板粘贴并立即清空恢复。",
            parameters = listOf(
                MuseToolParameter("text", true, "要输入的纯文本内容（支持中文与常见符号）", "附近口碑好的拉面馆"),
                MuseToolParameter("ref", false, "目标输入框在最近一次 nexus.ui_inspect 中的 ref 编号", "5"),
                MuseToolParameter("target_text", false, "按输入框提示语或标签匹配目标控件", "搜索"),
                MuseToolParameter("resource_id", false, "按输入框资源 ID 匹配目标控件", "et_search"),
            ),
            result = "返回执行引擎、输入字数与当前会话步数；本机审计日志不记录原文内容。",
            limits = "严禁向密码框、验证码框或安全键盘输入；命中高危或审慎确认规则时需先在灵动岛确认。",
            example = "帮我在白名单浏览器搜索框里输入“周末露营清单”。",
            sdkDescription = "Input text (Chinese/Unicode supported) into a non-password field in a whitelisted Android app by ref, text, resource_id, or focused field.",
        ),
        MuseToolSpec(
            id = "nexus.ui_key",
            name = "执行安全导航键",
            group = "实验性手机操控",
            summary = "仅发送白名单内的三个系统导航动作：返回（back）、回到桌面（home）或最近任务（recents）。",
            whenToUse = "在白名单应用操作过程中需要返回上一页或退出当前页面时使用。",
            parameters = listOf(
                MuseToolParameter("key", true, "仅允许：back / home / recents", "back"),
            ),
            result = "返回执行引擎、按键名与当前会话步数。",
            limits = "绝不暴露电源键、音量硬件或任意 Android keycode；锁屏、急停或非白名单场景一律拒绝。",
            example = "帮我返回上一页。",
            sdkDescription = "Press a safe Android navigation key (back, home, or recents) while operating a whitelisted app.",
        ),
        MuseToolSpec(
            id = "nexus.ui_screenshot",
            name = "受控界面截屏",
            group = "实验性手机操控",
            summary = "对白名单非隐私页面采集压缩截图（可选叠加 SoM 控件编号框），辅助识别纯图标或画布界面。",
            whenToUse = "仅当控件树缺少文字标签（如地图、自定义画布或纯图标页）且用户单独开启高风险截屏子开关时使用。",
            parameters = listOf(
                MuseToolParameter("som_overlay", false, "是否在截图上叠加可交互控件的 ref 编号框（默认跟随本机设置）", "true"),
            ),
            result = "返回压缩后的 JPEG Base64、宽高尺寸与 SoM 标号数量（体积严格控制在官方通道单帧安全上限内）。",
            limits = "拥有独立高风险子开关且默认关闭；遇到系统 FLAG_SECURE 隐私页、锁屏、金融支付或非白名单应用一律硬拒绝。",
            example = "如果当前白名单画布页面控件树看不清，再拍一张带标号的受控截图。",
            sdkDescription = "Capture a compressed screenshot (optional SoM ref overlay) of a whitelisted non-secure Android screen when the high-risk screenshot toggle is enabled.",
        ),
    )

    val groups: List<String> get() = tools.map { it.group }.distinct()

    /** 给云端 Muse 的紧凑能力速查，只列当前已授权且真实存在的参数与边界。 */
    fun promptCheatSheet(
        enabledToolIds: Set<String> = tools.map { it.id }.toSet(),
    ): String = buildString {
        val authorizedTools = MuseToolPermissionPolicy.filterEnabledCatalog(enabledToolIds)
        appendLine("【Nexus 手机工具速查】以下能力由你调用 nexus.* 工具完成，不是随口承诺。")
        if (authorizedTools.isEmpty()) {
            appendLine("- 当前未开启任何 nexus.* 手机端工具；请勿假装执行手机本地操作。")
            return@buildString
        }
        authorizedTools.forEach { tool ->
            val params = tool.parameters.joinToString("，") { p ->
                if (p.required) "${p.name}（必填）" else p.name
            }.ifBlank { "无参数" }
            appendLine("- ${tool.id}｜${tool.summary} 参数：$params。边界：${tool.limits}")
        }
    }
}
