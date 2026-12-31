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
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 灵响毛坯房全屏来电与实时通话界面。
 *
 * 响铃与震动统一交由前台服务的 CallRinger 控制；本界面专注锁屏亮屏展示、
 * 来电信息呈现、P1 实时对话字幕展示、通话中听筒/免提/蓝牙/静音控制，
 * 以及接听/拒接/挂断操作回传。
 */
class IncomingCallActivity : ComponentActivity() {

    private var isAnswered by mutableStateOf(false)
    private var latestSubtitle by mutableStateOf("")
    private var isMuted by mutableStateOf(false)
    private var activeRoute by mutableStateOf(ROUTE_SPEAKER)
    private var bluetoothAvailable by mutableStateOf(false)

    private val serviceEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_SERVICE_CALL_ENDED -> finish()
                ACTION_SERVICE_TRANSCRIPT -> {
                    val role = intent.getStringExtra(EXTRA_TRANSCRIPT_ROLE).orEmpty()
                    val text = intent.getStringExtra(EXTRA_TRANSCRIPT_TEXT).orEmpty()
                    val prefix = if (role == "user") "我：" else "AI："
                    if (text.isNotBlank()) {
                        latestSubtitle = "$prefix$text"
                    }
                }
                ACTION_SERVICE_AUDIO_STATE -> {
                    activeRoute = intent.getStringExtra(EXTRA_AUDIO_ROUTE).orEmpty().ifBlank { ROUTE_SPEAKER }
                    isMuted = intent.getBooleanExtra(EXTRA_MUTED, false)
                    bluetoothAvailable = intent.getBooleanExtra(EXTRA_BLUETOOTH_AVAILABLE, false)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLockScreenWakeup()
        registerServiceEventReceiver()

        val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
        val callerName = intent.getStringExtra(EXTRA_CALLER_NAME).orEmpty().ifBlank { "AI 管家" }
        val mode = intent.getStringExtra(EXTRA_CALL_MODE).orEmpty().ifBlank { "normal" }
        val greetingText = intent.getStringExtra(EXTRA_GREETING_TEXT).orEmpty()
        isAnswered = intent.getBooleanExtra(EXTRA_AUTO_ANSWERED, false)

        setContent {
            MaterialTheme {
                IncomingCallScreen(
                    callerName = callerName,
                    mode = mode,
                    greetingText = greetingText,
                    latestSubtitle = latestSubtitle,
                    isAnswered = isAnswered,
                    isMuted = isMuted,
                    activeRoute = activeRoute,
                    bluetoothAvailable = bluetoothAvailable,
                    onAccept = {
                        isAnswered = true
                        sendCallActionBroadcast(ACTION_UI_ACCEPT, callId)
                    },
                    onReject = {
                        sendCallActionBroadcast(ACTION_UI_REJECT, callId)
                        finish()
                    },
                    onHangup = {
                        sendCallActionBroadcast(ACTION_UI_HANGUP, callId)
                        finish()
                    },
                    onToggleMute = {
                        val nextMuted = !isMuted
                        isMuted = nextMuted
                        sendBroadcast(
                            Intent(ACTION_UI_TOGGLE_MUTE).apply {
                                setPackage(packageName)
                                putExtra(EXTRA_CALL_ID, callId)
                                putExtra(EXTRA_MUTED, nextMuted)
                            }
                        )
                    },
                    onSelectRoute = { route ->
                        sendBroadcast(
                            Intent(ACTION_UI_SET_AUDIO_ROUTE).apply {
                                setPackage(packageName)
                                putExtra(EXTRA_CALL_ID, callId)
                                putExtra(EXTRA_AUDIO_ROUTE, route)
                            }
                        )
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO_ANSWERED, false)) {
            isAnswered = true
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(serviceEventReceiver) }
        super.onDestroy()
    }

    private fun registerServiceEventReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_SERVICE_CALL_ENDED)
            addAction(ACTION_SERVICE_TRANSCRIPT)
            addAction(ACTION_SERVICE_AUDIO_STATE)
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
        const val EXTRA_TRANSCRIPT_ROLE = "extra_transcript_role"
        const val EXTRA_TRANSCRIPT_TEXT = "extra_transcript_text"
        const val EXTRA_MUTED = "extra_muted"
        const val EXTRA_AUDIO_ROUTE = "extra_audio_route"
        const val EXTRA_BLUETOOTH_AVAILABLE = "extra_bluetooth_available"

        const val ROUTE_EARPIECE = "earpiece"
        const val ROUTE_SPEAKER = "speaker"
        const val ROUTE_BLUETOOTH = "bluetooth"

        const val ACTION_UI_ACCEPT = "dev.ringagent.action.UI_ACCEPT"
        const val ACTION_UI_REJECT = "dev.ringagent.action.UI_REJECT"
        const val ACTION_UI_HANGUP = "dev.ringagent.action.UI_HANGUP"
        const val ACTION_UI_TOGGLE_MUTE = "dev.ringagent.action.UI_TOGGLE_MUTE"
        const val ACTION_UI_SET_AUDIO_ROUTE = "dev.ringagent.action.UI_SET_AUDIO_ROUTE"
        const val ACTION_SERVICE_CALL_ENDED = "dev.ringagent.action.SERVICE_CALL_ENDED"
        const val ACTION_SERVICE_TRANSCRIPT = "dev.ringagent.action.SERVICE_TRANSCRIPT"
        const val ACTION_SERVICE_AUDIO_STATE = "dev.ringagent.action.SERVICE_AUDIO_STATE"
    }
}

@Composable
private fun IncomingCallScreen(
    callerName: String,
    mode: String,
    greetingText: String,
    latestSubtitle: String,
    isAnswered: Boolean,
    isMuted: Boolean,
    activeRoute: String,
    bluetoothAvailable: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onSelectRoute: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF12141A))
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(modifier = Modifier.height(64.dp))
            Text(
                text = if (mode == "alarm_wakeup") "强力叫醒来电" else "灵响 AI 来电",
                color = Color(0xFF9AA4B2),
                fontSize = 16.sp,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = callerName,
                color = Color.White,
                fontSize = 36.sp,
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (isAnswered) {
                val routeLabel = when (activeRoute) {
                    IncomingCallActivity.ROUTE_EARPIECE -> "听筒"
                    IncomingCallActivity.ROUTE_BLUETOOTH -> "蓝牙耳机"
                    else -> "扬声器免提"
                }
                Text(
                    text = "输出：$routeLabel" + if (isMuted) " · 麦克风已静音" else "",
                    color = Color(0xFF60A5FA),
                    fontSize = 13.sp,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = when {
                    isAnswered && isMuted -> "麦克风已静音（AI 听不到你说话）"
                    isAnswered && latestSubtitle.isNotBlank() -> latestSubtitle
                    isAnswered -> "通话中（可直接开口对话，支持随时打断）"
                    else -> greetingText.ifBlank { "等待接听..." }
                },
                color = Color(0xFFD0D7E2),
                fontSize = 16.sp,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!isAnswered) {
                Row(horizontalArrangement = Arrangement.Center) {
                    Button(
                        onClick = onReject,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9383A)),
                    ) {
                        Text("拒接", fontSize = 18.sp)
                    }
                    Spacer(modifier = Modifier.width(48.dp))
                    Button(
                        onClick = onAccept,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF28A745)),
                    ) {
                        Text("接听", fontSize = 18.sp)
                    }
                }
            } else {
                // 通话音频控制栏：静音 / 听筒 / 免提 / 蓝牙
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    AudioControlButton(
                        label = if (isMuted) "已静音" else "静音",
                        active = isMuted,
                        activeColor = Color(0xFFD97706),
                        onClick = onToggleMute,
                    )
                    AudioControlButton(
                        label = "听筒",
                        active = activeRoute == IncomingCallActivity.ROUTE_EARPIECE,
                        onClick = { onSelectRoute(IncomingCallActivity.ROUTE_EARPIECE) },
                    )
                    AudioControlButton(
                        label = "免提",
                        active = activeRoute == IncomingCallActivity.ROUTE_SPEAKER,
                        onClick = {
                            // 再次点击已开启的“免提”时自动关闭免提并切回听筒，符合原生电话直觉
                            val next = if (activeRoute == IncomingCallActivity.ROUTE_SPEAKER) {
                                IncomingCallActivity.ROUTE_EARPIECE
                            } else {
                                IncomingCallActivity.ROUTE_SPEAKER
                            }
                            onSelectRoute(next)
                        },
                    )
                    AudioControlButton(
                        label = "蓝牙",
                        active = activeRoute == IncomingCallActivity.ROUTE_BLUETOOTH,
                        enabled = bluetoothAvailable || activeRoute == IncomingCallActivity.ROUTE_BLUETOOTH,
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

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = onHangup,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9383A)),
                    contentPadding = PaddingValues(horizontal = 36.dp, vertical = 12.dp),
                ) {
                    Text("挂断", fontSize = 18.sp)
                }
            }
        }
    }
}

@Composable
private fun AudioControlButton(
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    activeColor: Color = Color(0xFF2563EB),
    onClick: () -> Unit,
) {
    val bgColor = when {
        active -> activeColor
        enabled -> Color(0xFF252A36)
        else -> Color(0xFF1A1D26)
    }
    val textColor = if (enabled || active) Color.White else Color(0xFF6B7280)
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = bgColor,
            disabledContainerColor = bgColor,
            contentColor = textColor,
            disabledContentColor = textColor,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, fontSize = 14.sp)
    }
}
