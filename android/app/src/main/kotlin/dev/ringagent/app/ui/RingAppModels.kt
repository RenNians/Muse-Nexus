package dev.ringagent.app.ui

import dev.ringagent.app.ActivityFeedItem
import dev.ringagent.app.ChatUiMessage
import dev.ringagent.app.FileTransferSettings
import dev.ringagent.app.InboundVoicePlaybackState
import dev.ringagent.app.LocalVoiceprintStatus
import dev.ringagent.app.MuseTurnState
import dev.ringagent.app.MuseSdkUiState
import dev.ringagent.app.PendingChatImage
import dev.ringagent.app.VoiceprintSensitivity
import dev.ringagent.app.WakeEngineMode
import dev.ringagent.app.WallpaperFeedbackTone
import dev.ringagent.call.RingAppearanceConfig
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
    FILES("文件传输"),
    NOTIFICATION_FORWARDING("通知转发"),
    TOOL_PERMISSIONS("工具隐私授权"),
    PHONE_CONTROL("实验性手机操控"),
    ROOT_GUARD("系统保活与引导"),
}

/** 端侧声纹锁当前后台处理阶段，避免录入/自测/清空按钮文案串台。 */
enum class VoiceprintWorkState {
    IDLE,
    ENROLLING,
    VERIFYING,
    CLEARING,
}

/** 全应用声明式只读状态快照。 */
data class RingAppUiState(
    val appearance: RingAppearanceConfig,
    val wallpaperFeedback: String,
    val wallpaperFeedbackTone: WallpaperFeedbackTone,
    val museCallActive: Boolean,
    val museUi: MuseSdkUiState,
    val chatMessages: List<ChatUiMessage>,
    val pendingChatCount: Int,
    /** 云端整轮任务的实时阶段；直到所有后台任务结束才退出工作态。 */
    val cloudTurnState: MuseTurnState,
    val isRecordingChatVoice: Boolean,
    val isPreparingChatVoice: Boolean,
    val chatVoiceDurationSec: Float,
    val chatVoiceHint: String,
    /** 输入栏里已选中、尚未发送的图片（准备中/就绪/失败）。 */
    val pendingChatImages: List<PendingChatImage>,
    val playingTtsMessageId: String?,
    val loadingTtsMessageId: String?,
    val inboundPlayback: InboundVoicePlaybackState,
    val feedItems: List<ActivityFeedItem>,
    val hasOverlayPermission: Boolean,
    val hasAccessibilityIslandPermission: Boolean,
    val hasFullScreenPermission: Boolean,
    val hasNotificationListenerPermission: Boolean,
    val hasRecordAudioPermission: Boolean,
    val hasBluetoothPermission: Boolean,
    val hasPostNotificationsPermission: Boolean,
    val hasBatteryOptimizationIgnored: Boolean,
    val fileSettings: FileTransferSettings,
    val notifForwardEnabled: Boolean,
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
    val vpStatus: LocalVoiceprintStatus?,
    val vpMessage: String,
    val isRecordingVp: Boolean,
    val isTestingVp: Boolean,
    val isProcessingVp: Boolean,
    val vpWorkState: VoiceprintWorkState = VoiceprintWorkState.IDLE,
    val recordingSec: Float,
    val vpTestResult: String,
    val vpTestPassed: Boolean?,
)

/** 全应用交互回调集合。 */
data class RingAppActions(
    /** 一次提交文字与已就绪的待发送图片 ID；图片由主线程持有并在发送链路里落为消息。 */
    val onSendChatDraft: (String, ChatUiMessage?, List<String>) -> Unit,
    val onRetryChatMessage: (ChatUiMessage) -> Unit,
    val onEditAndResendChatMessage: (ChatUiMessage, String) -> Unit,
    val onStartChatVoiceRecord: () -> Unit,
    val onStopAndSendChatVoice: () -> Unit,
    val onCancelChatVoiceRecord: () -> Unit,
    val onPickChatImages: (List<android.net.Uri>) -> Unit,
    val onRemovePendingChatImage: (String) -> Unit,
    val onPlayMessageTts: (ChatUiMessage) -> Unit,
    val onSeekMessageTts: (messageId: String, positionMs: Long) -> Unit,
    val onSetMessageTtsSpeed: (messageId: String, speed: Float) -> Unit,
    val onToggleInboundAudio: (ChatUiMessage, dev.ringagent.app.ChatInboundAudio) -> Unit,
    val onSeekInboundAudio: (audioId: String, positionMs: Long) -> Unit,
    val onSetInboundAudioSpeed: (audioId: String, speed: Float) -> Unit,
    val onRetryInboundAudio: (cloudMessageId: String, audioId: String) -> Unit,
    val onSubmitWidgetSelection: (cloudMessageId: String, widgetId: String, label: String) -> Unit,
    val onRetryInboundImage: (cloudMessageId: String, imageId: String) -> Unit,
    val onDownloadInboundFile: (transferId: String) -> Unit,
    val onCancelInboundFile: (transferId: String) -> Unit,
    val onOpenInboundFile: (transferId: String, forceChooser: Boolean) -> Unit,
    val onClearChat: () -> Unit,
    val onDeleteFeedItems: (Set<String>) -> Unit,
    val onClearFeed: () -> Unit,
    val onStartMuseDirectCall: () -> Unit,
    val onStartMuseVideoCall: () -> Unit,
    val onWakeupToIsland: () -> Unit,
    val onUpdateAppearance: ((RingAppearanceConfig) -> RingAppearanceConfig) -> Unit,
    val onPickWallpaper: () -> Unit,
    val onClearWallpaper: () -> Unit,
    val onCompleteOnboarding: () -> Unit,
    val onDemoIslandMessage: () -> Unit,
    val onDemoIslandCall: () -> Unit,
    val onDemoIslandFile: () -> Unit,
    val onDemoIslandMultiFile: () -> Unit,
    val onDemoIslandThinking: () -> Unit,
    val onDemoIslandWakeup: () -> Unit,
    val onOpenOverlayPermission: () -> Unit,
    val onOpenAccessibilitySettings: () -> Unit,
    val onOpenFullScreenPermission: () -> Unit,
    val onOpenNotifListenerSettings: () -> Unit,
    val onOpenDefaultAssistantSettings: () -> Unit,
    val onRequestCorePermissions: () -> Unit,
    val onRequestBluetoothPermission: () -> Unit,
    val onRequestMicrophonePermission: () -> Unit,
    val onOpenBatteryOptimizationSettings: () -> Unit,
    val onOpenAppDetailsSettings: () -> Unit,
    val onFileSettingsChange: (FileTransferSettings) -> Unit,
    val onToggleNotifForward: (Boolean) -> Unit,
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
    val onForceReconnectMuse: () -> Unit,
    val onOpenOfficialMuseApp: () -> Unit,
    val onFlushToolPermissionSync: () -> Unit,
    val onForceSyncToolPermissions: () -> Unit,
    val onUnpairMuse: () -> Unit,
    val onToggleVoiceprintRecord: () -> Unit,
    val onToggleVoiceprintSelfTest: () -> Unit,
    val onCancelVoiceprintCapture: () -> Unit = {},
    val onToggleVoiceprintLock: (Boolean) -> Unit,
    val onChangeVoiceprintSensitivity: (VoiceprintSensitivity) -> Unit,
    val onRefreshVoiceprint: () -> Unit,
    val onClearVoiceprint: () -> Unit,
)
