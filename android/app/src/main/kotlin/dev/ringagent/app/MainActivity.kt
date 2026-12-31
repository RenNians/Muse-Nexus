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
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissionsLauncher.launch(needed.toTypedArray())

        val prefs = getSharedPreferences("ringagent_p0_prefs", MODE_PRIVATE)
        val defaultWs = "ws" + "://192.168.1.100:8000/ws/v1/device"
        val vpEngine = OnDeviceVoiceprintEngine.getInstance(this)

        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val state by RingAgentForegroundService.connectionState.collectAsState()
                val museCallActive by RingAgentForegroundService.museCallActive.collectAsState()
                var wsUrl by remember { mutableStateOf(prefs.getString("ws_url", defaultWs) ?: defaultWs) }
                var deviceId by remember { mutableStateOf(prefs.getString("device_id", "oneplus-ace3") ?: "oneplus-ace3") }
                var deviceToken by remember { mutableStateOf(prefs.getString("device_token", "dev-device-token-001") ?: "dev-device-token-001") }
                var callMode by remember {
                    mutableStateOf(
                        prefs.getString(RingAgentForegroundService.PREF_CALL_MODE, RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL)
                            ?: RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                    )
                }
                var museEntryUrl by remember {
                    mutableStateOf(
                        prefs.getString(RingAgentForegroundService.PREF_MUSE_URL, RingAgentForegroundService.DEFAULT_MUSE_URL)
                            ?: RingAgentForegroundService.DEFAULT_MUSE_URL
                    )
                }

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
                }

                P0ControlPanel(
                    state = state,
                    museCallActive = museCallActive,
                    wsUrl = wsUrl,
                    deviceId = deviceId,
                    deviceToken = deviceToken,
                    callMode = callMode,
                    museEntryUrl = museEntryUrl,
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
                    onMuseEntryUrlChange = { nextUrl ->
                        museEntryUrl = nextUrl
                        prefs.edit().putString(RingAgentForegroundService.PREF_MUSE_URL, nextUrl.trim()).apply()
                    },
                    onOpenEmbeddedMuse = { autoCall ->
                        val targetUrl = museEntryUrl.trim().ifBlank { RingAgentForegroundService.DEFAULT_MUSE_URL }
                        startActivity(
                            MuseEmbeddedCallActivity.createIntent(
                                context = this,
                                museUrl = targetUrl,
                                callerName = "念念",
                                autoStartCall = autoCall,
                            )
                        )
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
    wsUrl: String,
    deviceId: String,
    deviceToken: String,
    callMode: String,
    museEntryUrl: String,
    vpStatus: LocalVoiceprintStatus?,
    vpMessage: String,
    isRecordingVp: Boolean,
    isProcessingVp: Boolean,
    recordingSec: Float,
    onWsUrlChange: (String) -> Unit,
    onDeviceIdChange: (String) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    onCallModeChange: (String) -> Unit,
    onMuseEntryUrlChange: (String) -> Unit,
    onOpenEmbeddedMuse: (Boolean) -> Unit,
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
        Text("当前连接状态：${state.name}", style = MaterialTheme.typography.bodyLarge)

        if (museCallActive) {
            Button(
                onClick = { onOpenEmbeddedMuse(false) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
            ) {
                Text("回到进行中的 Muse 官方通话")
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

        // ---------- 通话接听模式设置卡片（Muse 官方原声 vs 自定义克隆音色） ----------
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val isOfficial = callMode == RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL
                Text(
                    text = "通话语音模式",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = if (isOfficial) {
                        "当前：Muse 官方内嵌通话（接听后直接在灵响 App 内接通念念官方通话，100% 真·念念原声与记忆，支持切后台不断线）"
                    } else {
                        "当前：自定义音色直连模式（在灵响内使用外部 ASR + 主脑桥接 + 克隆音色 TTS 与本地声纹锁）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isOfficial) {
                        Button(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) }) {
                            Text("Muse 官方内嵌")
                        }
                        OutlinedButton(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) }) {
                            Text("自定义音色")
                        }
                    } else {
                        OutlinedButton(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_MUSE_OFFICIAL) }) {
                            Text("Muse 官方内嵌")
                        }
                        Button(onClick = { onCallModeChange(RingAgentForegroundService.CALL_MODE_CUSTOM_TTS) }) {
                            Text("自定义音色")
                        }
                    }
                }
                if (isOfficial) {
                    OutlinedTextField(
                        value = museEntryUrl,
                        onValueChange = onMuseEntryUrlChange,
                        label = { Text("Muse 内嵌页面地址（默认 https://muse.ai）") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { onOpenEmbeddedMuse(false) }) {
                            Text("登录 / 预打开 Muse")
                        }
                        Button(onClick = { onOpenEmbeddedMuse(true) }) {
                            Text("直接内嵌发起通话")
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
