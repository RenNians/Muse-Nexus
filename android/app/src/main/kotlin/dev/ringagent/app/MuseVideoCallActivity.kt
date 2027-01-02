// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import dev.ringagent.app.ui.MuseVideoCallScreen
import dev.ringagent.app.ui.PendingCallPhoto
import dev.ringagent.call.IncomingCallActivity
import dev.ringagent.call.LiquidColors
import dev.ringagent.call.ProvideRingTheme
import dev.ringagent.call.RingAppearanceConfig
import dev.ringagent.call.RingThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 官方实时视频通话全屏宿主页面（`RealtimeVideoCall` + `AndroidH264SurfaceDecoder`）。
 *
 * 特性：
 * - 支持硬件解码显示云端 Muse 实时 H.264 视频形象与双向实时语音；
 * - 支持通话中一键调起系统相机拍一张照片（或从相册选图），经预览确认后通过官方图片通道发给 Muse，全程不中断通话；
 * - 支持返回键/左上角按钮一键缩入顶部灵动岛，再点灵动岛秒级恢复画面并自动请求关键帧。
 */
class MuseVideoCallActivity : ComponentActivity() {

    private var pendingPhoto by mutableStateOf<PendingCallPhoto?>(null)
    private var pendingCaptureFile: File? = null
    private var isLaunchingExternalPicker = false

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        isLaunchingExternalPicker = false
        val captured = pendingCaptureFile
        pendingCaptureFile = null
        if (success && captured != null && captured.isFile && captured.length() > 0L) {
            pendingPhoto = PendingCallPhoto(localPath = captured.absolutePath, fromCamera = true)
        } else {
            runCatching { captured?.delete() }
        }
    }

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        isLaunchingExternalPicker = false
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val copied = copyUriToTempPhoto(uri)
            withContext(Dispatchers.Main) {
                if (copied != null) {
                    pendingPhoto = PendingCallPhoto(localPath = copied.absolutePath, fromCamera = false)
                } else {
                    Toast.makeText(this@MuseVideoCallActivity, "无法读取所选图片", Toast.LENGTH_SHORT).show()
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (intent?.getBooleanExtra(EXTRA_START_IF_IDLE, false) == true && !MuseVideoCallBridge.state.value.active) {
            ContextCompat.startForegroundService(
                this,
                Intent(this, NexusForegroundService::class.java).apply {
                    action = NexusForegroundService.ACTION_START_MUSE_VIDEO_CALL
                },
            )
        }

        setContent {
            val callState by MuseVideoCallBridge.state.collectAsState()
            var seenActive by androidx.compose.runtime.remember { mutableStateOf(callState.active) }
            LaunchedEffect(callState.active) {
                if (callState.active) {
                    seenActive = true
                } else if (seenActive) {
                    finish()
                }
            }

            ProvideRingTheme(appearance = RingAppearanceConfig(themeMode = RingThemeMode.DARK)) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = LiquidColors.AccentSky,
                        onPrimary = Color.White,
                        surface = LiquidColors.CanvasElevated,
                        onSurface = LiquidColors.TextPrimary,
                    ),
                ) {
                    BackHandler(enabled = callState.active) {
                        minimizeToDynamicIsland()
                    }
                    MuseVideoCallScreen(
                        state = callState,
                        pendingPhoto = pendingPhoto,
                        onMinimize = { minimizeToDynamicIsland() },
                        onToggleMute = {
                            sendCallAction(
                                action = IncomingCallActivity.ACTION_UI_TOGGLE_MUTE,
                                callId = callState.callId,
                            ) {
                                putExtra(IncomingCallActivity.EXTRA_MUTED, !callState.isMuted)
                            }
                        },
                        onCycleAudioRoute = {
                            val next = when (callState.audioRoute) {
                                IncomingCallActivity.ROUTE_SPEAKER -> IncomingCallActivity.ROUTE_EARPIECE
                                IncomingCallActivity.ROUTE_EARPIECE -> if (callState.bluetoothAvailable) {
                                    IncomingCallActivity.ROUTE_BLUETOOTH
                                } else {
                                    IncomingCallActivity.ROUTE_SPEAKER
                                }
                                else -> IncomingCallActivity.ROUTE_SPEAKER
                            }
                            sendCallAction(
                                action = IncomingCallActivity.ACTION_UI_SET_AUDIO_ROUTE,
                                callId = callState.callId,
                            ) {
                                putExtra(IncomingCallActivity.EXTRA_AUDIO_ROUTE, next)
                            }
                        },
                        onCapturePhoto = { launchSystemCamera() },
                        onPickPhoto = { launchPhotoPicker() },
                        onHangup = {
                            sendCallAction(
                                action = IncomingCallActivity.ACTION_UI_HANGUP,
                                callId = callState.callId,
                            )
                            finish()
                        },
                        onConfirmSendPhoto = { caption ->
                            val target = pendingPhoto ?: return@MuseVideoCallScreen
                            pendingPhoto = null
                            sendPhotoToMuseDuringCall(target, caption)
                        },
                        onRetakePhoto = {
                            val old = pendingPhoto
                            pendingPhoto = null
                            if (old != null) runCatching { File(old.localPath).delete() }
                            launchSystemCamera()
                        },
                        onDismissPhoto = {
                            val old = pendingPhoto
                            pendingPhoto = null
                            if (old != null) runCatching { File(old.localPath).delete() }
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val callId = MuseVideoCallBridge.state.value.callId
        if (callId.isNotBlank()) {
            sendCallAction(IncomingCallActivity.ACTION_UI_CALL_FOREGROUND, callId)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isLaunchingExternalPicker && MuseVideoCallBridge.state.value.active && !isFinishing) {
            sendCallAction(IncomingCallActivity.ACTION_UI_MINIMIZE_CALL, MuseVideoCallBridge.state.value.callId)
        }
    }

    private fun minimizeToDynamicIsland() {
        val callId = MuseVideoCallBridge.state.value.callId
        if (callId.isNotBlank()) {
            sendCallAction(IncomingCallActivity.ACTION_UI_MINIMIZE_CALL, callId)
        }
        finish()
    }

    private fun launchSystemCamera() {
        runCatching {
            val dir = File(cacheDir, "call_photos").apply { mkdirs() }
            val photoFile = File(dir, "call_snap_${System.currentTimeMillis()}.jpg")
            pendingCaptureFile = photoFile
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
            isLaunchingExternalPicker = true
            takePictureLauncher.launch(uri)
        }.onFailure { err ->
            isLaunchingExternalPicker = false
            pendingCaptureFile = null
            Toast.makeText(this, "无法调起系统相机：${err.message ?: "请检查相机应用"}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchPhotoPicker() {
        runCatching {
            isLaunchingExternalPicker = true
            pickPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure { err ->
            isLaunchingExternalPicker = false
            Toast.makeText(this, "无法打开系统相册：${err.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyUriToTempPhoto(uri: Uri): File? = runCatching {
        val dir = File(cacheDir, "call_photos").apply { mkdirs() }
        val target = File(dir, "call_pick_${System.currentTimeMillis()}.jpg")
        contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        if (target.length() > 0L) target else null
    }.getOrNull()

    private fun sendPhotoToMuseDuringCall(photo: PendingCallPhoto, caption: String) {
        lifecycleScope.launch {
            MuseVideoCallBridge.onPhotoSendingChanged(sending = true, banner = "正在压缩并发送照片给 Muse...")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val srcFile = File(photo.localPath)
                    val rawBytes = srcFile.readBytes()
                    val mime = guessImageMime(rawBytes)
                    val prepared = ChatImagePreparer.prepare(rawBytes, mime)
                    val ext = ChatImagePreparer.extensionFor(prepared.mime)
                    val msgId = "call_img_${System.currentTimeMillis()}"
                    val savedDir = File(filesDir, "chat_images").apply { mkdirs() }
                    val persisted = File(savedDir, "$msgId.$ext").apply { writeBytes(prepared.bytes) }
                    runCatching { srcFile.delete() }

                    val displayCaption = caption.ifBlank { "视频通话中拍了一张照片给你看" }
                    val userMsg = ChatUiMessage(
                        id = msgId,
                        role = ChatRole.USER,
                        text = displayCaption,
                        localImagePath = persisted.absolutePath,
                        localMimeType = prepared.mime,
                        deliveryStatus = ChatDeliveryStatus.SENDING,
                    )
                    RingChatAndFeedStore.appendMessage(userMsg)

                    val sendRes = MuseGadgetController.getInstance(this@MuseVideoCallActivity)
                        .sendImageChatNonBlocking(
                            imageBytes = prepared.bytes,
                            mimeType = prepared.mime,
                            fileName = persisted.name,
                            caption = displayCaption,
                        )
                    if (sendRes.isSuccess) {
                        RingChatAndFeedStore.setDeliveryStatus(msgId, ChatDeliveryStatus.SENT)
                    } else {
                        RingChatAndFeedStore.setDeliveryStatus(
                            id = msgId,
                            status = ChatDeliveryStatus.FAILED,
                            error = sendRes.exceptionOrNull()?.message ?: "发送失败",
                        )
                        throw sendRes.exceptionOrNull() ?: IllegalStateException("图片发送失败")
                    }
                }
            }
            if (result.isSuccess) {
                MuseVideoCallBridge.onPhotoSendingChanged(
                    sending = false,
                    banner = "已发送给 Muse，可以直接开口问它这张图",
                )
            } else {
                MuseVideoCallBridge.onPhotoSendingChanged(
                    sending = false,
                    banner = "发送失败：${result.exceptionOrNull()?.message ?: "请检查网络"}",
                )
            }
            delay(4_500L)
            if (!MuseVideoCallBridge.state.value.isSendingPhoto) {
                MuseVideoCallBridge.onPhotoSendingChanged(sending = false, banner = "")
            }
        }
    }

    private fun guessImageMime(bytes: ByteArray): String {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        ) {
            return "image/webp"
        }
        return "image/jpeg"
    }

    private fun sendCallAction(
        action: String,
        callId: String,
        extras: Intent.() -> Unit = {},
    ) {
        sendBroadcast(
            Intent(action).apply {
                setPackage(packageName)
                putExtra(IncomingCallActivity.EXTRA_CALL_ID, callId)
                extras()
            },
        )
    }

    companion object {
        const val EXTRA_START_IF_IDLE = "extra_start_if_idle"
    }
}
