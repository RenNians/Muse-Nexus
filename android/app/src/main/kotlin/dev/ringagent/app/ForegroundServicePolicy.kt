// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app

/**
 * Android 9–16 前台服务类型（Foreground Service Type）纯领域策略（零 Android Framework 依赖）。
 *
 * 设计要点：
 * 1. Android 15/16（API 35+）对 `dataSync` 前台服务强制限制每 24 小时最多运行 6 小时，超时未自停会直接崩溃；
 *    因此 Android 14+（API 34+）统一改用 `specialUse` 承担长连接伴侣与灵动岛常驻宿主，彻底规避 6 小时配额强杀；
 * 2. 仅当确实处于通话或离线语音唤醒监听，且运行时已授予 `RECORD_AUDIO` 权限时，才叠加 `microphone` 类型，
 *    避免 Android 14+ 未授权麦克风时启动前台服务抛出 `SecurityException`；
 * 3. Android 10–13（API 29–33）继续兼容 `dataSync`（无 6 小时限制），Android 9（API 28）返回 0。
 */
object ForegroundServicePolicy {

    const val API_ANDROID_10 = 29
    const val API_ANDROID_11 = 30
    const val API_ANDROID_14 = 34

    // 与 android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_* 常量值一一对应，便于纯 JVM 单测校验。
    const val TYPE_NONE = 0
    const val TYPE_DATA_SYNC = 1 shl 0
    const val TYPE_MICROPHONE = 1 shl 7
    const val TYPE_SPECIAL_USE = 1 shl 30

    /**
     * 按系统版本与麦克风运行时授权状态解析应传给 `ServiceCompat.startForeground` 的类型标志位。
     */
    fun resolveServiceTypeFlags(
        sdkInt: Int,
        includeMicrophone: Boolean,
        hasRecordAudioPermission: Boolean,
        dataSyncFlag: Int = TYPE_DATA_SYNC,
        microphoneFlag: Int = TYPE_MICROPHONE,
        specialUseFlag: Int = TYPE_SPECIAL_USE,
    ): Int {
        if (sdkInt < API_ANDROID_10) return TYPE_NONE
        var flags = if (sdkInt >= API_ANDROID_14) {
            specialUseFlag
        } else {
            dataSyncFlag
        }
        if (includeMicrophone && hasRecordAudioPermission && sdkInt >= API_ANDROID_11) {
            flags = flags or microphoneFlag
        }
        return flags
    }

    /**
     * 当叠加麦克风类型因厂商 ROM 瞬时策略被拒时的安全降级标志（去掉 microphone，保留基础常驻类型）。
     */
    fun resolveFallbackNonMicFlags(
        sdkInt: Int,
        dataSyncFlag: Int = TYPE_DATA_SYNC,
        specialUseFlag: Int = TYPE_SPECIAL_USE,
    ): Int {
        if (sdkInt < API_ANDROID_10) return TYPE_NONE
        return if (sdkInt >= API_ANDROID_14) specialUseFlag else dataSyncFlag
    }
}
