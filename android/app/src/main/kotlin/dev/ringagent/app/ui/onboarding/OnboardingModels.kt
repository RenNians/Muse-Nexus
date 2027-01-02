// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.ui.onboarding

/**
 * 阶段七重构后的 5 步首次初始化引导模型（纯 Kotlin，可直接在 JVM 单测验证）。
 *
 * 动线设计原则：
 * 1. 去私人化、面向普通首次安装用户；
 * 2. 进门绝不弹窗轰炸权限，按使用动线逐步按需授权；
 * 3. 每步均可跳过或回退，支持随时在设置页重播引导。
 */
enum class OnboardingStep(
    val stepTitle: String,
    val shortLabel: String,
) {
    WELCOME_THEME("欢迎使用 Nexus", "风格"),
    CONNECT_MUSE("连接云端 Muse", "配对"),
    PERMISSIONS("权限与后台保活", "权限"),
    VOICE_AND_WAKE("语音唤醒与声纹锁", "语音"),
    PRIVACY_AND_READY("隐私边界与上手", "准备"),
}

/**
 * 引导第 3 步权限就绪度汇总快照，用于向用户清晰区分“基础建议”与“可选增强”，
 * 并在 Android 13+（API 33+）上自动高亮侧载「受限设置」破局指引。
 */
data class OnboardingPermissionSummary(
    val essentialGranted: Int,
    val essentialTotal: Int,
    val optionalGranted: Int,
    val optionalTotal: Int,
    val needsRestrictedSettingsGuide: Boolean,
    val needsBluetoothRuntimePermission: Boolean,
    val needsNotificationRuntimePermission: Boolean,
) {
    val allEssentialReady: Boolean
        get() = essentialGranted >= essentialTotal
}

/** 桌面伴侣小组件手动添加步骤项（不调用厂商差异极大的固定桌面 API）。 */
data class ManualWidgetGuideStep(
    val index: Int,
    val title: String,
    val detail: String,
)

object OnboardingContentCatalog {

    /**
     * 离线中文唤醒词快捷预设（全部为常见 3–6 字纯汉字短语，经内置拼音音素表校验可用）。
     */
    val presetWakePhrases: List<String> = listOf(
        "你好奈克瑟斯",
        "小管家在吗",
        "嘿小助手",
        "你好缪斯",
    )

    /** 面向全品牌 Android 桌面的通用手动添加小组件三步指引。 */
    val manualWidgetSteps: List<ManualWidgetGuideStep> = listOf(
        ManualWidgetGuideStep(
            index = 1,
            title = "回到手机桌面进入编辑态",
            detail = "长按桌面空白处，或双指在桌面向内捏合。",
        ),
        ManualWidgetGuideStep(
            index = 2,
            title = "打开「添加小组件 / 卡片」列表",
            detail = "在底部或顶部的卡片库中搜索或下拉找到「Nexus」。",
        ),
        ManualWidgetGuideStep(
            index = 3,
            title = "按桌面空间挑选卡片尺寸",
            detail = "宽屏推荐「伴侣卡片 (4×2)」（对话/语音/视频三键）；紧凑桌面可选「迷你卡片 (2×2)」。",
        ),
    )

    /** 计算当前设备权限与系统版本对应的引导状态汇总。 */
    fun summarizePermissions(
        sdkInt: Int,
        hasRecordAudio: Boolean,
        hasBluetooth: Boolean,
        hasPostNotifications: Boolean,
        hasBatteryOptimizationIgnored: Boolean,
        hasOverlay: Boolean,
        hasAccessibilityIsland: Boolean,
        hasFullScreenIntent: Boolean,
        hasNotificationListener: Boolean,
    ): OnboardingPermissionSummary {
        val needsBt = sdkInt >= 31
        val needsNotif = sdkInt >= 33
        val essentialList = buildList {
            add(hasRecordAudio)
            if (needsBt) add(hasBluetooth)
            if (needsNotif) add(hasPostNotifications)
            add(hasBatteryOptimizationIgnored)
        }
        val optionalList = listOf(
            hasOverlay,
            hasAccessibilityIsland,
            hasFullScreenIntent,
            hasNotificationListener,
        )
        return OnboardingPermissionSummary(
            essentialGranted = essentialList.count { it },
            essentialTotal = essentialList.size,
            optionalGranted = optionalList.count { it },
            optionalTotal = optionalList.size,
            needsRestrictedSettingsGuide = sdkInt >= 33 && (!hasAccessibilityIsland || !hasNotificationListener),
            needsBluetoothRuntimePermission = needsBt,
            needsNotificationRuntimePermission = needsNotif,
        )
    }
}
