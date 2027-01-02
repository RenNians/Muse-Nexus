// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MuseToolPermissionPolicyTest {

    @Test
    fun specsMatchCatalogOneToOneAndHaveCompleteNeutralCopy() {
        val catalogIds = MuseToolCatalog.tools.map { it.id }.toSet()
        val specIds = MuseToolPermissionPolicy.specs.map { it.toolId }
        assertEquals(catalogIds.size, specIds.size)
        assertEquals(catalogIds, specIds.toSet())
        MuseToolPermissionPolicy.specs.forEach { spec ->
            assertTrue("${spec.toolId} 缺少风险标签", spec.riskBadge.isNotBlank())
            assertTrue("${spec.toolId} 缺少隐私说明", spec.privacyImpact.isNotBlank())
            assertTrue("${spec.toolId} 缺少边界说明", spec.boundaryNote.isNotBlank())
            assertTrue("${spec.toolId} 缺少英文设备引导摘要", spec.guideSummary.isNotBlank())
            assertFalse("${spec.toolId} 引导摘要不能包含换行", spec.guideSummary.contains('\n'))
        }
    }

    @Test
    fun defaultEnabledPolicyIsFiveCoreOnAndTwelveSensitiveOff() {
        val expectedEnabled = setOf(
            "nexus.alert",
            "nexus.send_voice",
            "nexus.send_file",
            "nexus.ring",
            "sound.play",
        )
        val expectedDisabled = setOf(
            "nexus.status",
            "nexus.vibrate",
            "nexus.set_alarm",
            "nexus.set_timer",
            "nexus.create_event",
            "nexus.flashlight",
            "nexus.media_control",
            "nexus.set_volume",
            "nexus.open_app",
            "nexus.open_url",
            "nexus.navigate",
            "nexus.set_clipboard",
        )
        val expectedExperimental = setOf(
            "nexus.ui_inspect",
            "nexus.ui_tap",
            "nexus.ui_swipe",
            "nexus.ui_input",
            "nexus.ui_key",
            "nexus.ui_sequence",
            "nexus.ui_screenshot",
        )
        assertEquals(expectedEnabled, MuseToolPermissionPolicy.defaultEnabledToolIds)
        expectedEnabled.forEach { id ->
            assertTrue("默认应开启 $id", MuseToolPermissionPolicy.isEnabled(id, MuseToolPermissionPolicy.defaultEnabledToolIds))
            assertEquals(MuseToolRiskTier.CORE_EXPERIENCE, MuseToolPermissionPolicy.specOf(id)?.tier)
        }
        expectedDisabled.forEach { id ->
            assertFalse("默认应关闭 $id", MuseToolPermissionPolicy.isEnabled(id, MuseToolPermissionPolicy.defaultEnabledToolIds))
            assertEquals(MuseToolRiskTier.PRIVACY_AND_CONTROL, MuseToolPermissionPolicy.specOf(id)?.tier)
        }
        expectedExperimental.forEach { id ->
            assertFalse("实验性操控工具默认应关闭 $id", MuseToolPermissionPolicy.isEnabled(id, MuseToolPermissionPolicy.defaultEnabledToolIds))
            assertEquals(MuseToolRiskTier.EXPERIMENTAL_CONTROL, MuseToolPermissionPolicy.specOf(id)?.tier)
        }
    }

    @Test
    fun experimentalMasterAndScreenshotSwitchesGateEffectiveTools() {
        val allOn = MuseToolPermissionPolicy.allToolIds
        val masterOff = MuseToolPermissionPolicy.effectiveEnabledTools(
            enabledToolIds = allOn,
            phoneControlMasterEnabled = false,
            phoneControlScreenshotEnabled = true,
        )
        assertFalse(masterOff.contains("nexus.ui_inspect"))
        assertFalse(masterOff.contains("nexus.ui_screenshot"))
        assertTrue(masterOff.contains("nexus.alert"))

        val masterOnShotOff = MuseToolPermissionPolicy.effectiveEnabledTools(
            enabledToolIds = allOn,
            phoneControlMasterEnabled = true,
            phoneControlScreenshotEnabled = false,
        )
        assertTrue(masterOnShotOff.contains("nexus.ui_inspect"))
        assertTrue(masterOnShotOff.contains("nexus.ui_tap"))
        assertFalse(masterOnShotOff.contains("nexus.ui_screenshot"))

        val allAllowed = MuseToolPermissionPolicy.effectiveEnabledTools(
            enabledToolIds = allOn,
            phoneControlMasterEnabled = true,
            phoneControlScreenshotEnabled = true,
        )
        assertTrue(allAllowed.contains("nexus.ui_screenshot"))
    }

    @Test
    fun normalizeDropsUnknownAndDuplicateToolIds() {
        val normalized = MuseToolPermissionPolicy.normalize(
            listOf("nexus.alert", "nexus.unknown", "", "nexus.alert", "nexus.ring"),
        )
        assertEquals(setOf("nexus.alert", "nexus.ring"), normalized)
    }

    @Test
    fun filterEnabledCatalogPreservesCatalogOrderAndExcludesDisabled() {
        val subset = setOf("nexus.send_file", "nexus.alert", "nexus.fake")
        val filtered = MuseToolPermissionPolicy.filterEnabledCatalog(subset)
        assertEquals(listOf("nexus.alert", "nexus.send_file"), filtered.map { it.id })
    }

    @Test
    fun buildDeviceGuideOnlyMentionsAuthorizedToolsAndHandlesEmptySet() {
        val defaultGuide = MuseToolPermissionPolicy.buildDeviceGuide(MuseToolPermissionPolicy.defaultEnabledToolIds)
        assertTrue(defaultGuide.contains("Authorized skills (5/24)"))
        assertTrue(defaultGuide.contains("nexus.alert"))
        assertTrue(defaultGuide.contains("nexus.ring"))
        assertTrue(defaultGuide.contains("nexus.send_voice"))
        assertTrue(defaultGuide.contains("nexus.send_file"))
        assertTrue(defaultGuide.contains("sound.play"))
        assertFalse(defaultGuide.contains("nexus.status"))
        assertFalse(defaultGuide.contains("nexus.set_alarm"))
        assertFalse(defaultGuide.contains("nexus.open_app"))
        assertFalse(defaultGuide.contains("nexus.set_clipboard"))
        assertFalse(defaultGuide.contains("nexus.open_url"))
        assertFalse(defaultGuide.contains("nexus.navigate"))

        val emptyGuide = MuseToolPermissionPolicy.buildDeviceGuide(emptySet())
        assertTrue(emptyGuide.contains("no nexus.* phone tools are authorized"))
        MuseToolCatalog.tools.forEach { tool ->
            assertFalse("全关时 guide 不应出现 ${tool.id}", emptyGuide.contains(tool.id))
        }
    }

    @Test
    fun buildDisabledPayloadReturnsStructuredPermissionDeniedResponse() {
        val payload = MuseToolPermissionPolicy.buildDisabledPayload("nexus.open_app")
        assertEquals("permission_denied", payload.getString("status"))
        assertEquals("tool_disabled", payload.getString("error"))
        assertEquals("nexus.open_app", payload.getString("tool"))
        val msg = payload.getString("message")
        assertTrue(msg.contains("打开应用"))
        assertTrue(msg.contains("工具隐私授权"))
        assertTrue(msg.contains("不要假装已执行"))
    }

    @Test
    fun capabilityFingerprintIgnoresStatusFieldsWhenStatusToolDisabled() {
        val baseTools = MuseToolPermissionPolicy.defaultEnabledToolIds
        val fpNoFields = MuseToolPermissionPolicy.buildCapabilityFingerprint(baseTools, emptySet())
        val fpWithFields = MuseToolPermissionPolicy.buildCapabilityFingerprint(
            baseTools,
            setOf(DeviceStatusField.BATTERY, DeviceStatusField.NETWORK),
        )
        assertEquals(fpNoFields, fpWithFields)
    }

    @Test
    fun capabilityFingerprintTracksStatusFieldsWhenStatusToolEnabledRegardlessOfOrder() {
        val toolsWithStatus = MuseToolPermissionPolicy.defaultEnabledToolIds + "nexus.status"
        val fpA = MuseToolPermissionPolicy.buildCapabilityFingerprint(
            toolsWithStatus,
            setOf(DeviceStatusField.BATTERY, DeviceStatusField.NETWORK),
        )
        val fpB = MuseToolPermissionPolicy.buildCapabilityFingerprint(
            toolsWithStatus.reversed().toSet(),
            setOf(DeviceStatusField.NETWORK, DeviceStatusField.BATTERY),
        )
        val fpDifferent = MuseToolPermissionPolicy.buildCapabilityFingerprint(
            toolsWithStatus,
            setOf(DeviceStatusField.BATTERY),
        )
        assertEquals(fpA, fpB)
        assertNotEquals(fpA, fpDifferent)
    }

    @Test
    fun decideCapabilitySyncCoversAllStateMachineBranches() {
        // 未配对（即便强刷）或指纹无变化且未强刷 -> 不动作
        assertEquals(
            MuseToolSyncDecision.NO_ACTION,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = false,
                hasRunningLink = true,
                fingerprintChanged = true,
                immediate = true,
                forceResync = true,
            ),
        )
        assertEquals(
            MuseToolSyncDecision.NO_ACTION,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = true,
                fingerprintChanged = false,
                immediate = false,
                forceResync = false,
            ),
        )
        // 手动点击「立即同步」即使指纹未变或通道离线，也必须立即触发重建同步
        assertEquals(
            MuseToolSyncDecision.IMMEDIATE_RECONNECT,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = true,
                fingerprintChanged = false,
                immediate = false,
                forceResync = true,
            ),
        )
        assertEquals(
            MuseToolSyncDecision.IMMEDIATE_RECONNECT,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = false,
                fingerprintChanged = false,
                immediate = false,
                forceResync = true,
            ),
        )
        // 已配对但无活动通道且非手动强刷 -> 仅本机保存，等下次连线
        assertEquals(
            MuseToolSyncDecision.OFFLINE_STORED_ONLY,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = false,
                fingerprintChanged = true,
                immediate = false,
                forceResync = false,
            ),
        )
        // 正常在线（无论是否处于独立会话的实时语音通话）-> 常规切换走防抖，离开页走立即重建
        assertEquals(
            MuseToolSyncDecision.SCHEDULE_DEBOUNCED_RECONNECT,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = true,
                fingerprintChanged = true,
                immediate = false,
                forceResync = false,
            ),
        )
        assertEquals(
            MuseToolSyncDecision.IMMEDIATE_RECONNECT,
            MuseToolPermissionPolicy.decideCapabilitySync(
                isPaired = true,
                hasRunningLink = true,
                fingerprintChanged = true,
                immediate = true,
                forceResync = false,
            ),
        )
    }

    @Test
    fun promptCheatSheetFiltersToEnabledToolsAndHandlesEmptySet() {
        val partial = MuseToolCatalog.promptCheatSheet(setOf("nexus.alert", "nexus.send_file"))
        assertTrue(partial.contains("nexus.alert"))
        assertTrue(partial.contains("nexus.send_file"))
        assertFalse(partial.contains("nexus.open_app"))
        assertFalse(partial.contains("nexus.set_clipboard"))

        val empty = MuseToolCatalog.promptCheatSheet(emptySet())
        assertTrue(empty.contains("当前未开启任何 nexus.* 手机端工具"))
        assertFalse(empty.contains("nexus.ring"))
    }
}
