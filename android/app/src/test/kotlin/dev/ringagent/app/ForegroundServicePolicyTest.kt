// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundServicePolicyTest {

    @Test
    fun android9ReturnsZeroFlags() {
        val flags = ForegroundServicePolicy.resolveServiceTypeFlags(
            sdkInt = 28,
            includeMicrophone = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(ForegroundServicePolicy.TYPE_NONE, flags)
    }

    @Test
    fun android10To13UsesDataSyncAndConditionallyAddsMicrophone() {
        // Android 10 (API 29) 不叠加 microphone 标志
        val api29 = ForegroundServicePolicy.resolveServiceTypeFlags(
            sdkInt = 29,
            includeMicrophone = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(ForegroundServicePolicy.TYPE_DATA_SYNC, api29)

        // Android 11–13 (API 30..33) 仅在需要麦克风且已授权时叠加 microphone
        val api33WithMic = ForegroundServicePolicy.resolveServiceTypeFlags(
            sdkInt = 33,
            includeMicrophone = true,
            hasRecordAudioPermission = true,
        )
        assertEquals(
            ForegroundServicePolicy.TYPE_DATA_SYNC or ForegroundServicePolicy.TYPE_MICROPHONE,
            api33WithMic,
        )

        val api33NoPerm = ForegroundServicePolicy.resolveServiceTypeFlags(
            sdkInt = 33,
            includeMicrophone = true,
            hasRecordAudioPermission = false,
        )
        assertEquals(ForegroundServicePolicy.TYPE_DATA_SYNC, api33NoPerm)
    }

    @Test
    fun android14To16MigratesAwayFromDataSyncToSpecialUse() {
        for (sdk in listOf(34, 35, 36)) {
            val idleFlags = ForegroundServicePolicy.resolveServiceTypeFlags(
                sdkInt = sdk,
                includeMicrophone = false,
                hasRecordAudioPermission = true,
            )
            assertEquals("API $sdk 待机应仅使用 specialUse 避开 6 小时 dataSync 配额", ForegroundServicePolicy.TYPE_SPECIAL_USE, idleFlags)
            assertTrue("API $sdk 不得再携带 dataSync", (idleFlags and ForegroundServicePolicy.TYPE_DATA_SYNC) == 0)

            val callFlags = ForegroundServicePolicy.resolveServiceTypeFlags(
                sdkInt = sdk,
                includeMicrophone = true,
                hasRecordAudioPermission = true,
            )
            assertEquals(
                ForegroundServicePolicy.TYPE_SPECIAL_USE or ForegroundServicePolicy.TYPE_MICROPHONE,
                callFlags,
            )

            // 缺少录音权限时绝不叠加 microphone，避免 Android 14+ 抛 SecurityException
            val missingMicFlags = ForegroundServicePolicy.resolveServiceTypeFlags(
                sdkInt = sdk,
                includeMicrophone = true,
                hasRecordAudioPermission = false,
            )
            assertEquals(ForegroundServicePolicy.TYPE_SPECIAL_USE, missingMicFlags)
        }
    }

    @Test
    fun fallbackNonMicFlagsPreserveBaseTypePerSdk() {
        assertEquals(ForegroundServicePolicy.TYPE_NONE, ForegroundServicePolicy.resolveFallbackNonMicFlags(28))
        assertEquals(ForegroundServicePolicy.TYPE_DATA_SYNC, ForegroundServicePolicy.resolveFallbackNonMicFlags(33))
        assertEquals(ForegroundServicePolicy.TYPE_SPECIAL_USE, ForegroundServicePolicy.resolveFallbackNonMicFlags(35))
    }
}
