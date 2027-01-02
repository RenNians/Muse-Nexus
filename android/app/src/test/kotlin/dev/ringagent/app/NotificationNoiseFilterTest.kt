// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>

package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationNoiseFilterTest {

    @Test
    fun ongoingMediaAndProgressNotificationsAreFilteredAsNoise() {
        assertEquals(
            "系统常驻或后台进行中通知",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(isOngoing = true)),
        )
        assertEquals(
            "媒体播放控制栏",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(category = "transport")),
        )
        assertEquals(
            "媒体播放控制栏",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(hasMediaSession = true)),
        )
        assertEquals(
            "媒体播放控制栏",
            NotificationNoiseFilter.detectNoise(
                NotificationNoiseSignal(template = "android.app.Notification\$MediaStyle"),
            ),
        )
        assertEquals(
            "下载或传输进度通知",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(progressMax = 100)),
        )
        assertEquals(
            "下载或传输进度通知",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(progressIndeterminate = true)),
        )
        assertEquals(
            "应用后台运行或计时通知",
            NotificationNoiseFilter.detectNoise(NotificationNoiseSignal(category = "service")),
        )
        assertNotNull(
            NotificationNoiseFilter.detectNoise(
                NotificationNoiseSignal(channelId = "foreground_keep_alive", body = "应用正在后台运行"),
            ),
        )
    }

    @Test
    fun normalUserNotificationsPassNoiseFilter() {
        assertNull(
            NotificationNoiseFilter.detectNoise(
                NotificationNoiseSignal(
                    category = "msg",
                    channelId = "chat_messages",
                    title = "好友",
                    body = "下班一起吃饭吗",
                ),
            ),
        )
        assertNull(
            NotificationNoiseFilter.detectNoise(
                NotificationNoiseSignal(
                    category = "status",
                    channelId = "order_status",
                    title = "外卖订单",
                    body = "骑手距离您还有 200 米",
                ),
            ),
        )
    }
}
