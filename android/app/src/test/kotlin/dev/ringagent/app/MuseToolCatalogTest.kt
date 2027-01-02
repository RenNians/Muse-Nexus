package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Paths

class MuseToolCatalogTest {
    @Test
    fun catalogMatchesRegisteredCommandsOneToOne() {
        val expectedOrder = listOf(
            "nexus.ring",
            "nexus.send_voice",
            "nexus.status",
            "nexus.alert",
            "nexus.set_alarm",
            "nexus.open_app",
            "nexus.set_clipboard",
            "nexus.send_file",
            "sound.play",
            "nexus.vibrate",
            "nexus.set_timer",
            "nexus.flashlight",
            "nexus.media_control",
            "nexus.set_volume",
            "nexus.create_event",
            "nexus.open_url",
            "nexus.navigate",
            "nexus.ui_inspect",
            "nexus.ui_tap",
            "nexus.ui_swipe",
            "nexus.ui_input",
            "nexus.ui_key",
            "nexus.ui_sequence",
            "nexus.ui_screenshot",
        )
        assertEquals(expectedOrder, MuseToolCatalog.tools.map { it.id })
        assertEquals(expectedOrder.size, MuseToolCatalog.tools.map { it.id }.toSet().size)
    }

    @Test
    fun everyToolHasCompleteNeutralDocumentation() {
        MuseToolCatalog.tools.forEach { tool ->
            assertTrue("${tool.id} 缺少分组", tool.group.isNotBlank())
            assertTrue("${tool.id} 缺少名称", tool.name.isNotBlank())
            assertTrue("${tool.id} 缺少说明", tool.summary.isNotBlank())
            assertTrue("${tool.id} 缺少用途说明", tool.whenToUse.isNotBlank())
            assertTrue("${tool.id} 缺少限制说明", tool.limits.isNotBlank())
            assertTrue("${tool.id} 缺少返回说明", tool.result.isNotBlank())
            assertTrue("${tool.id} 缺少示例", tool.example.isNotBlank())
            assertTrue("${tool.id} 参数说明不完整", tool.parameters.all { it.name.isNotBlank() && it.description.isNotBlank() })
            assertTrue("${tool.id} SDK 描述为空", tool.sdkDescription.isNotBlank())
            assertFalse("${tool.id} SDK 描述不能换行", tool.sdkDescription.contains('\n'))
            assertTrue(
                "${tool.id} SDK 描述超过官方 300 字节上限",
                tool.sdkDescription.toByteArray(Charsets.UTF_8).size <= 300,
            )
            // 自动生成的“我的提示词”末尾仍引用同一份真实工具目录。
            val sheet = MuseToolCatalog.promptCheatSheet()
            assertTrue("提示词速查缺少 ${tool.id}", sheet.contains(tool.id))
        }
    }

    @Test
    fun statusToolParametersMatchPermissionFields() {
        val status = MuseToolCatalog.tools.first { it.id == "nexus.status" }
        // 状态工具本身不接收参数：它总是只返回用户已授权的字段，授权开关在 App 内单独管理。
        assertTrue(status.parameters.isEmpty())
        assertTrue(status.summary.contains("已授权"))
        assertEquals(13, DeviceStatusField.entries.size)
    }

    @Test
    fun openSourceManualMatchesCatalog() {
        val repoRoot = System.getProperty("nexus.repoRoot")
            ?: error("缺少 nexus.repoRoot 测试属性")
        val manual = String(Files.readAllBytes(Paths.get(repoRoot, "docs", "muse-tools.md")), Charsets.UTF_8)
        val plainManual = manual.replace("`", "")
        MuseToolCatalog.tools.forEach { tool ->
            listOf(tool.id, tool.name, tool.summary, tool.whenToUse, tool.result, tool.limits, tool.example)
                .forEach { expected ->
                    assertTrue("工具手册缺少 ${tool.id} 的内容：$expected", plainManual.contains(expected))
                }
            tool.parameters.forEach { parameter ->
                assertTrue("工具手册缺少 ${tool.id} 参数 ${parameter.name}", plainManual.contains(parameter.name))
                assertTrue("工具手册缺少 ${tool.id} 参数说明 ${parameter.description}", plainManual.contains(parameter.description))
            }
        }
    }
}
