package dev.ringagent.call

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 灵响 iOS Liquid Glass 全屏来电与实时语音通话界面。
 *
 * 特性：
 * - 锁屏亮屏即弹，展示呼吸感极光与磨砂液态玻璃操作面板；
 * - 通话中支持实时波形、流式字幕、听筒/免提/蓝牙/静音一键切换；
 * - 点击顶部「缩入灵动岛」、按返回键或切回桌面时自动收起至全局顶部灵动岛胶囊，通话全程不断线。
 */
class IncomingCallActivity : ComponentActivity() {

    private var currentCallId by mutableStateOf("")
    private var callerName by mutableStateOf("Muse")
    private var callMode by mutableStateOf("normal")
    private var greetingText by mutableStateOf("")

    private var isAnswered by mutableStateOf(false)
    private var connectedAtMs by mutableLongStateOf(0L)
    private var latestSubtitle by mutableStateOf("")
    private var isMuted by mutableStateOf(false)
    private var activeRoute by mutableStateOf(ROUTE_SPEAKER)
    private var bluetoothAvailable by mutableStateOf(false)
    private var audioLevel by mutableFloatStateOf(0f)
    private var aiSpeaking by mutableStateOf(false)
    private var deviceLocked by mutableStateOf(false)

    private val serviceEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_SERVICE_CALL_ENDED -> finish()
                ACTION_SERVICE_TRANSCRIPT -> {
                    val role = intent.getStringExtra(EXTRA_TRANSCRIPT_ROLE).orEmpty()
                    val text = intent.getStringExtra(EXTRA_TRANSCRIPT_TEXT).orEmpty()
                    val prefix = if (role == "user") "我：" else ""
                    if (text.isNotBlank()) {
                        latestSubtitle = "$prefix$text"
                    }
                }
                ACTION_SERVICE_AUDIO_STATE -> {
                    activeRoute = intent.getStringExtra(EXTRA_AUDIO_ROUTE).orEmpty().ifBlank { ROUTE_SPEAKER }
                    isMuted = intent.getBooleanExtra(EXTRA_MUTED, false)
                    bluetoothAvailable = intent.getBooleanExtra(EXTRA_BLUETOOTH_AVAILABLE, false)
                }
                ACTION_SERVICE_AUDIO_LEVEL -> {
                    audioLevel = intent.getFloatExtra(EXTRA_AUDIO_LEVEL, 0f)
                    aiSpeaking = intent.getBooleanExtra(EXTRA_SPEAKING, false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        enableLockScreenWakeup()
        registerServiceEventReceiver()
        applyIntentState(intent)

        setContent {
            // 显式注入深色主题，彻底修复此前未包裹 ProvideRingTheme 导致内部卡片回退成浅色白底白字的配色 Bug
            ProvideRingTheme(appearance = RingAppearanceConfig(themeMode = RingThemeMode.DARK)) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = LiquidColors.AccentSky,
                        onPrimary = Color.White,
                        surface = LiquidColors.CanvasElevated,
                        onSurface = LiquidColors.TextPrimary,
                    )
                ) {
                    // 通话中按返回键自动缩入顶部灵动岛，而不是误挂断
                    BackHandler(enabled = isAnswered) {
                        minimizeToDynamicIsland()
                    }

                    IncomingCallScreen(
                        callerName = callerName,
                        mode = callMode,
                        greetingText = greetingText,
                        latestSubtitle = latestSubtitle,
                        isAnswered = isAnswered,
                        connectedAtMs = connectedAtMs,
                        isMuted = isMuted,
                        activeRoute = activeRoute,
                        bluetoothAvailable = bluetoothAvailable,
                        audioLevel = audioLevel,
                        aiSpeaking = aiSpeaking,
                        canEnterPhoneControl = !deviceLocked,
                        onAccept = {
                            isAnswered = true
                            if (connectedAtMs == 0L) connectedAtMs = System.currentTimeMillis()
                            sendCallActionBroadcast(ACTION_UI_ACCEPT, currentCallId)
                        },
                        onReject = {
                            sendCallActionBroadcast(ACTION_UI_REJECT, currentCallId)
                            finish()
                        },
                        onHangup = {
                            sendCallActionBroadcast(ACTION_UI_HANGUP, currentCallId)
                            finish()
                        },
                        onMinimize = {
                            minimizeToDynamicIsland()
                        },
                        onEnterPhoneControl = {
                            enterPhoneControlMode()
                        },
                        onToggleMute = {
                            val nextMuted = !isMuted
                            isMuted = nextMuted
                            sendBroadcast(
                                Intent(ACTION_UI_TOGGLE_MUTE).apply {
                                    setPackage(packageName)
                                    putExtra(EXTRA_CALL_ID, currentCallId)
                                    putExtra(EXTRA_MUTED, nextMuted)
                                }
                            )
                        },
                        onSelectRoute = { route ->
                            sendBroadcast(
                                Intent(ACTION_UI_SET_AUDIO_ROUTE).apply {
                                    setPackage(packageName)
                                    putExtra(EXTRA_CALL_ID, currentCallId)
                                    putExtra(EXTRA_AUDIO_ROUTE, route)
                                }
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentState(intent)
    }

    override fun onResume() {
        super.onResume()
        deviceLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        // 回到全屏通话页时隐藏顶部灵动岛，避免视觉重叠
        sendCallActionBroadcast(ACTION_UI_CALL_FOREGROUND, currentCallId)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // 通话中上滑回桌面或切换其他 App 时，自动弹出顶部灵动岛胶囊
        if (isAnswered && !isFinishing) {
            sendCallActionBroadcast(ACTION_UI_MINIMIZE_CALL, currentCallId)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(serviceEventReceiver) }
        super.onDestroy()
    }

    private fun applyIntentState(intent: Intent) {
        currentCallId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty().ifBlank { currentCallId }
        callerName = intent.getStringExtra(EXTRA_CALLER_NAME).orEmpty().ifBlank { "Muse" }
        callMode = intent.getStringExtra(EXTRA_CALL_MODE).orEmpty().ifBlank { "normal" }
        greetingText = intent.getStringExtra(EXTRA_GREETING_TEXT).orEmpty()
        val restoreSubtitle = intent.getStringExtra(EXTRA_TRANSCRIPT_TEXT).orEmpty()
        if (restoreSubtitle.isNotBlank()) {
            latestSubtitle = restoreSubtitle
        }
        val startedAt = intent.getLongExtra(EXTRA_CONNECTED_AT_MS, 0L)
        if (startedAt > 0L) {
            connectedAtMs = startedAt
        }
        if (intent.getBooleanExtra(EXTRA_AUTO_ANSWERED, false)) {
            isAnswered = true
            if (connectedAtMs == 0L) connectedAtMs = System.currentTimeMillis()
        }
    }

    /** 收起全屏通话界面至顶部灵动岛，直接留在 App 内部页面而不把整个应用踢回桌面。 */
    private fun minimizeToDynamicIsland() {
        sendCallActionBroadcast(ACTION_UI_MINIMIZE_CALL, currentCallId)
        finish()
    }

    /** 通话中一键进入受控手机操控模式：通知前台服务缩入灵动岛、外放护航并拉起桌面或风险引导。 */
    private fun enterPhoneControlMode() {
        sendCallActionBroadcast(ACTION_UI_ENTER_PHONE_CONTROL, currentCallId)
        finish()
    }

    private fun registerServiceEventReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_SERVICE_CALL_ENDED)
            addAction(ACTION_SERVICE_TRANSCRIPT)
            addAction(ACTION_SERVICE_AUDIO_STATE)
            addAction(ACTION_SERVICE_AUDIO_LEVEL)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceEventReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(serviceEventReceiver, filter)
        }
    }

    /** 申请锁屏展示与亮屏唤醒，确保手机黑屏锁屏时也能立刻弹出全屏来电。 */
    private fun enableLockScreenWakeup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(KeyguardManager::class.java)
            km?.requestDismissKeyguard(this, null)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun sendCallActionBroadcast(action: String, callId: String) {
        sendBroadcast(
            Intent(action).apply {
                setPackage(packageName)
                putExtra(EXTRA_CALL_ID, callId)
            }
        )
    }

    companion object {
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_CALLER_NAME = "extra_caller_name"
        const val EXTRA_CALL_MODE = "extra_call_mode"
        const val EXTRA_GREETING_TEXT = "extra_greeting_text"
        const val EXTRA_AUTO_ANSWERED = "extra_auto_answered"
        const val EXTRA_CONNECTED_AT_MS = "extra_connected_at_ms"
        const val EXTRA_TRANSCRIPT_ROLE = "extra_transcript_role"
        const val EXTRA_TRANSCRIPT_TEXT = "extra_transcript_text"
        const val EXTRA_MUTED = "extra_muted"
        const val EXTRA_AUDIO_ROUTE = "extra_audio_route"
        const val EXTRA_BLUETOOTH_AVAILABLE = "extra_bluetooth_available"
        const val EXTRA_AUDIO_LEVEL = "extra_audio_level"
        const val EXTRA_SPEAKING = "extra_speaking"

        const val ROUTE_EARPIECE = "earpiece"
        const val ROUTE_SPEAKER = "speaker"
        const val ROUTE_BLUETOOTH = "bluetooth"

        const val ACTION_UI_ACCEPT = "dev.ringagent.action.UI_ACCEPT"
        const val ACTION_UI_REJECT = "dev.ringagent.action.UI_REJECT"
        const val ACTION_UI_HANGUP = "dev.ringagent.action.UI_HANGUP"
        const val ACTION_UI_TOGGLE_MUTE = "dev.ringagent.action.UI_TOGGLE_MUTE"
        const val ACTION_UI_SET_AUDIO_ROUTE = "dev.ringagent.action.UI_SET_AUDIO_ROUTE"
        const val ACTION_UI_MINIMIZE_CALL = "dev.ringagent.action.UI_MINIMIZE_CALL"
        const val ACTION_UI_CALL_FOREGROUND = "dev.ringagent.action.UI_CALL_FOREGROUND"
        const val ACTION_UI_ENTER_PHONE_CONTROL = "dev.ringagent.action.UI_ENTER_PHONE_CONTROL"

        const val ACTION_SERVICE_CALL_ENDED = "dev.ringagent.action.SERVICE_CALL_ENDED"
        const val ACTION_SERVICE_TRANSCRIPT = "dev.ringagent.action.SERVICE_TRANSCRIPT"
        const val ACTION_SERVICE_AUDIO_STATE = "dev.ringagent.action.SERVICE_AUDIO_STATE"
        const val ACTION_SERVICE_AUDIO_LEVEL = "dev.ringagent.action.SERVICE_AUDIO_LEVEL"
    }
}

@Composable
private fun IncomingCallScreen(
    callerName: String,
    mode: String,
    greetingText: String,
    latestSubtitle: String,
    isAnswered: Boolean,
    connectedAtMs: Long,
    isMuted: Boolean,
    activeRoute: String,
    bluetoothAvailable: Boolean,
    audioLevel: Float,
    aiSpeaking: Boolean,
    canEnterPhoneControl: Boolean = true,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onHangup: () -> Unit,
    onMinimize: () -> Unit,
    onEnterPhoneControl: () -> Unit,
    onToggleMute: () -> Unit,
    onSelectRoute: (String) -> Unit,
) {
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isAnswered, connectedAtMs) {
        if (!isAnswered || connectedAtMs <= 0L) {
            elapsedMs = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedMs = System.currentTimeMillis() - connectedAtMs
            delay(500L)
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "avatarPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (aiSpeaking || !isAnswered) 1.09f else 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )

    LiquidGlassBackground(warmAccent = mode == "alarm_wakeup", forceDark = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // ---------- 顶栏：模式状态胶囊 + 缩入灵动岛按钮 ----------
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidStatusPill(
                    text = when {
                        !isAnswered && mode == "alarm_wakeup" -> "强力叫醒来电"
                        !isAnswered -> "Muse 官方暗号来电"
                        isMuted -> "通话中 · 已静音"
                        else -> "加密通话 · ${formatCallDuration(elapsedMs)}"
                    },
                    dotColor = when {
                        !isAnswered && mode == "alarm_wakeup" -> LiquidColors.AccentAmber
                        isMuted -> LiquidColors.AccentAmber
                        isAnswered -> LiquidColors.AccentEmerald
                        else -> LiquidColors.AccentSky
                    },
                )

                if (isAnswered) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (canEnterPhoneControl) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(LiquidColors.AccentSky.copy(alpha = 0.22f))
                                    .border(1.dp, LiquidColors.AccentSky.copy(alpha = 0.45f), CircleShape)
                                    .clickable(onClick = onEnterPhoneControl)
                                    .padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PanTool,
                                    contentDescription = "进入手机操控模式",
                                    tint = LiquidColors.AccentSky,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "操控模式",
                                    color = LiquidColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                                .clickable(onClick = onMinimize)
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "缩入灵动岛",
                                tint = LiquidColors.TextPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "灵动岛",
                                color = LiquidColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // ---------- 中央区：液态玻璃光球头像 + 呼叫名 + 波形 + 实时字幕气泡 ----------
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // 呼吸光环 + 液态玻璃头像球
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(126.dp)
                            .scale(pulseScale)
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        (if (aiSpeaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky)
                                            .copy(alpha = 0.30f),
                                        Color.Transparent,
                                    )
                                )
                            ),
                    )
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.22f),
                                        LiquidColors.AccentIndigo.copy(alpha = 0.35f),
                                        LiquidColors.AccentSky.copy(alpha = 0.22f),
                                    )
                                )
                            )
                            .border(
                                width = 1.5.dp,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.50f),
                                        Color.White.copy(alpha = 0.08f),
                                    )
                                ),
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = callerName.take(1).ifBlank { "M" },
                            color = Color.White,
                            fontSize = 38.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = callerName,
                    color = LiquidColors.TextPrimary,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                )

                Spacer(modifier = Modifier.height(6.dp))

                val routeLabel = when (activeRoute) {
                    IncomingCallActivity.ROUTE_EARPIECE -> "听筒"
                    IncomingCallActivity.ROUTE_BLUETOOTH -> "蓝牙耳机"
                    else -> "扬声器免提"
                }
                Text(
                    text = if (isAnswered) {
                        "当前输出：$routeLabel" + if (aiSpeaking) " · 正在回复" else ""
                    } else {
                        "端到端加密语音通话"
                    },
                    color = LiquidColors.TextSecondary,
                    fontSize = 13.sp,
                )

                if (isAnswered) {
                    Spacer(modifier = Modifier.height(18.dp))
                    LiveAudioWaveform(
                        level = if (isMuted) 0f else audioLevel,
                        speaking = aiSpeaking,
                        barColor = if (aiSpeaking) LiquidColors.AccentEmerald else LiquidColors.AccentSky,
                        barCount = 7,
                        barWidth = 4.dp,
                        maxBarHeight = 28.dp,
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                // 磨砂玻璃实时字幕卡片
                val captionText = when {
                    isAnswered && isMuted -> "麦克风已静音，对方暂时听不到你的声音"
                    isAnswered && latestSubtitle.isNotBlank() -> latestSubtitle
                    isAnswered -> "已接通，可以直接开口说话，支持随时打断"
                    else -> greetingText.ifBlank { "云端语音通话呼叫中..." }
                }
                val captionScroll = rememberScrollState()
                LaunchedEffect(captionText) {
                    captionScroll.animateScrollTo(captionScroll.maxValue)
                }
                LiquidGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 76.dp, max = 180.dp),
                    cornerRadius = 18.dp,
                    tintColor = LiquidColors.CanvasElevated,
                    opacityOverride = 0.86f,
                    borderAlpha = 0.16f,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(captionScroll)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = captionText,
                            color = LiquidColors.TextPrimary.copy(alpha = 0.92f),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // ---------- 底部区：iOS 磨砂液态玻璃通话控制面板 ----------
            if (!isAnswered) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 28.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiquidCircleAction(
                        icon = Icons.Rounded.CallEnd,
                        label = "拒接",
                        active = true,
                        size = 74.dp,
                        activeBg = LiquidColors.AccentRed,
                        activeIconTint = Color.White,
                        onClick = onReject,
                    )
                    LiquidCircleAction(
                        icon = Icons.Rounded.Call,
                        label = "接听",
                        active = true,
                        size = 74.dp,
                        activeBg = Color(0xFF22C55E),
                        activeIconTint = Color.White,
                        onClick = onAccept,
                    )
                }
            } else {
                LiquidGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    cornerRadius = 24.dp,
                    tintColor = LiquidColors.CanvasElevated,
                    opacityOverride = 0.86f,
                    borderAlpha = 0.18f,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            LiquidCircleAction(
                                icon = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                label = if (isMuted) "已静音" else "静音",
                                active = isMuted,
                                size = 58.dp,
                                activeBg = LiquidColors.AccentAmber,
                                activeIconTint = LiquidColors.CanvasDeep,
                                onClick = onToggleMute,
                            )
                            LiquidCircleAction(
                                icon = Icons.Rounded.Hearing,
                                label = "听筒",
                                active = activeRoute == IncomingCallActivity.ROUTE_EARPIECE,
                                size = 58.dp,
                                onClick = { onSelectRoute(IncomingCallActivity.ROUTE_EARPIECE) },
                            )
                            LiquidCircleAction(
                                icon = Icons.AutoMirrored.Rounded.VolumeUp,
                                label = "免提",
                                active = activeRoute == IncomingCallActivity.ROUTE_SPEAKER,
                                size = 58.dp,
                                onClick = {
                                    val next = if (activeRoute == IncomingCallActivity.ROUTE_SPEAKER) {
                                        IncomingCallActivity.ROUTE_EARPIECE
                                    } else {
                                        IncomingCallActivity.ROUTE_SPEAKER
                                    }
                                    onSelectRoute(next)
                                },
                            )
                            LiquidCircleAction(
                                icon = Icons.Rounded.BluetoothAudio,
                                label = "蓝牙",
                                active = activeRoute == IncomingCallActivity.ROUTE_BLUETOOTH,
                                enabled = bluetoothAvailable || activeRoute == IncomingCallActivity.ROUTE_BLUETOOTH,
                                size = 58.dp,
                                onClick = {
                                    val next = if (activeRoute == IncomingCallActivity.ROUTE_BLUETOOTH) {
                                        IncomingCallActivity.ROUTE_EARPIECE
                                    } else {
                                        IncomingCallActivity.ROUTE_BLUETOOTH
                                    }
                                    onSelectRoute(next)
                                },
                            )
                        }

                        Spacer(modifier = Modifier.height(22.dp))

                        // 红色挂断主圆钮
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(LiquidColors.AccentRed)
                                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                .clickable(onClick = onHangup),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CallEnd,
                                contentDescription = "挂断",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
