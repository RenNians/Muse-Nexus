// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.ringagent.app.island.IslandAlertKind
import jp.nuits.muse.audio.AndroidSoundPlayer
import jp.nuits.muse.audio.DEFAULT_SOUND_ECHO_TAIL_MS
import jp.nuits.muse.audio.SoundPlayer
import jp.nuits.muse.audio.soundPlayCommand
import jp.nuits.muse.protocol.Command
import jp.nuits.muse.protocol.CommandFailure
import jp.nuits.muse.protocol.LinkSession

/**
 * 官方 `sound.play` 短音效播放桥接与声学回声门卫。
 *
 * 职责边界：
 * - 复用官方 SDK 的 `AndroidSoundPlayer`（内置 <=512 KiB、<=30 秒 MP3 校验与 220 ms 室内残响尾迹保护）；
 * - 在播放入口叠加工具隐私授权中心二级硬拦截，即使在防抖窗口内关闭 `sound.play` 也能立刻拦截；
 * - 向离线唤醒引擎暴露 [isPlayingOrInEchoTail]，防止手机播放自身提示音时误触发语音唤醒；
 * - 在实时语音/视频通话开始时通过 [interruptForCall] 立即静音并打断正在播放的短音效。
 */
object MuseSoundPlayerBridge {

    private const val TAG = "MuseSoundPlay"
    const val TOOL_ID = "sound.play"

    private val lock = Any()

    @Volatile
    private var rawPlayer: AndroidSoundPlayer? = null

    private fun ensurePlayer(): AndroidSoundPlayer {
        rawPlayer?.let { return it }
        return synchronized(lock) {
            rawPlayer ?: AndroidSoundPlayer(echoTailMs = DEFAULT_SOUND_ECHO_TAIL_MS).also {
                rawPlayer = it
            }
        }
    }

    /** 构造绑定当前 [LinkSession] 的官方 `sound.play` 设备指令，并接入本机隐私门控与事件记录。 */
    fun buildCommand(context: Context, link: LinkSession): Command {
        val app = context.applicationContext
        val guarded = GuardedSoundPlayer(app, ensurePlayer())
        return link.soundPlayCommand(guarded)
    }

    /** 供离线唤醒门卫查询：当前是否正在播放官方音效或处于残响抑制尾迹期。 */
    fun isPlayingOrInEchoTail(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val player = rawPlayer ?: return false
        return runCatching { player.isPlayingOrInEchoTail(nowElapsedMs) }.getOrDefault(false)
    }

    /** 进入实时语音/视频通话或解除配对时立即打断短音效播放，避免与通话音轨打架。 */
    fun interruptForCall() {
        runCatching { rawPlayer?.interrupt() }
    }

    /** 控制通话期间是否静音拦截 `sound.play`，通话结束后恢复。 */
    fun setMutedForCall(muted: Boolean) {
        runCatching {
            val player = rawPlayer ?: return
            player.muted = muted
            if (muted) player.interrupt()
        }
    }

    private class GuardedSoundPlayer(
        private val appContext: Context,
        private val delegate: AndroidSoundPlayer,
    ) : SoundPlayer {

        override val state: SoundPlayer.State
            get() {
                if (!MuseToolPermissionsStore.isEnabled(appContext, TOOL_ID)) {
                    return SoundPlayer.State.MUTED
                }
                return delegate.state
            }

        override val interruptions: Long
            get() = delegate.interruptions

        override fun isPlayingOrInEchoTail(nowElapsedMs: Long): Boolean =
            delegate.isPlayingOrInEchoTail(nowElapsedMs)

        override suspend fun play(mp3: ByteArray, limitMs: Int, beforeStart: () -> Unit): Int {
            if (!MuseToolPermissionsStore.isEnabled(appContext, TOOL_ID)) {
                Log.w(TAG, "[ToolGate] blocked sound.play because tool is disabled")
                throw CommandFailure(
                    "permission_denied",
                    "用户已在 Nexus 工具隐私授权中心关闭「播放官方音效」（sound.play），本机已拒绝执行。",
                )
            }
            // 与聊天气泡原声播放互斥，避免两路媒体同时出声。
            runCatching { ChatVoicePlayer.stop() }
            val durationMs = delegate.play(mp3, limitMs, beforeStart)
            val secLabel = String.format("%.1f", (durationMs.coerceAtMost(limitMs)) / 1000f)
            DynamicIslandController.showAlert(
                title = "正在播放官方音效",
                message = "时长约 ${secLabel} 秒",
                kind = IslandAlertKind.REMINDER,
                accentHex = 0xFF38BDF8L,
                sourceLabel = "官方音效",
                durationMs = 3_000L,
            )
            RingChatAndFeedStore.recordFeed(
                category = FeedCategory.SKILL,
                title = "已播放官方音效",
                detail = "MP3 音频 · ${mp3.size / 1024} KB · 约 ${secLabel} 秒",
                accentHex = 0xFF38BDF8L,
            )
            return durationMs
        }
    }
}
