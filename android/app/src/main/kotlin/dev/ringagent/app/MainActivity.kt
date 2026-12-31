package dev.ringagent.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.ringagent.network.ConnectionState
import kotlinx.coroutines.launch

/**
 * 灵响主界面：配置服务端连接、启动后台保活服务、手机端本地声纹锁录入管理，
 * 以及检查 Android 14/16 全屏来电权限与测试反向唤醒。
 */
class MainActivity : ComponentActivity() {

    private lateinit var voiceprintRecorder: VoiceprintSampleRecorder

    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* 通知与麦克风授权结果由系统自动生效 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceprintRecorder = VoiceprintSampleRecorder(this)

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
        val defaultWs = "ws" + "://192.168.1.100:8000/ws/v1/device"
        val vpEngine = OnDeviceVoiceprintEngine.getInstance(this)
        val museController = MuseGadgetController.getInstance(this)

        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val state by RingAgentForegroundService.connectionState.collectAsState()
                val museCallActive by RingAgentForegroundService.museCallActive.collectAsState()
                val museUi by museController.uiState.collectAsState()
                var wsUrl by remember { mutableStateOf(prefs.getString("ws_url", defaultWs) ?: defaultWs) }
                var deviceId by remember { mutableStateOf(prefs.getString("device_id", "oneplus-ace3") ?: "oneplus-ace3") }
                var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "dev-device-token-001") ?: "dev-device-token-001") }
                var callMode by remember {
                    mutableStateOf(
                        prefs.getString(RingAgentForegroundService.PREF_CALL_MODE, RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL)
                            ?: RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                    )
                }
                var museSdkTokenInput by remember { mutableStateOf("") }
                var museTokenHintMsg by remember { mutableStateOf("") }

                // 手机端本地声纹锁状态（全程端侧推理，不依赖服务端）
                var vpStatus by remember { mutableStateOf<LocalVoiceprintStatus?>(null) }
                var vpMessage by remember { mutableStateOf("正在初始化手机本地 Silero VAD + CAM++ 声纹引擎...") }
                var isRecordingVp by remember { mutableStateOf(false) }
                var isProcessingVp by remember { mutableStateOf(false) }
                var recordingSec by remember { mutableFloatStateOf(0f) }

                fun refreshLocalVoiceprintStatus() {
                    scope.launch {
                        val st = vpEngine.getStatus()
                        vpStatus = st
                        vpMessage = when {
                            !st.ready -> st.loadError.ifBlank { "本地声纹引擎未就绪" }
                            !st.enabled -> "声纹锁已临时关闭（通话语音将全部直通服务端）"
                            st.enrolled -> "本地声纹锁已生效（已录 ${st.enrolledCount} 句 · 旁人声音直接在手机端拦截）"
                            else -> "本地模型已就绪！请录制 3 句你的声音开启端侧声纹锁"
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
                                    "已录入第 $newCount 句！手机本地声纹锁已全面生效，通话时旁人说话直接拦截"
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
                }

                P0ControlPanel(
                    state = state,
                    museCallActive = museCallActive,
                    museUi = museUi,
                    museSdkTokenInput = museSdkTokenInput,
                    museTokenHintMsg = museTokenHintMsg,
                    wsUrl = wsUrl,
                    deviceId = deviceId,
                    deviceToken = deviceToken,
                    callMode = callMode,
                    vpStatus = vpStatus,
                    vpMessage = vpMessage,
                    isRecordingVp = isRecordingVp,
                    isProcessingVp = isProcessingVp,
                    recordingSec = recordingSec,
                    onWsUrlChange = { wsUrl = it },
                    onDeviceIdChange = { deviceId = it },
                    onDeviceTokenChange = { deviceToken = it },
                    onCallModeChange = { nextMode ->
                        callMode = nextMode
                        prefs.edit().putString(RingAgentForegroundService.PREF_CALL_MODE, nextMode).apply()
                    },
                    onMuseSdkTokenInputChange = { museSdkTokenInput = it },
                    onSaveMuseSdkToken = {
                        museController.saveSdkToken(museSdkTokenInput)
                            .onSuccess { hint ->
                                museSdkTokenInput = ""
                                museTokenHintMsg = "官方 SDK Token 已加密保存（$hint）"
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
                            .onSuccess { bleName ->
                                museTokenHintMsg = "蓝牙广播已开启：$bleName"
                            }
                            .onFailure { err ->
                                museTokenHintMsg = err.message ?: "无法开启蓝牙配对"
                            }
                    },
                    onStopMuseBlePairing = {
                        museController.stopBlePairing()
                    },
                    onUnpairMuse = {
                        museController.unpair()
                        museTokenHintMsg = "已解除 Muse 设备配对"
                    },
                    onStartMuseDirectCall = {
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_START_MUSE_DIRECT_CALL
                        }
                        ContextCompat.startForegroundService(this, intent)
                    },
                    onConnect = {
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
                    onDisconnect = {
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_STOP
                        }
                        startService(intent)
                    },
                    onOpenFullScreenPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            startActivity(intent)
                        }
                    },
                    onTestWakeup = {
                        val intent = Intent(this, RingAgentForegroundService::class.java).apply {
                            action = RingAgentForegroundService.ACTION_WAKEUP_SHORTCUT
                        }
                        startService(intent)
                    },
                    onToggleVoiceprintRecord = {
                        if (!isRecordingVp) {
                            recordingSec = 0f
                            val started = voiceprintRecorder.start(
                                onDurationUpdate = { sec ->
                                    runOnUiThread { recordingSec = sec }
                                },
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
                            !st.enabled -> "声纹锁已关闭（通话语音将直接发往服务端，不再拦截）"
                            st.enrolled -> "本地声纹锁已开启（已录 ${st.enrolledCount} 句）"
                            else -> "本地声纹锁已开启，请先录制 3 句你的声音"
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
                                    vpMessage = "已清空本地声纹，可以重新录制 3 句新声音"
                                }
                                .onFailure { err ->
                                    vpMessage = "清空失败：${err.message ?: "未知错误"}"
                                }
                            isProcessingVp = false
                        }
                    },
                )
            }
        }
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

@Composable
private fun P0ControlPanel(
    state: ConnectionState,
    museCallActive: Boolean,
    museUi: MuseSdkUiState,
    museSdkTokenInput: String,
    museTokenHintMsg: String,
    wsUrl: String,
    deviceId: String,
    deviceToken: String,
    callMode: String,
    vpStatus: LocalVoiceprintStatus?,
    vpMessage: String,
    isRecordingVp: Boolean,
    isProcessingVp: Boolean,
    recordingSec: Float,
    onWsUrlChange: (String) -> Unit,
    onDeviceIdChange: (String) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    onCallModeChange: (String) -> Unit,
    onMuseSdkTokenInputChange: (String) -> Unit,
    onSaveMuseSdkToken: () -> Unit,
    onStartMuseBlePairing: (Boolean) -> Unit,
    onStopMuseBlePairing: () -> Unit,
    onUnpairMuse: () -> Unit,
    onStartMuseDirectCall: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenFullScreenPermission: () -> Unit,
    onTestWakeup: () -> Unit,
    onToggleVoiceprintRecord: () -> Unit,
    onToggleVoiceprintLock: (Boolean) -> Unit,
    onRefreshVoiceprint: () -> Unit,
    onClearVoiceprint: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text("灵响 RingAgent", style = MaterialTheme.typography.headlineSmall)
        Text("VPS 信令状态：${state.name}", style = MaterialTheme.typography.bodyLarge)
        Text("Muse 官方通道：${museUi.linkStatus}", style = MaterialTheme.typography.bodyMedium)

        if (museCallActive) {
            Button(
                onClick = onStartMuseDirectCall,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
            ) {
                Text("当前正在与真·念念官方通话中")
            }
        }

        OutlinedTextField(
            value = wsUrl,
            onValueChange = onWsUrlChange,
            label = { Text("服务端 WebSocket 地址") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = deviceId,
            onValueChange = onDeviceIdChange,
            label = { Text("设备 ID（如 oneplus-ace3）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = deviceToken,
            onValueChange = onDeviceTokenChange,
            label = { Text("设备令牌（与服务端 DEVICE_TOKENS 一致）") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onConnect) { Text("启动保活并连接") }
            OutlinedButton(onClick = onDisconnect) { Text("断开") }
        }

        OutlinedButton(
            onClick = onOpenFullScreenPermission,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("检查 Android 14+ 全屏来电权限")
        }

        Button(
            onClick = onTestWakeup,
            enabled = state == ConnectionState.CONNECTED_AUTHED,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("测试快捷反向唤醒（触发一通来电）")
        }

        // ---------- 通话接听模式与 Meta 官方 Muse Gadget SDK 直连卡片 ----------
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val isOfficial = callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                Text(
                    text = "Meta Muse 官方直连与语音模式",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (isOfficial) {
                        "当前：Muse 官方 SDK 原生直连（Noise XX 加密 + 官方原声双向 Opus 实时通话，100% 真·念念本尊与完整记忆，零外接 TTS 费用）"
                    } else {
                        "当前：自定义音色直连模式（走 VPS 外部 ASR + 克隆音色 TTS 与本地声纹锁）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isOfficial) {
                        Button(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) }) {
                            Text("Muse 官方直连")
                        }
                        OutlinedButton(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) }) {
                            Text("自定义音色")
                        }
                    } else {
                        OutlinedButton(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) }) {
                            Text("Muse 官方直连")
                        }
                        Button(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) }) {
                            Text("自定义音色")
                        }
                    }
                }

                Text(
                    text = if (museUi.hasSdkToken) {
                        "官方 SDK Token：已保存（${museUi.sdkTokenHint}）"
                    } else {
                        "官方 SDK Token：未配置（在 gadgets.muse.ai/settings/sdk-tokens 获取）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "配对状态：${museUi.pairingStatus}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (museUi.lastCallNote.isNotBlank()) {
                    Text(
                        text = museUi.lastCallNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (museTokenHintMsg.isNotBlank()) {
                    Text(
                        text = museTokenHintMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }

                OutlinedTextField(
                    value = museSdkTokenInput,
                    onValueChange = onMuseSdkTokenInputChange,
                    label = { Text("输入或更新官方 SDK Token（mgst_...）") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onSaveMuseSdkToken,
                        enabled = museSdkTokenInput.isNotBlank(),
                    ) {
                        Text("保存 Token")
                    }
                    if (!museUi.isPairingWindowOpen) {
                        Button(
                            onClick = { onStartMuseBlePairing(museUi.isPaired) },
                            enabled = museUi.hasSdkToken || museSdkTokenInput.trim().startsWith("mgst_"),
                        ) {
                            Text(if (museUi.isPaired) "重新蓝牙配对" else "开启蓝牙配对")
                        }
                    } else {
                        Button(
                            onClick = onStopMuseBlePairing,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("停止广播")
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onStartMuseDirectCall,
                        enabled = museUi.isPaired && !museUi.isVoiceCallActive,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (museUi.isVoiceCallActive) "通话进行中..." else "直接拨打真·念念官方电话")
                    }
                    if (museUi.isPaired) {
                        OutlinedButton(onClick = onUnpairMuse) {
                            Text("解绑")
                        }
                    }
                }
            }
        }

        // ---------- 手机端本地声纹锁设置卡片 ----------
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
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
                    Text(
                        text = "手机本地声纹锁（已录 $count 句）",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggleVoiceprintLock,
                        enabled = !isRecordingVp && !isProcessingVp,
                    )
                }
                Text(
                    text = vpMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!vpStatus?.lastScoreHint.isNullOrBlank()) {
                    Text(
                        text = vpStatus?.lastScoreHint.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                if (ready && count < 3) {
                    Text(
                        text = SAMPLE_PROMPTS[count.coerceIn(0, SAMPLE_PROMPTS.lastIndex)],
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Button(
                    onClick = onToggleVoiceprintRecord,
                    enabled = ready && !isProcessingVp,
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (isRecordingVp) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text(
                        when {
                            !ready -> "等待本地模型就绪"
                            isProcessingVp -> "正在本地提取声纹..."
                            isRecordingVp -> String.format("停止并保存声纹 (%.1fs)", recordingSec)
                            count >= 3 -> "再补录一句（增强不同语气识别）"
                            else -> "开始录制第 ${count + 1} 句声纹"
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onRefreshVoiceprint,
                        enabled = !isRecordingVp && !isProcessingVp,
                    ) {
                        Text("重新检测")
                    }
                    OutlinedButton(
                        onClick = onClearVoiceprint,
                        enabled = !isRecordingVp && !isProcessingVp && count > 0,
                    ) {
                        Text("清空重录")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
