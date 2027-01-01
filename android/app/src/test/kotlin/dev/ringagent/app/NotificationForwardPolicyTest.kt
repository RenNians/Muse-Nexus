package dev.ringagent.app

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationForwardPolicyTest {
    private fun fp(
        key: String = "0|com.tencent.mm|1|null|10001",
        postTime: Long = 1_700_000_000_000L,
        body: String = "好的",
    ) = NotificationForwardPolicy.eventFingerprint(
        packageName = "com.tencent.mm",
        notificationKey = key,
        postTime = postTime,
        channelId = "message",
        sender = "朋友",
        body = body,
    )

    @Test
    fun sameSystemNotificationCallbackHasSameFingerprint() {
        assertEquals(fp(), fp())
    }

    @Test
    fun repeatedIdenticalTextInANewNotificationIsNotDeduplicated() {
        // 同一个会话连续发两次“好的”：key 相同，但新通知的 postTime 不同。
        assertNotEquals(fp(postTime = 1_700_000_000_000L), fp(postTime = 1_700_000_002_000L))
    }

    @Test
    fun differentNotificationKeysAreDistinctEvents() {
        assertNotEquals(fp(key = "0|com.tencent.mm|1|null|10001"), fp(key = "0|com.tencent.mm|2|null|10002"))
    }

    @Test
    fun updatedBodyOnSameNotificationKeyIsDistinct() {
        assertNotEquals(fp(body = "好的"), fp(body = "到了"))
    }
}
