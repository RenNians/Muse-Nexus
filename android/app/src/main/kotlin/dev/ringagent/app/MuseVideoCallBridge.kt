// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.util.Log
import android.view.Surface
import jp.nuits.muse.rtc.VideoH264Sink
import jp.nuits.muse.video.AndroidH264SurfaceDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 实时视频通话界面的声明式状态快照。
 *
 * 由 [MuseGadgetController] 与 [NexusForegroundService] 驱动更新，
 * 供 [MuseVideoCallActivity] 订阅渲染 H.264 画面、音轨状态与通话内拍照发图反馈。
 */
data class MuseVideoCallUiState(
    val active: Boolean = false,
    val callId: String = "",
    val callerName: String = "Muse",
    val connectedAtMs: Long = 0L,
    val transport: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val hasVideoFrame: Boolean = false,
    val subtitle: String = "",
    val isMuted: Boolean = false,
    val audioRoute: String = "speaker",
    val bluetoothAvailable: Boolean = false,
    val audioLevel: Float = 0f,
    val aiSpeaking: Boolean = false,
    val photoStatusBanner: String = "",
    val isSendingPhoto: Boolean = false,
)

/**
 * 官方实时视频通话（`RealtimeVideoCall`）与界面 `Surface` 之间的生命周期桥接器。
 *
 * 核心职责：
 * - 持有单实例硬件 H.264 解码器 [AndroidH264SurfaceDecoder]，使其独立于 Activity 重建或缩入灵动岛存活；
 * - 当界面重新挂载 `Surface`（如从相机拍照返回、从灵动岛恢复全屏）时，自动调用 [requestKeyframe] 向云端请求关键帧，实现秒级恢复画面；
 * - 通话彻底结束后安全释放硬件解码器，防止 MediaCodec 实例泄漏。
 */
object MuseVideoCallBridge {

    private const val TAG = "MuseVideoBridge"
    private val decoderLock = Any()

    private val _state = MutableStateFlow(MuseVideoCallUiState())
    val state: StateFlow<MuseVideoCallUiState> = _state.asStateFlow()

    @Volatile
    private var decoder: AndroidH264SurfaceDecoder? = null

    @Volatile
    private var attachedSurface: Surface? = null

    @Volatile
    private var keyframeRequester: (() -> Unit)? = null

    /**
     * 为新一通实时视频通话准备并返回一个硬件 H.264 解码器槽位。
     * 若界面已在等待中提前挂好 `Surface`，会立刻绑定并触发首帧解码。
     */
    fun prepareDecoderForCall(
        onKeyframeRequestBind: (() -> Unit)? = null,
    ): VideoH264Sink {
        keyframeRequester = onKeyframeRequestBind
        val created = AndroidH264SurfaceDecoder(
            onFirstFrameRendered = { width, height ->
                if (width > 0 && height > 0) {
                    _state.update {
                        it.copy(
                            videoWidth = width,
                            videoHeight = height,
                            hasVideoFrame = true,
                        )
                    }
                }
            },
            onVideoSizeChanged = { width, height ->
                if (width > 0 && height > 0) {
                    _state.update {
                        it.copy(
                            videoWidth = width,
                            videoHeight = height,
                            hasVideoFrame = true,
                        )
                    }
                }
            },
        )
        synchronized(decoderLock) {
            runCatching { decoder?.release() }
            decoder = created
            attachedSurface?.takeIf { it.isValid }?.let { surface ->
                runCatching { created.attachSurface(surface) }
                    .onFailure { Log.w(TAG, "attachSurface on prepare failed: ${it.message}") }
            }
        }
        return created
    }

    /** 绑定当前视频通话的关键帧请求回调（由 [MuseGadgetController] 在 `RealtimeVideoCall` 创建后注入）。 */
    fun bindKeyframeRequester(requester: (() -> Unit)?) {
        keyframeRequester = requester
        if (requester != null && attachedSurface?.isValid == true) {
            runCatching { requester.invoke() }
        }
    }

    /**
     * 供 [MuseVideoCallActivity] 的 `SurfaceHolder.Callback` 调用。
     * 传 `null` 表示界面暂离（如跳转相机或缩入灵动岛），只解绑画布不挂断通话。
     */
    fun attachSurface(surface: Surface?) {
        synchronized(decoderLock) {
            attachedSurface = surface
            val current = decoder ?: return
            val validSurface = surface?.takeIf { it.isValid }
            runCatching {
                current.attachSurface(validSurface)
                if (validSurface != null) {
                    keyframeRequester?.invoke()
                }
            }.onFailure { err ->
                Log.w(TAG, "attachSurface failed: ${err.message}")
            }
        }
    }

    fun onCallStarted(callId: String, callerName: String, connectedAtMs: Long, initialSubtitle: String) {
        _state.value = MuseVideoCallUiState(
            active = true,
            callId = callId,
            callerName = callerName,
            connectedAtMs = connectedAtMs,
            subtitle = initialSubtitle,
        )
    }

    fun onConnected(transport: String) {
        _state.update {
            it.copy(
                transport = transport,
                subtitle = if (it.subtitle.contains("正在建立")) "已接通 Muse 官方实时视频，可以直接开口说话" else it.subtitle,
            )
        }
    }

    fun onVideoFrame(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        _state.update {
            if (it.hasVideoFrame && it.videoWidth == width && it.videoHeight == height) {
                it
            } else {
                it.copy(videoWidth = width, videoHeight = height, hasVideoFrame = true)
            }
        }
    }

    fun onSubtitle(text: String) {
        if (text.isBlank()) return
        _state.update { it.copy(subtitle = text) }
    }

    fun onAudioLevel(level: Float, speaking: Boolean) {
        _state.update { it.copy(audioLevel = level, aiSpeaking = speaking) }
    }

    fun onAudioState(route: String, muted: Boolean, bluetoothAvailable: Boolean) {
        _state.update {
            it.copy(
                audioRoute = route,
                isMuted = muted,
                bluetoothAvailable = bluetoothAvailable,
            )
        }
    }

    fun onPhotoSendingChanged(sending: Boolean, banner: String = "") {
        _state.update {
            it.copy(
                isSendingPhoto = sending,
                photoStatusBanner = banner,
            )
        }
    }

    /** 结束视频通话并彻底释放硬件解码器，重置状态。 */
    fun onCallEnded() {
        keyframeRequester = null
        synchronized(decoderLock) {
            runCatching { decoder?.release() }
            decoder = null
        }
        _state.value = MuseVideoCallUiState()
    }
}
