// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.widget.RemoteViews
import dev.ringagent.app.AppearanceStore
import dev.ringagent.app.MainActivity
import dev.ringagent.app.MuseAvatarPolicy
import dev.ringagent.app.MuseAvatarRepository
import dev.ringagent.app.MuseGadgetController
import dev.ringagent.app.MuseVideoCallActivity
import dev.ringagent.app.NexusForegroundService
import dev.ringagent.app.R
import dev.ringagent.app.ui.MuseAvatarBitmapCache

/**
 * Nexus 4×2 宽卡与 2×2 迷你方卡共享的 RemoteViews 渲染器。
 *
 * 视觉与兼容保证：
 * - 自动跟随系统深浅色加载对应的液态毛玻璃配色与浅/深底官方静态立绘；
 * - 复用自适应肖像构图算法输出抗锯齿正圆特写位图，彻底告别缩成一团的小全身人；
 * - 统一绑定点击 PendingIntent（兼容 Android 9–16 桌面后台启动策略）。
 */
internal object NexusWidgetRenderer {

    private data class WidgetSnapshot(
        val displayName: String,
        val subtitle: String,
        val shortStatus: String,
        val dotDrawableRes: Int,
        val pillColor: Int,
        val avatarBitmap: Bitmap?,
    )

    fun buildCompanion4x2(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_nexus_companion)
        val snap = captureSnapshot(context, avatarSizePx = 180)

        views.setTextViewText(R.id.widget_title, snap.displayName)
        views.setTextViewText(R.id.widget_subtitle, snap.subtitle)
        views.setTextViewText(R.id.widget_status_pill, snap.shortStatus)
        views.setTextColor(R.id.widget_status_pill, snap.pillColor)
        views.setImageViewResource(R.id.widget_status_dot, snap.dotDrawableRes)

        if (snap.avatarBitmap != null) {
            views.setImageViewBitmap(R.id.widget_avatar, snap.avatarBitmap)
        } else {
            views.setImageViewResource(R.id.widget_avatar, R.mipmap.ic_launcher)
        }

        val chatPi = openChatPendingIntent(context, requestCode = 401)
        val voicePi = startVoicePendingIntent(context, requestCode = 402)
        val videoPi = startVideoPendingIntent(context, requestCode = 403)

        views.setOnClickPendingIntent(R.id.widget_header, chatPi)
        views.setOnClickPendingIntent(R.id.widget_btn_chat, chatPi)
        views.setOnClickPendingIntent(R.id.widget_btn_voice, voicePi)
        views.setOnClickPendingIntent(R.id.widget_btn_video, videoPi)
        return views
    }

    fun buildCompact2x2(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_nexus_compact)
        val snap = captureSnapshot(context, avatarSizePx = 192)

        views.setTextViewText(R.id.widget_compact_title, snap.displayName)
        views.setTextViewText(R.id.widget_compact_status, snap.shortStatus)
        views.setTextColor(R.id.widget_compact_status, snap.pillColor)
        views.setImageViewResource(R.id.widget_compact_dot, snap.dotDrawableRes)

        if (snap.avatarBitmap != null) {
            views.setImageViewBitmap(R.id.widget_compact_avatar, snap.avatarBitmap)
        } else {
            views.setImageViewResource(R.id.widget_compact_avatar, R.mipmap.ic_launcher)
        }

        val chatPi = openChatPendingIntent(context, requestCode = 411)
        val videoPi = startVideoPendingIntent(context, requestCode = 413)

        views.setOnClickPendingIntent(R.id.widget_compact_header, chatPi)
        views.setOnClickPendingIntent(R.id.widget_compact_btn_chat, chatPi)
        views.setOnClickPendingIntent(R.id.widget_compact_btn_video, videoPi)
        return views
    }

    private fun captureSnapshot(context: Context, avatarSizePx: Int): WidgetSnapshot {
        val controller = runCatching { MuseGadgetController.getInstance(context) }.getOrNull()
        val museUi = controller?.uiState?.value
        val turnState = controller?.cloudTurnState?.value
        val avatarState = MuseAvatarRepository.state.value
        val isSystemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val displayName = museUi?.museName?.ifBlank { "Muse" } ?: "Muse"
        val online = museUi?.connectedVmId != null
        val paired = museUi?.isPaired == true
        val inCall = museUi?.isVoiceCallActive == true || NexusForegroundService.museCallActive.value
        val busy = turnState?.active == true

        val subtitle = when {
            inCall -> "通话进行中 · 点此返回"
            busy -> turnState?.label ?: "正在处理中..."
            online -> "在线 · 随时可聊"
            paired -> "已配对 · 正在连接"
            else -> "尚未配对 · 点此配置"
        }
        val shortStatus = when {
            inCall -> "通话中"
            busy -> "处理中"
            online -> "在线"
            paired -> "连接中"
            else -> "未配对"
        }
        val dotRes = when {
            inCall || online -> R.drawable.widget_dot_online
            paired || busy -> R.drawable.widget_dot_connecting
            else -> R.drawable.widget_dot_offline
        }
        val pillColor = when {
            inCall || online -> if (isSystemDark) 0xFF34D399.toInt() else 0xFF059669.toInt()
            paired || busy -> if (isSystemDark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
            else -> if (isSystemDark) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
        }

        val stillPath = avatarState.bestStillPath(preferDark = isSystemDark)
        val userZoom = AppearanceStore.state.value.chatAvatarContentZoom
        val effectiveCrop = MuseAvatarPolicy.applyUserZoom(avatarState.portraitCrop, userZoom)
        val avatarBitmap = stillPath?.let { path ->
            decodeCircularPortraitAvatar(
                path = path,
                crop = effectiveCrop,
                sizePx = avatarSizePx,
            )
        }

        return WidgetSnapshot(
            displayName = displayName,
            subtitle = subtitle,
            shortStatus = shortStatus,
            dotDrawableRes = dotRes,
            pillColor = pillColor,
            avatarBitmap = avatarBitmap,
        )
    }

    private fun openChatPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun startVoicePendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, NexusForegroundService::class.java).apply {
            action = NexusForegroundService.ACTION_START_MUSE_DIRECT_CALL
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }

    private fun startVideoPendingIntent(context: Context, requestCode: Int): PendingIntent {
        val intent = Intent(context, MuseVideoCallActivity::class.java).apply {
            putExtra(MuseVideoCallActivity.EXTRA_START_IF_IDLE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun decodeCircularPortraitAvatar(
        path: String,
        crop: dev.ringagent.app.NormalizedPortraitCrop?,
        sizePx: Int,
    ): Bitmap? = runCatching {
        val cropped = MuseAvatarBitmapCache.decodeAvatarBitmap(
            path = path,
            crop = crop,
            cropToPortrait = true,
            targetPx = sizePx,
        ) ?: return null
        try {
            val side = minOf(cropped.width, cropped.height)
            val xOff = (cropped.width - side) / 2
            val yOff = (cropped.height - side) / 2
            val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val rectF = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
            canvas.drawOval(rectF, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(cropped, Rect(xOff, yOff, xOff + side, yOff + side), rectF, paint)
            output
        } finally {
            cropped.recycle()
        }
    }.getOrNull()
}
