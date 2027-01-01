package dev.ringagent.app

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationChannelCatalogTest {
    @Test
    fun systemChannelsSortByImportanceThenName() {
        val merged = NotificationChannelCatalog.merge(
            listOf(
                NotificationChannelInfo("low", "营销通知", importance = NotificationManager.IMPORTANCE_LOW),
                NotificationChannelInfo("high_b", "群消息", importance = NotificationManager.IMPORTANCE_HIGH),
                NotificationChannelInfo("high_a", "私聊消息", importance = NotificationManager.IMPORTANCE_HIGH),
            ),
            emptySet(),
        )
        assertEquals(listOf("high_a", "high_b", "low"), merged.map { it.id })
        assertTrue(merged.none { it.observedOnly })
    }

    @Test
    fun observedChannelsFillInWhenSystemReturnsEmpty() {
        val merged = NotificationChannelCatalog.merge(emptyList(), setOf("chat_dynamic_42", "chat_dynamic_07"))
        assertEquals(listOf("chat_dynamic_07", "chat_dynamic_42"), merged.map { it.id })
        assertTrue(merged.all { it.observedOnly })
        assertTrue(merged.all { it.name.isNotBlank() && !it.description.isNullOrBlank() })
    }

    @Test
    fun observedChannelsDoNotDuplicateSystemChannels() {
        val merged = NotificationChannelCatalog.merge(
            listOf(NotificationChannelInfo("messages", "聊天消息", importance = NotificationManager.IMPORTANCE_DEFAULT)),
            setOf("messages", "service_orders"),
        )
        assertEquals(listOf("messages", "service_orders"), merged.map { it.id })
        assertFalse(merged.first { it.id == "messages" }.observedOnly)
        assertTrue(merged.first { it.id == "service_orders" }.observedOnly)
    }

    @Test
    fun blankAndDuplicateIdsAreIgnored() {
        val merged = NotificationChannelCatalog.merge(
            listOf(
                NotificationChannelInfo("", "空通道"),
                NotificationChannelInfo("messages", "聊天消息", importance = NotificationManager.IMPORTANCE_HIGH),
                NotificationChannelInfo("messages", "重复的低优先级", importance = NotificationManager.IMPORTANCE_LOW),
            ),
            setOf("", "  ", " messages ", "service_orders", "service_orders"),
        )
        assertEquals(listOf("messages", "service_orders"), merged.map { it.id })
        assertEquals("聊天消息", merged.first().name)
    }

    @Test
    fun importanceLabelsCoverBlockedAndUnknownValues() {
        assertEquals("系统已关闭", NotificationChannelCatalog.importanceLabel(NotificationManager.IMPORTANCE_NONE))
        assertEquals("默认优先级", NotificationChannelCatalog.importanceLabel(NotificationManager.IMPORTANCE_DEFAULT))
        assertEquals("高优先级", NotificationChannelCatalog.importanceLabel(NotificationManager.IMPORTANCE_HIGH))
        assertEquals("优先级未知", NotificationChannelCatalog.importanceLabel(NotificationManager.IMPORTANCE_UNSPECIFIED))
        assertEquals("优先级未知", NotificationChannelCatalog.importanceLabel(99))
    }
}
