package dev.ringagent.app.ui

import dev.ringagent.app.ActivityFeedItem
import dev.ringagent.app.ChatUiMessage
import dev.ringagent.app.FileTransferSettings
import dev.ringagent.app.LocalVoiceprintStatus
import dev.ringagent.app.MuseSdkUiState
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.app.WhitelistAppPreset
import dev.ringagent.call.RingAppearanceConfig
import dev.ringagent.network.ConnectionState
import dev.ringagent.root.RootGuardRule
import dev.ringagent.root.RootStatus

/** 方案 B 底部三标签主导航。 */
enum class RingMainTab(val title: String) {
    CHAT("对话"),
    FEED("动态"),
    SETTINGS("设置"),
}

/** 独立设置中心二级页面路由。 */
enum class SettingsRoute(val title: String) {
    APPEARANCE("外观与壁纸"),
    DYNAMIC_ISLAND("灵动岛"),
    CONNECTION("连接与配对"),
    VOICE_AND_WAKE("语音与声纹锁"),
    FILES_AND_NOTIFS("文件与通知"),
    ROOT_GUARD("系统保活与引导"),
}

/** 全应用声明式只读状态快照。 */
data class RingAppUiState(
    val appearance: RingAppearanceConfig,
    val wallpaperFeedback: String,
    val connectionState: ConnectionState,
    val museCallActive: Boolean,
    val museUi: MuseSdkUiState,
    val chatMessages: List<ChatUiMessage>,
    val pendingChatCount: Int,
    val isCloudTyping: Boolean,
    val isRecordingChatVoice: Boolean,
    val chatVoiceDurationSec: Float,
    val chatVoiceHint: String,
    val playingTtsMessageId: String?,
    val loadingTtsMessageId: String?,
    val feedItems: List<ActivityFeedItem>,
    val hasOverlayPermission: Boolean,
    val hasNotificationListenerPermission: Boolean,
    val callMode: String,
    val fileSettings: FileTransferSettings,
    val notifForwardEnabled: Boolean,
    val notifWhitelist: Set<String>,
    val notifStats: Pair<Int, Int>,
    val kwsEnabled: Boolean,
    val kwsScreenOnOnly: Boolean,
    val kwsEngineMode: WakeEngineMode,
    val kwsCustomPhrases: String,
    val kwsLiveStatus: String,
    val rootStatus: RootStatus?,
    val rootRuleStates: Map<RootGuardRule, Boolean>,
    val rootActionMsg: String,
    val rootRunning: Boolean,
    val rootForceUnmute: Boolean,
    val museSdkTokenInput: String,
    val museTokenHintMsg: String,
    val wsUrl: String,
    val deviceId: String,
    val deviceToken: String,
    val vpStatus: LocalVoiceprintStatus?,
    val vpMessage: String,
    val isRecordingVp: Boolean,
    val isProcessingVp: Boolean,
    val recordingSec: Float,
)

/** 全应用交互回调集合。 */
data class RingAppActions(
    val onSendChatMessage: (String, ChatUiMessage?) -> Unit,
    val onStartChatVoiceRecord: () -> Unit,
    val onStopAndSendChatVoice: () -> Unit,
    val onCancelChatVoiceRecord: () -> Unit,
    val onPlayMessageTts: (ChatUiMessage) -> Unit,
    val onClearChat: () -> Unit,
    val onDeleteFeedItems: (Set<String>) -> Unit,
    val onClearFeed: () -> Unit,
    val onStartMuseDirectCall: () -> Unit,
    val onWakeupToIsland: () -> Unit,
    val onUpdateAppearance: ((RingAppearanceConfig) -> RingAppearanceConfig) -> Unit,
    val onPickWallpaper: () -> Unit,
    val onClearWallpaper: () -> Unit,
    val onCompleteOnboarding: () -> Unit,
    val onDemoIslandMessage: () -> Unit,
    val onDemoIslandCall: () -> Unit,
    val onDemoIslandFile: () -> Unit,
    val onOpenOverlayPermission: () -> Unit,
    val onOpenFullScreenPermission: () -> Unit,
    val onOpenNotifListenerSettings: () -> Unit,
    val onOpenDefaultAssistantSettings: () -> Unit,
    val onCallModeChange: (String) -> Unit,
    val onFileSettingsChange: (FileTransferSettings) -> Unit,
    val onToggleNotifForward: (Boolean) -> Unit,
    val onToggleNotifPreset: (WhitelistAppPreset, Boolean) -> Unit,
    val onToggleKws: (Boolean) -> Unit,
    val onToggleKwsScreenOnOnly: (Boolean) -> Unit,
    val onChangeKwsEngineMode: (WakeEngineMode) -> Unit,
    val onSaveKwsCustomPhrases: (String) -> Unit,
    val onApplyRootGuard: () -> Unit,
    val onToggleRootRule: (RootGuardRule, Boolean) -> Unit,
    val onRefreshRootRules: () -> Unit,
    val onToggleRootForceUnmute: (Boolean) -> Unit,
    val onMuseSdkTokenInputChange: (String) -> Unit,
    val onSaveMuseSdkToken: () -> Unit,
    val onStartMuseBlePairing: (Boolean) -> Unit,
    val onStopMuseBlePairing: () -> Unit,
    val onUnpairMuse: () -> Unit,
    val onWsUrlChange: (String) -> Unit,
    val onDeviceIdChange: (String) -> Unit,
    val onDeviceTokenChange: (String) -> Unit,
    val onConnectBridge: () -> Unit,
    val onDisconnectBridge: () -> Unit,
    val onToggleVoiceprintRecord: () -> Unit,
    val onToggleVoiceprintLock: (Boolean) -> Unit,
    val onRefreshVoiceprint: () -> Unit,
    val onClearVoiceprint: () -> Unit,
)
