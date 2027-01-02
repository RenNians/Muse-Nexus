// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import dev.ringagent.app.control.PhoneControlPolicy
import org.json.JSONObject

/** 工具隐私授权分组：按能力风险与默认策略区分，方便首次安装用户快速理解。 */
enum class MuseToolRiskTier(
    val title: String,
    val subtitle: String,
    val defaultLabel: String,
) {
    CORE_EXPERIENCE(
        title = "核心伴侣能力",
        subtitle = "以顶部提醒、语音气泡、官方音效、受控文件接收与来电提醒为主，首次安装默认开启，随时可关闭。",
        defaultLabel = "默认开启",
    ),
    PRIVACY_AND_CONTROL(
        title = "隐私读取与设备控制",
        subtitle = "涉及读取手机状态、震动与手电筒、闹钟/倒计时/日程、媒体与音量控制、切换应用或打开外链，首次安装默认关闭，建议按需开启。",
        defaultLabel = "默认关闭",
    ),
    EXPERIMENTAL_CONTROL(
        title = "实验性拓展：受控手机操控",
        subtitle = "高权限受控操控能力，支持无障碍 / ADB (Shizuku) / Root 三引擎自由切换；同时受实验性总开关、空白名单、不可绕过硬黑名单与灵动岛红色急停多重保护，默认全关。",
        defaultLabel = "实验性 · 默认全关",
    ),
}

/** 工具权限与云端官方通道的同步状态，供授权中心吸顶状态条展示。 */
enum class MuseToolSyncStatus(
    val title: String,
    val detail: String,
) {
    IDLE_OFFLINE(
        title = "未连接云端",
        detail = "授权配置已保存在本机，连上云端 Muse 后将自动按当前授权清单注册工具。",
    ),
    SYNCED(
        title = "已与云端同步",
        detail = "云端当前可见的工具清单与下方开关一致，未授权工具已从注册表中移除。",
    ),
    PENDING_DEBOUNCE(
        title = "即将同步到云端…",
        detail = "本机硬拦截已生效；稍停片刻将自动刷新控制通道（不影响进行中的语音通话）。",
    ),
    SYNCING(
        title = "正在同步清单…",
        detail = "正在后台刷新官方控制通道，向云端 Muse 下发最新工具注册表（不影响语音通话）。",
    ),
}

/** 协议层权限刷新决策（纯状态机输出，便于 JVM 单元测试覆盖所有边界）。 */
enum class MuseToolSyncDecision {
    /** 当前状态与已注册快照一致且未强制刷新，或设备未配对，无需任何通道动作。 */
    NO_ACTION,
    /** 已配对但通道尚未建立或已停止，仅落盘等待下次连线时携带新清单。 */
    OFFLINE_STORED_ONLY,
    /** 在线/连接态且存在差异，合并连续开关操作后按防抖窗口后台重建控制通道。 */
    SCHEDULE_DEBOUNCED_RECONNECT,
    /** 立即后台重建官方控制通道（离开授权页冲洗、或用户手动点击「立即同步」）。 */
    IMMEDIATE_RECONNECT,
}

/** 单项原生工具的隐私分级与透明说明。 */
data class MuseToolPrivacySpec(
    val toolId: String,
    val defaultEnabled: Boolean,
    val tier: MuseToolRiskTier,
    val riskBadge: String,
    val privacyImpact: String,
    val boundaryNote: String,
    val guideSummary: String,
)

/**
 * Muse 工具隐私授权纯领域策略（零 Android Framework 依赖）。
 *
 * 统一掌管：
 * 1. 全部原生工具的默认授权策略（5 开 12 关）与风险说明；
 * 2. 协议层 `DeviceDescription.guide` 与注册清单过滤；
 * 3. 执行层二次硬拦截的标准拒绝响应；
 * 4. 能力指纹比对与防抖/通话保护重连决策。
 */
object MuseToolPermissionPolicy {

    /** 连续拨动多个开关时的合并防抖窗口（毫秒）。 */
    const val SYNC_DEBOUNCE_MS: Long = 1_500L

    /** 面向用户的稳定展示顺序（先核心伴侣能力，后隐私与控制能力），与目录 1 对 1 对应。 */
    val specs: List<MuseToolPrivacySpec> = listOf(
        MuseToolPrivacySpec(
            toolId = "nexus.alert",
            defaultEnabled = true,
            tier = MuseToolRiskTier.CORE_EXPERIENCE,
            riskBadge = "顶部提示",
            privacyImpact = "仅在手机顶部灵动岛短暂弹出 3–15 秒卡片，不读取设备隐私，也不修改系统设置。",
            boundaryNote = "仅作视觉轻提醒，不会持续响铃，也不能操作其他应用。",
            guideSummary = "nexus.alert (brief Dynamic Island notification card)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.send_voice",
            defaultEnabled = true,
            tier = MuseToolRiskTier.CORE_EXPERIENCE,
            riskBadge = "对话音频",
            privacyImpact = "仅当云端明确提供现成音频数据时，在 Nexus 聊天列表生成可播放的语音气泡。",
            boundaryNote = "不会开启麦克风，也不会把文本伪造成语音或读取本地录音文件。",
            guideSummary = "nexus.send_voice (deliver caller-supplied audio_base64 as a voice bubble)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.send_file",
            defaultEnabled = true,
            tier = MuseToolRiskTier.CORE_EXPERIENCE,
            riskBadge = "受控接收",
            privacyImpact = "将云端发来的文件或图片推送到灵动岛与对话气泡，遵循文件体积上限与大文件手动确认规则。",
            boundaryNote = "只接收发向手机的文件，不会扫描或上传手机里的本地文件与相册。",
            guideSummary = "nexus.send_file (send a file or image to the phone Dynamic Island with user confirmation for large files)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ring",
            defaultEnabled = true,
            tier = MuseToolRiskTier.CORE_EXPERIENCE,
            riskBadge = "强提醒来电",
            privacyImpact = "触发全屏来电提醒并响铃（支持闹钟唤醒模式），属于高打扰交互；接听后进入官方实时语音。",
            boundaryNote = "不自动接听，也不维护自动重拨；能否跨锁屏弹出仍受系统通知与全屏来电权限约束。",
            guideSummary = "nexus.ring (full-screen incoming call screen for voice conversation or wakeup)",
        ),
        MuseToolPrivacySpec(
            toolId = "sound.play",
            defaultEnabled = true,
            tier = MuseToolRiskTier.CORE_EXPERIENCE,
            riskBadge = "官方音效",
            privacyImpact = "在手机播放云端 Muse 发送的短 MP3 音效或提示音（<=512 KiB、<=30 秒），不读取设备隐私。",
            boundaryNote = "内置回声防护避免误触发唤醒，实时语音/视频通话期间自动静音让路。",
            guideSummary = "sound.play (play a short MP3 chime or sound clip from the Muse VM)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.status",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "隐私读取",
            privacyImpact = "允许云端查询你另行逐项勾选的手机状态（如电量、充电、网络大类、响铃/勿扰、蓝牙音频、媒体播放等）。",
            boundaryNote = "13 项状态字段默认全关；未勾选字段彻底省略，绝不读取聊天记录、联系人、相册、蓝牙设备名或歌名。",
            guideSummary = "nexus.status (read only user-authorized phone status and audio/ringer context fields)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.vibrate",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "触感反馈",
            privacyImpact = "按预设波形震动手机（轻敲、双震、紧急三连震、找手机强震），适合静音时提醒或定位手机。",
            boundaryNote = "仅触发预设有限时长波形，不读取传感器或通知，也无法持续锁死马达。",
            guideSummary = "nexus.vibrate (vibrate the phone with preset tap/double/urgent/find_phone patterns)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.set_alarm",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "系统写入",
            privacyImpact = "直接调用系统时钟应用创建真实的下一次闹钟（可能跳过时钟确认界面静默写入）。",
            boundaryNote = "仅创建单次闹钟，无法读取、修改或删除你手机里已有的其他闹钟。",
            guideSummary = "nexus.set_alarm (schedule a real Android system alarm)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.set_timer",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "系统倒计时",
            privacyImpact = "直接调用系统时钟应用启动一个真实倒计时（1 秒至 24 小时）。",
            boundaryNote = "仅新建倒计时，无法读取或清除你已有的其他计时器。",
            guideSummary = "nexus.set_timer (start a real Android system countdown timer)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.create_event",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "日程草稿",
            privacyImpact = "拉起系统日历的新建日程页面并预填标题、时间与地点，会切换当前前台页面。",
            boundaryNote = "必须由你亲手点击保存才会写入日历，绝不读取你手机里已有的日程安排。",
            guideSummary = "nexus.create_event (open a prefilled Android calendar event draft for user confirmation)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.flashlight",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "硬件控制",
            privacyImpact = "控制手机后置闪光灯打开、关闭、切换或闪烁提示。",
            boundaryNote = "无需申请相机拍照权限，绝不开启摄像头取景或录制。",
            guideSummary = "nexus.flashlight (turn rear flashlight on, off, toggle, or blink)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.media_control",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "媒体控制",
            privacyImpact = "向当前活跃的音乐或视频播放器派发播放/暂停、上一首、下一首系统媒体键。",
            boundaryNote = "只发按键指令，不读取你正在听的歌名、视频标题或播放历史。",
            guideSummary = "nexus.media_control (dispatch play_pause/play/pause/next/previous media keys)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.set_volume",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "音量调节",
            privacyImpact = "调节手机媒体音量（百分比、相对增减或静音），并弹出系统音量条提示。",
            boundaryNote = "仅调整媒体声道，不触碰来电铃声、通话或闹钟音量。",
            guideSummary = "nexus.set_volume (adjust Android media volume with visible system slider)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.open_app",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "前台控制",
            privacyImpact = "按名称或包名直接拉起手机上已安装的应用，会切换当前前台页面并匹配已安装桌面应用列表。",
            boundaryNote = "只负责启动应用，不能替你点击、输入、发送消息或读取应用内页面内容。",
            guideSummary = "nexus.open_app (launch an installed Android app by name or package)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.open_url",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "打开外链",
            privacyImpact = "调用手机默认浏览器打开经过安全校验的公网 HTTPS 网页，会切换当前前台页面。",
            boundaryNote = "严格拒绝 http、javascript、file、intent 与本地/内网 IP，且在灵动岛标明目标域名。",
            guideSummary = "nexus.open_url (open a validated public https:// URL in the default browser)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.navigate",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "地图导航",
            privacyImpact = "通过通用 geo: 协议唤起手机已安装的地图应用搜索或导航到目标地点。",
            boundaryNote = "不绑定特定地图厂商，也不会读取或上报你当前的真实 GPS 位置。",
            guideSummary = "nexus.navigate (open an installed map app via standard geo: URI)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.set_clipboard",
            defaultEnabled = false,
            tier = MuseToolRiskTier.PRIVACY_AND_CONTROL,
            riskBadge = "覆盖剪贴板",
            privacyImpact = "将云端传入的一段文字写入手机系统剪贴板，会直接覆盖你当前剪贴板里原本复制的内容。",
            boundaryNote = "只写入不读取你原有的剪贴板历史，也不会替你自动粘贴到其他应用。",
            guideSummary = "nexus.set_clipboard (copy text into the phone clipboard)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_inspect",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "界面读取",
            privacyImpact = "读取你已手动放行白名单应用的脱敏界面控件树，并在半残无障碍页按需融合本机离线 PP-OCRv5 识别结果分配紧凑 ref 编号。",
            boundaryNote = "锁屏、支付/银行、系统安全设置、FLAG_SECURE 与 Nexus 自身硬拦截，密码/验证码字段强制掩码。",
            guideSummary = "nexus.ui_inspect (read redacted UI tree with ref indices; optional ocr=auto|force|off merges local offline PP-OCRv5 text on partial-a11y screens)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_tap",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "受控点击",
            privacyImpact = "在白名单应用内按 ref 编号、文本或坐标模拟单次点击，顶部灵动岛实时展示并常驻红色急停。",
            boundaryNote = "资金支付、永久删除与系统提权始终弹窗确认，密码框与硬黑名单页面不可点击。",
            guideSummary = "nexus.ui_tap (tap element by ref/text/id/xy in whitelisted app; returns refreshed after_ui by default so avoid redundant ui_inspect)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_swipe",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "受控滑动",
            privacyImpact = "在白名单应用内执行单次平滑滑动翻页，受步间节流与单次会话步数上限约束。",
            boundaryNote = "锁屏、黑名单或未放行应用一律拦截，随时可通过灵动岛一键急停。",
            guideSummary = "nexus.ui_swipe (scroll or swipe inside whitelisted app; returns refreshed after_ui by default)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_input",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "受控输入",
            privacyImpact = "向白名单应用内的非密码输入框填入中英文文本；支持可选清空与提交，ADB/Root 走安全剪贴板粘贴后立即清空恢复。",
            boundaryNote = "严禁向密码框或验证码框输入，本机审计日志绝不留存输入原文。",
            guideSummary = "nexus.ui_input (input Chinese/Unicode text with optional clear_first/submit; returns refreshed after_ui by default)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_key",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "安全导航键",
            privacyImpact = "仅允许触发返回（back）、回桌面（home）与最近任务（recents）三个标准系统导航动作。",
            boundaryNote = "严禁发送任意 Android keycode 或电源/音量硬件按键，随时可急停。",
            guideSummary = "nexus.ui_key (press safe navigation key: back/home/recents; returns after_ui when still in whitelisted app)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_sequence",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "连续动作",
            privacyImpact = "在白名单应用内连续执行 1–5 步基础导航动作（tap/swipe/key/wait），减少云端往返耗时，收尾返回最新脱敏界面快照。",
            boundaryNote = "单批上限 5 步，禁止混入文本输入或截屏；每步独立过白名单、黑名单与锁屏校验，命中需确认动作立即暂停熔断。",
            guideSummary = "nexus.ui_sequence (execute 1-5 safe tap/swipe/key/wait steps in one round-trip with per-step safety checks and final after_ui)",
        ),
        MuseToolPrivacySpec(
            toolId = "nexus.ui_screenshot",
            defaultEnabled = false,
            tier = MuseToolRiskTier.EXPERIMENTAL_CONTROL,
            riskBadge = "高风险截屏",
            privacyImpact = "对白名单非隐私页面采集自适应高清截图（空树自动叠加坐标网格，支持 region 语义分区放大与 crop 局部裁剪）传给云端识别纯图标或画布界面。",
            boundaryNote = "除总开关与本开关外，还必须单独开启 6B 受控截屏子开关；命中 FLAG_SECURE 或黑名单一律硬拒绝。",
            guideSummary = "nexus.ui_screenshot (capture adaptive HD screenshot <=68 KiB with auto coordinate grid, region=top/middle/bottom/top_half/bottom_half, crop, and SoM markers)",
        ),
    )

    private val specsById: Map<String, MuseToolPrivacySpec> = specs.associateBy { it.toolId }

    val allToolIds: Set<String> = MuseToolCatalog.tools.map { it.id }.toSet()

    val defaultEnabledToolIds: Set<String> = specs
        .filter { it.defaultEnabled }
        .map { it.toolId }
        .toSet()

    /** 过滤未知或过期工具 ID，确保状态集合始终落在真实目录内。 */
    fun normalize(rawIds: Collection<String>): Set<String> =
        rawIds.filterTo(LinkedHashSet()) { it in allToolIds }

    /**
     * 结合 6B 实验性手机操控总开关与截屏子开关，计算最终向云端生效的真实授权工具集合。
     * 总开关关闭时，协议层与执行层一律彻底隐藏并硬拦截全部 `nexus.ui_*` 工具。
     */
    fun effectiveEnabledTools(
        enabledToolIds: Set<String>,
        phoneControlMasterEnabled: Boolean = false,
        phoneControlScreenshotEnabled: Boolean = false,
    ): Set<String> {
        val normalized = normalize(enabledToolIds)
        return normalized.filterTo(LinkedHashSet()) { id ->
            when {
                !PhoneControlPolicy.isControlTool(id) -> true
                !phoneControlMasterEnabled -> false
                id == PhoneControlPolicy.SCREENSHOT_TOOL_ID -> phoneControlScreenshotEnabled
                else -> true
            }
        }
    }

    fun specOf(toolId: String): MuseToolPrivacySpec? = specsById[toolId]

    fun specsForTier(tier: MuseToolRiskTier): List<MuseToolPrivacySpec> =
        specs.filter { it.tier == tier }

    fun isEnabled(toolId: String, enabledToolIds: Set<String>): Boolean =
        toolId in allToolIds && toolId in enabledToolIds

    /** 按官方目录顺序返回当前已授权的工具定义。 */
    fun filterEnabledCatalog(enabledToolIds: Set<String>): List<MuseToolSpec> {
        val normalized = normalize(enabledToolIds)
        return MuseToolCatalog.tools.filter { it.id in normalized }
    }

    /**
     * 动态生成发给云端官方 SDK 的 `DeviceDescription.guide` 文本。
     * 只暴露当前已授权工具，杜绝把用户关闭的能力写进设备说明里诱导云端误调用。
     */
    fun buildDeviceGuide(enabledToolIds: Set<String>): String {
        val normalized = normalize(enabledToolIds)
        val authorizedSummaries = MuseToolCatalog.tools
            .filter { it.id in normalized }
            .mapNotNull { tool -> specsById[tool.id]?.guideSummary }
        if (authorizedSummaries.isEmpty()) {
            return "Nexus is the user's Android companion app. " +
                "Currently no nexus.* phone tools are authorized by the user. " +
                "Do not attempt or claim to execute local phone actions unless the user enables them in Nexus Tool Permissions."
        }
        return "Nexus is the user's Android companion app. " +
            "Authorized skills (${authorizedSummaries.size}/${MuseToolCatalog.tools.size}): " +
            authorizedSummaries.joinToString(", ") +
            ". Any omitted nexus.* tool is disabled by the user and will be rejected locally."
    }

    /**
     * 执行层硬拦截的统一拒绝响应：
     * 即使在防抖窗口期、语音通话延后同步期或云端缓存旧技能清单时，仍明确拒绝并说明原因。
     */
    fun buildDisabledPayload(toolId: String): JSONObject {
        val displayName = MuseToolCatalog.tools.firstOrNull { it.id == toolId }?.name ?: toolId
        val locationHint = if (PhoneControlPolicy.isControlTool(toolId)) {
            "Nexus「设置 → Muse 管家 → 实验性手机操控」与「工具隐私授权」"
        } else {
            "Nexus「设置 → Muse 管家 → 工具隐私授权」"
        }
        return JSONObject()
            .put("status", "permission_denied")
            .put("error", "tool_disabled")
            .put("tool", toolId)
            .put(
                "message",
                "用户已在本机关闭「$displayName」（$toolId）或其所属实验性总开关，本机已拒绝执行。" +
                    "请如实告知用户可前往 $locationHint 开启后再试，不要假装已执行，也不要反复重试。",
            )
    }

    /**
     * 计算“已注册到云端协议层”的能力快照指纹。
     *
     * 设计意图：
     * - 仅当真实发送给云端的工具集合或 `nexus.status` 描述（在 `nexus.status` 开启时）发生变化才改变指纹；
     * - 用户在防抖窗口内反复拨回原状态，或在 `nexus.status` 关闭时修改状态子字段，均不会触发无意义的通道重连。
     */
    fun buildCapabilityFingerprint(
        enabledToolIds: Set<String>,
        authorizedStatusFields: Set<DeviceStatusField>,
        phoneControlMasterEnabled: Boolean = false,
        phoneControlScreenshotEnabled: Boolean = false,
    ): String {
        val normalizedTools = effectiveEnabledTools(
            enabledToolIds = enabledToolIds,
            phoneControlMasterEnabled = phoneControlMasterEnabled,
            phoneControlScreenshotEnabled = phoneControlScreenshotEnabled,
        ).sorted()
        val statusPart = if ("nexus.status" in normalizedTools) {
            authorizedStatusFields.map { it.key }.sorted().joinToString(",")
        } else {
            "disabled"
        }
        return "tools=${normalizedTools.joinToString(",")}|status=$statusPart"
    }

    /**
     * 协议层权限变更同步决策（纯函数）。
     *
     * 说明：官方实时语音通话通过 `withCallSession` 独占独立的非注册会话（`registerDevice = false`），
     * 与 `GadgetService` 的控制注册通道（`registerDevice = true`）互不冲突，因此通话期间也可安全在后台刷新清单。
     */
    fun decideCapabilitySync(
        isPaired: Boolean,
        hasRunningLink: Boolean,
        fingerprintChanged: Boolean,
        immediate: Boolean,
        forceResync: Boolean = false,
    ): MuseToolSyncDecision {
        if (!isPaired) return MuseToolSyncDecision.NO_ACTION
        if (!fingerprintChanged && !forceResync) return MuseToolSyncDecision.NO_ACTION
        if (!hasRunningLink) {
            return if (forceResync) {
                MuseToolSyncDecision.IMMEDIATE_RECONNECT
            } else {
                MuseToolSyncDecision.OFFLINE_STORED_ONLY
            }
        }
        return if (immediate || forceResync) {
            MuseToolSyncDecision.IMMEDIATE_RECONNECT
        } else {
            MuseToolSyncDecision.SCHEDULE_DEBOUNCED_RECONNECT
        }
    }
}
