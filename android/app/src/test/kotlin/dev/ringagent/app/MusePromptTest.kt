package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusePromptTest {
    @Test
    fun blankProfileNeverGeneratesEmptyTemplate() {
        assertEquals("", MuseExperienceStore.buildPrompt(MuseLifeProfile()))
        assertEquals(
            "",
            MuseExperienceStore.buildPrompt(MuseLifeProfile(), setOf("battery", "network")),
        )
    }

    @Test
    fun promptOnlyIncludesFilledFieldsAndKeepsUserWording() {
        val prompt = MuseExperienceStore.buildPrompt(
            MuseLifeProfile(
                desiredWake = "7:10",
                missedWake = "隔五分钟再叫我一次",
                waterHabit = "下午提醒喝水",
            ),
        )
        assertTrue(prompt.contains("我希望在 7:10 左右起床"))
        assertTrue(prompt.contains("隔五分钟再叫我一次"))
        assertTrue(prompt.contains("下午提醒喝水"))
        assertFalse(prompt.contains("早餐时间"))
        assertFalse(prompt.contains("久坐情况"))
        assertFalse(prompt.contains("午休或白天休息"))
    }

    @Test
    fun retryIsOnlyPlaybookAdviceNotAnAppPromise() {
        val prompt = MuseExperienceStore.buildPrompt(
            MuseLifeProfile(desiredWake = "07:00", missedWake = "没接就再打一次"),
        )
        assertTrue(prompt.contains("alarm_wakeup"))
        assertTrue(prompt.contains("是否再次呼叫由你根据我写的情况自行判断"))
        assertTrue(prompt.contains("不是 App 的自动重拨功能"))
    }

    @Test
    fun statusAuthorizationIsDescribedExactlyAndEmptyMeansNoPermission() {
        val profile = MuseLifeProfile(extra = "周末起晚一点")
        val none = MuseExperienceStore.buildPrompt(profile)
        assertTrue(none.contains("目前没有授权任何字段，不要猜测数值"))
        val some = MuseExperienceStore.buildPrompt(profile, setOf("battery", "charging"))
        assertTrue(some.contains("它只会返回我授权的字段：battery、charging"))
        assertFalse(some.contains("目前没有授权任何字段"))
    }

    @Test
    fun generatedPromptNamesEveryRealToolSoMuseDoesNotHaveToGuess() {
        val prompt = MuseExperienceStore.buildPrompt(MuseLifeProfile(extra = "周末起晚一点"))
        MuseToolCatalog.tools.forEach { tool ->
            assertTrue("提示词缺少 ${tool.id}", prompt.contains(tool.id))
        }
        assertTrue(prompt.contains("不需要写代码或脚本"))
        assertTrue(prompt.contains("alarm_wakeup"))
        assertTrue(prompt.contains("系统闹钟"))
        assertTrue(prompt.contains("不等于发到别的聊天软件"))
        assertFalse(prompt.contains("其他可用工具与边界以灵响的真实工具清单为准"))
    }

    @Test
    fun promptFiltersOutDisabledToolsAndAdaptsWakeupAdvice() {
        val prompt = MuseExperienceStore.buildPrompt(
            p = MuseLifeProfile(desiredWake = "07:00", missedWake = "没接就再打一次"),
            authorizedStatusFields = setOf("battery_percent"),
            enabledToolIds = MuseToolPermissionPolicy.defaultEnabledToolIds,
        )
        assertTrue(prompt.contains("nexus.alert"))
        assertTrue(prompt.contains("nexus.ring"))
        assertTrue(prompt.contains("nexus.send_voice"))
        assertTrue(prompt.contains("nexus.send_file"))
        assertFalse(prompt.contains("nexus.status"))
        assertFalse(prompt.contains("nexus.set_alarm"))
        assertFalse(prompt.contains("nexus.open_app"))
        assertFalse(prompt.contains("nexus.set_clipboard"))
        assertTrue(prompt.contains("未列出的 nexus.* 工具当前处于关闭状态"))
        assertTrue(prompt.contains("nexus.ring 的 alarm_wakeup 模式"))
        assertFalse(prompt.contains("系统闹钟与 nexus.ring"))
    }

    @Test
    fun promptHandlesAllToolsDisabledGracefully() {
        val prompt = MuseExperienceStore.buildPrompt(
            p = MuseLifeProfile(desiredWake = "07:00", extra = "平时安静一些"),
            authorizedStatusFields = emptySet(),
            enabledToolIds = emptySet(),
        )
        assertTrue(prompt.contains("关闭了全部 nexus.* 手机端工具"))
        assertTrue(prompt.contains("工具隐私授权"))
        MuseToolCatalog.tools.forEach { tool ->
            assertFalse("全关时提示词不应出现 ${tool.id}", prompt.contains(tool.id))
        }
    }
}
