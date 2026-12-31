package dev.ringagent.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.LiquidGlassBackground
import dev.ringagent.call.LiquidGlassCard
import dev.ringagent.call.LiquidStatusPill
import dev.ringagent.network.ConnectionState
import dev.ringagent.root.RootGuardManager
import dev.ringagent.root.RootStatus
import kotlinx.coroutines.launch

/**
 * 灵响 RingAgent 主界面（iOS Liquid Glass 质感重构版）。
 *
 * 布局层次：
 * 1. 顶部极简品牌栏与双通道在线状态胶囊；
 * 2. 真·念念官方语音直连主卡片（含官方原声 / 自定义音色双模式切换与一键拨号）；
 * 3. 全局顶部灵动岛悬浮窗与全屏来电权限快捷卡片；
 * 4. 手机端本地声纹锁（Silero VAD + CAM++ 端侧推理，完整保留）；
 * 5. 可折叠的高级配置抽屉（Muse SDK 配对管理、LA VPS 桥接参数），日常主页清爽无干扰。
 */
class MainActivity : ComponentActivity() {

    private lateinit var voiceprintRecorder: VoiceprintSampleRecorder
    private var hasOverlayPermission by mutableStateOf(false)
    private var hasNotificationListenerPermission by mutableStateOf(false)

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* 权限授权结果由系统自动生效 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        voiceprintRecorder = VoiceprintSampleRecorder(this)
        hasOverlayPermission = Settings.canDrawOverlays(this)
        hasNotificationListenerPermission = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)

        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            needed.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissionsLauncher.launch(needed.toTypedArray())

        val prefs = getSharedPreferences("ringagent_p0_prefs", MODE_PRIVATE)
        val defaultWs = "wss://your-bridge-domain.example/ws/v1/device"
        val vpEngine = OnDeviceVoiceprintEngine.getInstance(this)
        val museController = MuseGadgetController.getInstance(this)
        val fileTransferManager = FileTransferManager(this)
        val wakeWordController = OfflineWakeWordController(this)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val scope = rememberCoroutineScope()
                val state by RingAgentForegroundService.connectionState.collectAsState()
                val museCallActive by RingAgentForegroundService.museCallActive.collectAsState()
                val museUi by museController.uiState.collectAsState()

                var wsUrl by remember { mutableStateOf(prefs.getString("ws_url", defaultWs) ?: defaultWs) }
                var deviceId by remember { mutableStateOf(prefs.getString("device_id", "oneplus-ace3") ?: "oneplus-ace3") }
                var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "") ?: "") }
                var callMode by remember {
                    mutableStateOf(
                        prefs.getString(
                            RingAgentForegroundService.PREF_CALL_MODE,
                            RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL,
                        ) ?: RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                    )
                }
                var museSdkTokenInput by remember { mutableStateOf("") }
                var museTokenHintMsg by remember { mutableStateOf("") }
                var fileSettings by remember { mutableStateOf(fileTransferManager.loadSettings()) }
                var notifForwardEnabled by remember { mutableStateOf(NotificationForwardingStore.isEnabled(this)) }
                var notifWhitelist by remember { mutableStateOf(NotificationForwardingStore.getWhitelist(this)) }
                var notifStats by remember { mutableStateOf(NotificationForwardingStore.getStats(this)) }
                var kwsEnabled by remember { mutableStateOf(wakeWordController.isEnabled()) }
                var kwsScreenOnOnly by remember { mutableStateOf(wakeWordController.isScreenOnOnly()) }
                var rootStatus by remember { mutableStateOf<RootStatus?>(null) }
                var rootActionMsg by remember { mutableStateOf("") }
                var rootRunning by remember { mutableStateOf(false) }
                var rootForceUnmute by remember { mutableStateOf(RootGuardManager.isForceUnmuteAlarmEnabled(this)) }

                // 手机端本地声纹锁状态
                var vpStatus by remember { mutableStateOf<LocalVoiceprintStatus?>(null) }
                var vpMessage by remember { mutableStateOf("正在初始化端侧声纹引擎...") }
                var isRecordingVp by remember { mutableStateOf(false) }
                var isProcessingVp by remember { mutableStateOf(false) }
                var recordingSec by remember { mutableFloatStateOf(0f) }

                fun refreshLocalVoiceprintStatus() {
                    scope.launch {
                        val st = vpEngine.getStatus()
                        vpStatus = st
                        vpMessage = when {
                            !st.ready -> st.loadError.ifBlank { "本地声纹引擎未就绪" }
                            !st.enabled -> "声纹锁已关闭（自定义音色通话将直通服务端）"
                            st.enrolled -> "已生效（已录 ${st.enrolledCount} 句 · 旁人声音直接在手机端拦截）"
                            else -> "模型已就绪，录制 3 句你的声音即可开启端侧声纹锁"
                        }
                    }
                }

                fun enrollCollectedPcmLocally(pcmBytes: ByteArray) {
                    isProcessingVp = true
                    vpMessage = "正在手机本地提取 CAM++ 声纹特征..."
                    scope.launch {
                        vpEngine.enrollPcm(pcmBytes)
                            .onSuccess { newCount ->
                                vpStatus = LocalVoiceprintStatus(
                                    ready = true,
                                    enabled = vpEngine.isLockEnabled(),
                                    enrolled = newCount > 0,
                                    enrolledCount = newCount,
                                )
                                vpMessage = if (newCount >= 3) {
                                    "已录入第 $newCount 句，端侧声纹锁已全面生效"
                                } else {
                                    "已录入第 $newCount/3 句，建议再录 ${3 - newCount} 句不同语气的话"
                                }
                            }
                            .onFailure { err ->
                                vpMessage = "录入失败：${err.message ?: "未知错误"}"
                            }
                        isProcessingVp = false
                    }
                }

                LaunchedEffect(Unit) {
                    refreshLocalVoiceprintStatus()
                    museController.refreshState()
                    if (museController.uiState.value.isPaired) {
                        museController.ensureLinkRunning()
                    }
                    rootStatus = RootGuardManager.checkRootStatus()
                }

                RingAgentHomeScreen(
                    connectionState = state,
                    museCallActive = museCallActive,
                    museUi = museUi,
                    hasOverlayPermission = hasOverlayPermission,
                    hasNotificationListenerPermission = hasNotificationListenerPermission,
                    callMode = callMode,
                    fileSettings = fileSettings,
                    notifForwardEnabled = notifForwardEnabled,
                    notifWhitelist = notifWhitelist,
                    notifStats = notifStats,
                    kwsEnabled = kwsEnabled,
                    kwsScreenOnOnly = kwsScreenOnOnly,
                    rootStatus = rootStatus,
                    rootActionMsg = rootActionMsg,
                    rootRunning = rootRunning,
                    rootForceUnmute = rootForceUnmute,
                    museSdkTokenInput = museSdkTokenInput,
                    museTokenHintMsg = museTokenHintMsg,
                    wsUrl = wsUrl,
                    deviceId = deviceId,
                    deviceToken = deviceToken,
                    vpStatus = vpStatus,
                    vpMessage = vpMessage,
                    isRecordingVp = isRecordingVp,
                    isProcessingVp = isProcessingVp,
                    recordingSec = recordingSec,
                    onCallModeChange = { nextMode ->
                        callMode = nextMode
                        prefs.edit().putString(RingAgentForegroundService.PREF_CALL_MODE, nextMode).apply()
                    },
                    onFileSettingsChange = { updated ->
                        fileSettings = updated
                        fileTransferManager.saveSettings(updated)
                    },
                    onToggleNotifForward = { enabled ->
                        notifForwardEnabled = enabled
                        NotificationForwardingStore.setEnabled(this, enabled)
                        notifStats = NotificationForwardingStore.getStats(this)
                    },
                    onToggleNotifPreset = { preset, checked ->
                        notifWhitelist = NotificationForwardingStore.togglePreset(this, preset, checked)
                    },
                    onOpenNotifListenerSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    onToggleKws = { enabled ->
                        kwsEnabled = enabled
                        wakeWordController.setEnabled(enabled)
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_SYNC_WAKEWORD
                            },
                        )
                    },
                    onToggleKwsScreenOnOnly = { screenOnOnly ->
                        kwsScreenOnOnly = screenOnOnly
                        wakeWordController.setScreenOnOnly(screenOnOnly)
                    },
                    onOpenDefaultAssistantSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                        }
                    },
                    onWakeupToIsland = {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_WAKEUP_TO_ISLAND
                                putExtra(RingAgentForegroundService.EXTRA_WAKEUP_SOURCE, "manual_island")
                            },
                        )
                    },
                    onApplyRootGuard = {
                        scope.launch {
                            rootRunning = true
                            rootActionMsg = "正在通过 KernelSU / Root 下发满血守护规则..."
                            val report = RootGuardManager.applyFullBloodGuard(
                                packageName = packageName,
                                notifListenerComponent = "$packageName/${RingNotificationListenerService::class.java.name}",
                            )
                            rootActionMsg = report.summary
                            hasOverlayPermission = Settings.canDrawOverlays(this@MainActivity)
                            hasNotificationListenerPermission = NotificationManagerCompat
                                .getEnabledListenerPackages(this@MainActivity)
                                .contains(packageName)
                            rootRunning = false
                        }
                    },
                    onToggleRootForceUnmute = { enabled ->
                        rootForceUnmute = enabled
                        RootGuardManager.setForceUnmuteAlarmEnabled(this, enabled)
                    },
                    onStartMuseDirectCall = {
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_START_MUSE_DIRECT_CALL
                        }
                        ContextCompat.startForegroundService(this, intent)
                    },
                    onOpenOverlayPermission = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName"),
                        )
                        startActivity(intent)
                    },
                    onOpenFullScreenPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            startActivity(intent)
                        }
                    },
                    onPreviewDynamicIsland = {
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_PREVIEW_DYNAMIC_ISLAND
                        }
                        ContextCompat.startForegroundService(this, intent)
                    },
                    onMuseSdkTokenInputChange = { museSdkTokenInput = it },
                    onSaveMuseSdkToken = {
                        museController.saveSdkToken(museSdkTokenInput)
                            .onSuccess { hint ->
                                museSdkTokenInput = ""
                                museTokenHintMsg = "官方 SDK Token 已保存（$hint）"
                            }
                            .onFailure { err ->
                                museTokenHintMsg = err.message ?: "保存失败"
                            }
                    },
                    onStartMuseBlePairing = { force ->
                        if (museSdkTokenInput.trim().startsWith("mgst_")) {
                            museController.saveSdkToken(museSdkTokenInput)
                                .onSuccess { museSdkTokenInput = "" }
                        }
                        museController.startBlePairing(force = force)
                            .onSuccess { bleName -> museTokenHintMsg = "蓝牙广播已开启：$bleName" }
                            .onFailure { err -> museTokenHintMsg = err.message ?: "无法开启蓝牙配对" }
                    },
                    onStopMuseBlePairing = { museController.stopBlePairing() },
                    onUnpairMuse = {
                        museController.unpair()
                        museTokenHintMsg = "已解除 Muse 设备配对"
                    },
                    onWsUrlChange = { wsUrl = it },
                    onDeviceIdChange = { deviceId = it },
                    onDeviceTokenChange = { deviceToken = it },
                    onConnectBridge = {
                        prefs.edit()
                            .putString("ws_url", wsUrl.trim())
                            .putString("device_id", deviceId.trim())
                            .putString("device_token", deviceToken.trim())
                            .apply()
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_START
                            putExtra(RingAgentForegroundService.EXTRA_WS_URL, wsUrl.trim())
                            putExtra(RingAgentForegroundService.EXTRA_DEVICE_ID, deviceId.trim())
                            putExtra(RingAgentForegroundService.EXTRA_DEVICE_TOKEN, deviceToken.trim())
                        }
                        ContextCompat.startForegroundService(this, intent)
                    },
                    onDisconnectBridge = {
                        startService(
                            Intent(this, RingAgentForegroundService::class.java).apply {
                                action = RingAgentForegroundService.ACTION_STOP
                            }
                        )
                    },
                    onToggleVoiceprintRecord = {
                        if (!isRecordingVp) {
                            recordingSec = 0f
                            val started = voiceprintRecorder.start(
                                onDurationUpdate = { sec -> runOnUiThread { recordingSec = sec } },
                                onAutoStopped = { bytes ->
                                    runOnUiThread {
                                        isRecordingVp = false
                                        enrollCollectedPcmLocally(bytes)
                                    }
                                },
                                onError = { msg ->
                                    runOnUiThread {
                                        isRecordingVp = false
                                        vpMessage = msg
                                    }
                                },
                            )
                            if (started) {
                                isRecordingVp = true
                                vpMessage = "正在录音，请用平时打电话的语气说一句 2~4 秒的话..."
                            }
                        } else {
                            isRecordingVp = false
                            val bytes = voiceprintRecorder.stopAndCollect()
                            enrollCollectedPcmLocally(bytes)
                        }
                    },
                    onToggleVoiceprintLock = { enabled ->
                        val st = vpEngine.setLockEnabled(enabled)
                        vpStatus = st
                        vpMessage = when {
                            !st.enabled -> "声纹锁已关闭（通话语音将直通服务端）"
                            st.enrolled -> "端侧声纹锁已开启（已录 ${st.enrolledCount} 句）"
                            else -> "端侧声纹锁已开启，请先录制 3 句你的声音"
                        }
                    },
                    onRefreshVoiceprint = { refreshLocalVoiceprintStatus() },
                    onClearVoiceprint = {
                        scope.launch {
                            isProcessingVp = true
                            vpEngine.clearEnrollment()
                                .onSuccess {
                                    vpStatus = (vpStatus ?: LocalVoiceprintStatus(ready = true)).copy(
                                        enrolled = false,
                                        enrolledCount = 0,
                                    )
                                    vpMessage = "已清空本地声纹，可以重新录制"
                                }
                                .onFailure { err -> vpMessage = "清空失败：${err.message ?: "未知错误"}" }
                            isProcessingVp = false
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasOverlayPermission = Settings.canDrawOverlays(this)
        hasNotificationListenerPermission = NotificationManagerCompat
            .getEnabledListenerPackages(this)
            .contains(packageName)
    }

    override fun onDestroy() {
        voiceprintRecorder.cancel()
        super.onDestroy()
    }
}

private val SAMPLE_PROMPTS = listOf(
    "建议第 1 句：「你好灵响，今天天气怎么样，帮我看看安排」",
    "建议第 2 句：「先别说了，我这边有点事要提醒你一下」",
    "建议第 3 句：「好的我知道了，待会儿再给我打过来吧」",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RingAgentHomeScreen(
    connectionState: ConnectionState,
    museCallActive: Boolean,
    museUi: MuseSdkUiState,
    hasOverlayPermission: Boolean,
    hasNotificationListenerPermission: Boolean,
    callMode: String,
    fileSettings: FileTransferSettings,
    notifForwardEnabled: Boolean,
    notifWhitelist: Set<String>,
    notifStats: Pair<Int, Int>,
    kwsEnabled: Boolean,
    kwsScreenOnOnly: Boolean,
    rootStatus: RootStatus?,
    rootActionMsg: String,
    rootRunning: Boolean,
    rootForceUnmute: Boolean,
    museSdkTokenInput: String,
    museTokenHintMsg: String,
    wsUrl: String,
    deviceId: String,
    deviceToken: String,
    vpStatus: LocalVoiceprintStatus?,
    vpMessage: String,
    isRecordingVp: Boolean,
    isProcessingVp: Boolean,
    recordingSec: Float,
    onCallModeChange: (String) -> Unit,
    onFileSettingsChange: (FileTransferSettings) -> Unit,
    onToggleNotifForward: (Boolean) -> Unit,
    onToggleNotifPreset: (WhitelistAppPreset, Boolean) -> Unit,
    onOpenNotifListenerSettings: () -> Unit,
    onToggleKws: (Boolean) -> Unit,
    onToggleKwsScreenOnOnly: (Boolean) -> Unit,
    onOpenDefaultAssistantSettings: () -> Unit,
    onWakeupToIsland: () -> Unit,
    onApplyRootGuard: () -> Unit,
    onToggleRootForceUnmute: (Boolean) -> Unit,
    onStartMuseDirectCall: () -> Unit,
    onOpenOverlayPermission: () -> Unit,
    onOpenFullScreenPermission: () -> Unit,
    onPreviewDynamicIsland: () -> Unit,
    onMuseSdkTokenInputChange: (String) -> Unit,
    onSaveMuseSdkToken: () -> Unit,
    onStartMuseBlePairing: (Boolean) -> Unit,
    onStopMuseBlePairing: () -> Unit,
    onUnpairMuse: () -> Unit,
    onWsUrlChange: (String) -> Unit,
    onDeviceIdChange: (String) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    onConnectBridge: () -> Unit,
    onDisconnectBridge: () -> Unit,
    onToggleVoiceprintRecord: () -> Unit,
    onToggleVoiceprintLock: (Boolean) -> Unit,
    onRefreshVoiceprint: () -> Unit,
    onClearVoiceprint: () -> Unit,
) {
    // 已配对时默认收起底层配置抽屉，让主界面保持旗舰级通透感
    var showMuseSetup by remember(museUi.isPaired) { mutableStateOf(!museUi.isPaired) }
    var showFileSettings by remember { mutableStateOf(false) }
    var showNotifSettings by remember { mutableStateOf(false) }
    var showWakeupSettings by remember { mutableStateOf(false) }
    var showRootGuard by remember { mutableStateOf(false) }
    var showBridgeConfig by remember { mutableStateOf(false) }

    val museOnline = museUi.connectedVmId != null
    val bridgeOnline = connectionState == ConnectionState.CONNECTED_AUTHED

    LiquidGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---------- 1. 顶部品牌栏与双通道在线胶囊 ----------
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "灵响 RingAgent",
                    color = LiquidColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiquidStatusPill(
                        text = when {
                            museOnline -> "Muse 官方在线"
                            museUi.isPaired -> "Muse 已配对"
                            else -> "Muse 未配对"
                        },
                        dotColor = when {
                            museOnline -> LiquidColors.AccentEmerald
                            museUi.isPaired -> LiquidColors.AccentSky
                            else -> LiquidColors.AccentAmber
                        },
                    )
                    LiquidStatusPill(
                        text = when (connectionState) {
                            ConnectionState.CONNECTED_AUTHED -> "VPS 桥接在线"
                            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> "VPS 连接中"
                            ConnectionState.DISCONNECTED -> "VPS 待机"
                        },
                        dotColor = when (connectionState) {
                            ConnectionState.CONNECTED_AUTHED -> LiquidColors.AccentEmerald
                            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> LiquidColors.AccentAmber
                            ConnectionState.DISCONNECTED -> LiquidColors.TextMuted
                        },
                    )
                }
            }

            // ---------- 2. 核心主卡：真·念念直连通话 + 双语音模式切换 ----------
            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 28.dp,
                borderAlpha = 0.28f,
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(LiquidColors.AccentIndigo, LiquidColors.AccentSky)
                                        )
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = (museUi.museName ?: "念").take(1),
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column {
                                Text(
                                    text = museUi.museName ?: "念念 · 云端管家",
                                    color = LiquidColors.TextPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = museUi.linkStatus,
                                    color = LiquidColors.TextSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    // 语音模式分段胶囊（官方原声 vs 自定义音色）
                    val isOfficial = callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                            .padding(4.dp),
                    ) {
                        GlassSegmentTab(
                            label = "Muse 官方直连",
                            selected = isOfficial,
                            modifier = Modifier.weight(1f),
                            onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) },
                        )
                        GlassSegmentTab(
                            label = "自定义音色",
                            selected = !isOfficial,
                            modifier = Modifier.weight(1f),
                            onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) },
                        )
                    }

                    Text(
                        text = if (isOfficial) {
                            "Noise XX 加密原生双向语音，100% 接通云端真·念念本尊与完整记忆。"
                        } else {
                            "通过 LA VPS 桥接走外接自定义音色 TTS，并启用端侧声纹防误触。"
                        },
                        color = LiquidColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )

                    // 主拨号按钮
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    museCallActive -> Brush.horizontalGradient(
                                        listOf(Color(0xFF10B981), Color(0xFF059669))
                                    )
                                    museUi.isPaired -> Brush.horizontalGradient(
                                        listOf(LiquidColors.AccentBlue, LiquidColors.AccentIndigo)
                                    )
                                    else -> SolidColor(Color.White.copy(alpha = 0.10f))
                                }
                            )
                            .clickable(enabled = museUi.isPaired, onClick = onStartMuseDirectCall),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (museCallActive) Icons.Rounded.GraphicEq else Icons.Rounded.Call,
                                contentDescription = null,
                                tint = if (museUi.isPaired) Color.White else LiquidColors.TextMuted,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = when {
                                    museCallActive -> "通话进行中 · 点击回到全屏"
                                    museUi.isPaired -> "直接拨打真·念念电话"
                                    else -> "请先在下方完成一次性蓝牙配对"
                                },
                                color = if (museUi.isPaired) Color.White else LiquidColors.TextMuted,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (museUi.lastCallNote.isNotBlank()) {
                        Text(
                            text = museUi.lastCallNote,
                            color = LiquidColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            // ---------- 3. 顶部全局灵动岛与系统来电权限卡片 ----------
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Layers,
                                contentDescription = null,
                                tint = LiquidColors.AccentSky,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    text = "全局顶部灵动岛",
                                    color = LiquidColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (hasOverlayPermission) {
                                        "悬浮窗权限已就绪 · 空闲隐身，通话切后台自动弹出"
                                    } else {
                                        "需要开启悬浮窗权限才能在桌面与其他 App 顶部显示胶囊"
                                    },
                                    color = LiquidColors.TextSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasOverlayPermission) {
                            GlassActionChip(
                                icon = Icons.Rounded.NotificationsActive,
                                label = "预览灵动岛",
                                accent = LiquidColors.AccentSky,
                                modifier = Modifier.weight(1f),
                                onClick = onPreviewDynamicIsland,
                            )
                        } else {
                            GlassActionChip(
                                icon = Icons.Rounded.Layers,
                                label = "授权悬浮窗",
                                accent = LiquidColors.AccentAmber,
                                modifier = Modifier.weight(1f),
                                onClick = onOpenOverlayPermission,
                            )
                        }
                        GlassActionChip(
                            icon = Icons.Rounded.CheckCircle,
                            label = "全屏来电权限",
                            accent = LiquidColors.AccentEmerald,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenFullScreenPermission,
                        )
                    }
                }
            }

            // ---------- 4. 手机端本地声纹锁卡片（保留并升级液态玻璃视觉） ----------
            LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val count = vpStatus?.enrolledCount ?: 0
                    val ready = vpStatus?.ready == true
                    val enabled = vpStatus?.enabled ?: true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = if (enabled && count > 0) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "端侧声纹锁（已录 $count 句）",
                                color = LiquidColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = onToggleVoiceprintLock,
                            enabled = !isRecordingVp && !isProcessingVp,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = LiquidColors.AccentEmerald,
                                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                            ),
                        )
                    }

                    Text(
                        text = vpMessage,
                        color = LiquidColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    if (!vpStatus?.lastScoreHint.isNullOrBlank()) {
                        Text(
                            text = vpStatus?.lastScoreHint.orEmpty(),
                            color = LiquidColors.AccentSky,
                            fontSize = 11.sp,
                        )
                    }
                    if (ready && count < 3) {
                        Text(
                            text = SAMPLE_PROMPTS[count.coerceIn(0, SAMPLE_PROMPTS.lastIndex)],
                            color = LiquidColors.AccentSky,
                            fontSize = 12.sp,
                        )
                    }

                    Button(
                        onClick = onToggleVoiceprintRecord,
                        enabled = ready && !isProcessingVp,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRecordingVp) LiquidColors.AccentRed else Color.White.copy(alpha = 0.14f),
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(
                            when {
                                !ready -> "等待本地模型就绪"
                                isProcessingVp -> "正在本地提取声纹..."
                                isRecordingVp -> String.format("停止并保存声纹 (%.1fs)", recordingSec)
                                count >= 3 -> "再补录一句（增强识别）"
                                else -> "开始录制第 ${count + 1} 句声纹"
                            }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onRefreshVoiceprint,
                            enabled = !isRecordingVp && !isProcessingVp,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text("重新检测", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onClearVoiceprint,
                            enabled = !isRecordingVp && !isProcessingVp && count > 0,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text("清空重录", fontSize = 12.sp)
                        }
                    }
                }
            }

            // ---------- 4.5 可折叠抽屉：灵动岛文件传输与限额保护 ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.CloudDownload,
                title = "灵动岛文件与图片传输",
                subtitle = if (fileSettings.autoDownloadMaxMb == 0) {
                    "全部文件均由灵动岛手动确认下载"
                } else {
                    "≤ ${fileSettings.autoDownloadMaxMb} MB" +
                        (if (fileSettings.wifiOnly) " · 仅 Wi-Fi 自动接收" else " · 任意网络自动接收")
                },
                expanded = showFileSettings,
                onToggle = { showFileSettings = !showFileSettings },
            ) {
                Text(
                    text = "自动下载体积上限（超限文件绝不静默下载，由灵动岛弹卡确认）",
                    color = LiquidColors.TextSecondary,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0 to "手动", 5 to "5MB", 10 to "10MB", 25 to "25MB", 50 to "50MB").forEach { (mb, label) ->
                        GlassSegmentTab(
                            label = label,
                            selected = fileSettings.autoDownloadMaxMb == mb,
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    1.dp,
                                    if (fileSettings.autoDownloadMaxMb == mb) LiquidColors.AccentSky.copy(alpha = 0.55f)
                                    else Color.White.copy(alpha = 0.12f),
                                    CircleShape,
                                ),
                            onClick = { onFileSettingsChange(fileSettings.copy(autoDownloadMaxMb = mb)) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("仅 Wi-Fi 下自动下载", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                        Text("使用移动流量时强制弹出灵动岛确认", color = LiquidColors.TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = fileSettings.wifiOnly,
                        onCheckedChange = { onFileSettingsChange(fileSettings.copy(wifiOnly = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LiquidColors.AccentSky,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                        ),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("图片自动存入系统相册", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                        Text("非图片文件自动存入 Download/RingAgent", color = LiquidColors.TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = fileSettings.saveImagesToGallery,
                        onCheckedChange = { onFileSettingsChange(fileSettings.copy(saveImagesToGallery = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LiquidColors.AccentEmerald,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                        ),
                    )
                }
            }

            // ---------- 4.6 可折叠抽屉：短信与 App 通知白名单转发（端侧拦截验证码） ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.MarkEmailRead,
                title = "短信与通知白名单转发",
                subtitle = if (notifForwardEnabled && hasNotificationListenerPermission) {
                    "已开启 · 已转发 ${notifStats.first} 条 · 拦截敏感验证码 ${notifStats.second} 条"
                } else if (!hasNotificationListenerPermission) {
                    "待授权通知读取权限 · 敏感 OTP 验证码默认本地死拦"
                } else {
                    "已关闭 · 可按需勾选快递取件码/微信等转发给念念"
                },
                expanded = showNotifSettings,
                onToggle = { showNotifSettings = !showNotifSettings },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用白名单转发给云端念念", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                        Text(
                            "本地脱敏：放行取件码/外卖，死拦支付与登录验证码",
                            color = LiquidColors.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                    Switch(
                        checked = notifForwardEnabled,
                        onCheckedChange = onToggleNotifForward,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LiquidColors.AccentEmerald,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                        ),
                    )
                }

                if (!hasNotificationListenerPermission) {
                    GlassActionChip(
                        icon = Icons.Rounded.NotificationsActive,
                        label = "前往授权通知读取权限",
                        accent = LiquidColors.AccentAmber,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenNotifListenerSettings,
                    )
                }

                Text(
                    text = "允许转发的应用白名单（点击切换）：",
                    color = LiquidColors.TextSecondary,
                    fontSize = 12.sp,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NotificationForwardingStore.PRESETS.forEach { preset ->
                        val checked = NotificationForwardingStore.isPresetChecked(notifWhitelist, preset)
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (checked) LiquidColors.AccentSky.copy(alpha = 0.24f)
                                    else Color.White.copy(alpha = 0.06f)
                                )
                                .border(
                                    1.dp,
                                    if (checked) LiquidColors.AccentSky.copy(alpha = 0.60f)
                                    else Color.White.copy(alpha = 0.14f),
                                    CircleShape,
                                )
                                .clickable { onToggleNotifPreset(preset, !checked) }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = preset.label,
                                color = if (checked) LiquidColors.TextPrimary else LiquidColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            // ---------- 4.7 可折叠抽屉：快捷唤醒与离线语音门卫（直通顶部灵动岛） ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.Mic,
                title = "快捷唤醒与离线门卫",
                subtitle = if (kwsEnabled) {
                    "离线门卫「Hey Muse」已开启 · 下拉磁贴与默认助理可用"
                } else {
                    "支持下拉磁贴、长按电源键默认助理与离线 Hey Muse 唤醒"
                },
                expanded = showWakeupSettings,
                onToggle = { showWakeupSettings = !showWakeupSettings },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("离线语音唤醒（Hey Muse）", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                        Text("全程端侧离线检测，命中后直接弹出顶部灵动岛对话", color = LiquidColors.TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = kwsEnabled,
                        onCheckedChange = onToggleKws,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LiquidColors.AccentSky,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("仅亮屏时监听（省电）", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                        Text("息屏自动释放麦克风，零待机耗电", color = LiquidColors.TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = kwsScreenOnOnly,
                        onCheckedChange = onToggleKwsScreenOnOnly,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LiquidColors.AccentEmerald,
                            uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                        ),
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassActionChip(
                        icon = Icons.Rounded.Mic,
                        label = "设为默认助理",
                        accent = LiquidColors.AccentSky,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDefaultAssistantSettings,
                    )
                    GlassActionChip(
                        icon = Icons.Rounded.GraphicEq,
                        label = "灵动岛直呼",
                        accent = LiquidColors.AccentEmerald,
                        modifier = Modifier.weight(1f),
                        onClick = onWakeupToIsland,
                    )
                }
                Text(
                    text = "提示：下滑系统控制中心可添加「呼叫念念」快捷磁贴，在任何 App 中一点即呼。",
                    color = LiquidColors.TextMuted,
                    fontSize = 11.sp,
                )
            }

            // ---------- 4.8 可折叠抽屉：可选 Root 满血守护插件（独立模块，无 Root 安全降级） ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.Shield,
                title = "Root 满血守护（可选插件）",
                subtitle = rootStatus?.detail ?: "正在检测设备 Root 环境...",
                expanded = showRootGuard,
                onToggle = { showRootGuard = !showRootGuard },
            ) {
                val hasRoot = rootStatus?.available == true
                if (hasRoot) {
                    Text(
                        text = "一键完成 ColorOS 电池 Doze 白名单、后台常驻、灵动岛悬浮窗、锁屏全屏来电与通知白名单权限放行。",
                        color = LiquidColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Button(
                        onClick = onApplyRootGuard,
                        enabled = !rootRunning,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentEmerald),
                    ) {
                        Text(
                            text = if (rootRunning) "正在下发满血守护规则..." else "一键开启 ColorOS 满血守护",
                            color = LiquidColors.CanvasDeep,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("强力叫醒防静音", color = LiquidColors.TextPrimary, fontSize = 13.sp)
                            Text("alarm_wakeup 来电时自动抬升闹钟音量至 75%", color = LiquidColors.TextSecondary, fontSize = 11.sp)
                        }
                        Switch(
                            checked = rootForceUnmute,
                            onCheckedChange = onToggleRootForceUnmute,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = LiquidColors.AccentAmber,
                                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
                            ),
                        )
                    }
                    if (rootActionMsg.isNotBlank()) {
                        Text(text = rootActionMsg, color = LiquidColors.AccentEmerald, fontSize = 12.sp)
                    }
                } else {
                    Text(
                        text = "当前设备未授予 Root 权限。所有核心功能（官方直连语音通话、灵动岛、文件限额传输、白名单通知转发、磁贴唤醒）均可在无 Root 环境下完整使用。",
                        color = LiquidColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            // ---------- 5. 可折叠抽屉：Muse 官方配对与 Token 管理 ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.Key,
                title = "Muse 官方配对与 SDK Token",
                subtitle = if (museUi.isPaired) "已绑定节点 ${museUi.pairedNodeId.take(10)}..." else "需要配置 Token 并完成一次蓝牙配对",
                expanded = showMuseSetup,
                onToggle = { showMuseSetup = !showMuseSetup },
            ) {
                Text(
                    text = if (museUi.hasSdkToken) {
                        "SDK Token：已安全保存（${museUi.sdkTokenHint}）"
                    } else {
                        "SDK Token：未配置（gadgets.muse.ai/settings/sdk-tokens）"
                    },
                    color = LiquidColors.TextSecondary,
                    fontSize = 12.sp,
                )
                Text(
                    text = "配对状态：${museUi.pairingStatus}",
                    color = LiquidColors.AccentSky,
                    fontSize = 12.sp,
                )
                if (museTokenHintMsg.isNotBlank()) {
                    Text(text = museTokenHintMsg, color = LiquidColors.AccentEmerald, fontSize = 12.sp)
                }

                GlassTextField(
                    value = museSdkTokenInput,
                    onValueChange = onMuseSdkTokenInputChange,
                    label = "输入或更新 SDK Token（mgst_...）",
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSaveMuseSdkToken,
                        enabled = museSdkTokenInput.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text("保存 Token", fontSize = 12.sp)
                    }
                    if (!museUi.isPairingWindowOpen) {
                        Button(
                            onClick = { onStartMuseBlePairing(museUi.isPaired) },
                            enabled = museUi.hasSdkToken || museSdkTokenInput.trim().startsWith("mgst_"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentBlue),
                        ) {
                            Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (museUi.isPaired) "重新配对" else "开启蓝牙配对", fontSize = 12.sp)
                        }
                    } else {
                        Button(
                            onClick = onStopMuseBlePairing,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentRed),
                        ) {
                            Text("停止广播", fontSize = 12.sp)
                        }
                    }
                    if (museUi.isPaired) {
                        OutlinedButton(onClick = onUnpairMuse, shape = CircleShape) {
                            Text("解绑", fontSize = 12.sp, color = LiquidColors.AccentRose)
                        }
                    }
                }
            }

            // ---------- 6. 可折叠抽屉：LA VPS 桥接与自定义音色通道 ----------
            CollapsibleGlassSection(
                icon = Icons.Rounded.Cloud,
                title = "VPS 桥接中枢配置",
                subtitle = if (bridgeOnline) "已连接 $wsUrl" else "用于云端 MCP 远控响铃与自定义音色通道",
                expanded = showBridgeConfig,
                onToggle = { showBridgeConfig = !showBridgeConfig },
            ) {
                GlassTextField(value = wsUrl, onValueChange = onWsUrlChange, label = "服务端 WebSocket 地址")
                GlassTextField(value = deviceId, onValueChange = onDeviceIdChange, label = "设备 ID（如 oneplus-ace3）")
                GlassTextField(value = deviceToken, onValueChange = onDeviceTokenChange, label = "设备令牌")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onConnectBridge,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = LiquidColors.AccentBlue),
                    ) {
                        Text("启动保活并连接", fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = onDisconnectBridge, shape = CircleShape) {
                        Text("断开", fontSize = 13.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun GlassSegmentTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) LiquidColors.TextPrimary else LiquidColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun GlassActionChip(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.30f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, color = LiquidColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CollapsibleGlassSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    LiquidGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(imageVector = icon, contentDescription = null, tint = LiquidColors.AccentSky, modifier = Modifier.size(20.dp))
                    Column {
                        Text(
                            text = title,
                            color = LiquidColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = subtitle,
                            color = LiquidColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = LiquidColors.TextSecondary,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = LiquidColors.AccentSky,
            unfocusedBorderColor = Color.White.copy(alpha = 0.16f),
            focusedTextColor = LiquidColors.TextPrimary,
            unfocusedTextColor = LiquidColors.TextPrimary,
            focusedLabelColor = LiquidColors.AccentSky,
            unfocusedLabelColor = LiquidColors.TextSecondary,
        ),
    )
}
