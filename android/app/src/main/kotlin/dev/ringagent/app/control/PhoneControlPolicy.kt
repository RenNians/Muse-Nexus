// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

/**
 * 实验性受控手机操控纯领域安全策略引擎（零 Android Framework 依赖，供 JVM 单元测试全覆盖）。
 *
 * 所有底线拦截均在手机端本地硬执行，绝不依赖云端模型提示词自觉遵守：
 * 1. 实验性总开关 + 风险告知勾选前置门禁；
 * 2. 不可绕过的硬黑名单（锁屏、支付/银行/钱包收银台、系统安全设置、Root/Shizuku 管理器、Nexus 自身）；
 * 3. 密码框与验证码字段强制脱敏且禁止点击/输入；
 * 4. 默认空白名单准入（白名单外拒绝读树与操作）；
 * 5. 三档确认策略：默认「仅资金与系统高危确认」，日常聊天发送/点外卖选菜/网页搜索不打断，
 *    但走到资金支付、永久删除或系统提权时强制弹窗确认，且支持随时切至「审慎」或「每步确认」。
 */
object PhoneControlPolicy {

    const val SELF_PACKAGE = "dev.ringagent.app"

    /** 6B 专属原子操控工具 ID 集合。 */
    val controlToolIds: Set<String> = linkedSetOf(
        "nexus.ui_inspect",
        "nexus.ui_tap",
        "nexus.ui_swipe",
        "nexus.ui_input",
        "nexus.ui_key",
        "nexus.ui_sequence",
        "nexus.ui_screenshot",
    )

    const val SCREENSHOT_TOOL_ID = "nexus.ui_screenshot"

    /** 不可豁免的金融、支付、钱包与银行类应用包名（精确或前缀匹配）。 */
    private val hardBlacklistedPackagePrefixes: Set<String> = setOf(
        // 主流支付与钱包
        "com.eg.android.AlipayGphone",
        "com.unionpay",
        "com.paypal.android",
        "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay",
        "com.huawei.wallet",
        "com.finshell.wallet",
        "com.mipay.wallet",
        "com.vivo.wallet",
        // 主流银行与证券客户端
        "com.icbc",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "com.android.bankabc",
        "com.bankcomm.Bankcomm",
        "cmb.pb",
        "com.pingan.paces.ccms",
        "com.spdbccc.app",
        "com.cib.cibmb",
        "com.ecitic.bank.mobile",
        "com.yitong.mbank",
        "com.psbc.mobilebank",
        "com.hexin.plat.android",
        "com.eastmoney.android.berlin",
        "com.tencent.portfolio",
        // 系统安全设置、权限、安装器、锁屏与特权管理器
        "com.android.settings",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.oplus.appdetail",
        "com.miui.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.android.systemui",
        "com.android.keyguard",
        "com.android.vpndialogs",
        // Root / Shizuku 管理器（严禁远程操控提权工具）
        "com.topjohnwu.magisk",
        "me.weishu.kernelsu",
        "me.bmax.apatch",
        "com.rifsxd.ksunext",
        "moe.shizuku.privileged.api",
        // 防递归自控：禁止远程修改 Nexus 自身工具授权、白名单或急停开关
        SELF_PACKAGE,
    )

    /** 金融类通用包名关键词（覆盖地方银行、数字人民币、加密钱包等未穷举包名）。 */
    private val financialPackageKeywords: List<String> = listOf(
        "alipay",
        "unionpay",
        "bank",
        "wallet",
        "ebank",
        "mbank",
        "mobilepay",
        "dcep",
        "ecny",
        "metamask",
        "trustwallet",
        "okinc.okex",
        "binance",
        "coinbase",
    )

    /**
     * 即使所在宿主 App 在白名单内（如微信、美团、淘宝等），只要 Activity 名称命中支付收银台、
     * 红包/转账、实名认证或系统安全弹窗，依然触发不可绕过的硬黑名单拦截。
     */
    private val hardBlacklistedActivityKeywords: List<String> = listOf(
        "wallet",
        "wxpay",
        "payui",
        "cashier",
        "checkoutpay",
        "payment",
        "remittance",
        "luckymoney",
        "hongbao",
        "transfer",
        "biometric",
        "fingerprint",
        "faceauth",
        "verifypwd",
        "paypassword",
        "keyguard",
        "grantpermissions",
        "accessibility",
        "deviceadmin",
        "uninstaller",
        "packageinstaller",
    )

    /** 密码/验证码/安全键盘特征关键词（命中即强制脱敏与禁止点击/输入）。 */
    private val sensitiveFieldKeywords: List<String> = listOf(
        "password",
        "passwd",
        "passcode",
        "pay_pwd",
        "pin_code",
        "otp",
        "verify_code",
        "verification_code",
        "sms_code",
        "cvv",
        "security_code",
        "safe_keyboard",
        "支付密码",
        "登录密码",
        "锁屏密码",
        "交易密码",
        "取款密码",
        "验证码",
        "动态口令",
        "安全键盘",
        "银行卡号",
        "身份证号",
    )

    /** 档位 1（默认「仅资金与系统高危确认」）强制弹确认的高危动作关键词。 */
    private val highRiskActionKeywords: List<String> = listOf(
        "立即支付",
        "确认支付",
        "确认付款",
        "去支付",
        "免密支付",
        "开通免密",
        "指纹支付",
        "刷脸支付",
        "付款",
        "支付",
        "转账",
        "打款",
        "提现",
        "充值",
        "发红包",
        "塞钱进红包",
        "借钱",
        "申请贷款",
        "立即买入",
        "立即卖出",
        "卸载",
        "永久删除",
        "彻底删除",
        "清空数据",
        "清除全部",
        "注销账号",
        "注销账户",
        "恢复出厂",
        "格式化",
        "授予权限",
        "始终允许",
        "允许权限",
        "授予root",
        "pay now",
        "confirm payment",
        "transfer",
        "withdraw",
        "uninstall",
        "delete account",
        "factory reset",
    )

    /** 档位 2（「外发与下单也确认（审慎）」）额外纳入弹窗确认的交互关键词。 */
    private val sensitiveInteractionKeywords: List<String> = listOf(
        "发送",
        "发布",
        "发表",
        "提交订单",
        "确认下单",
        "立即下单",
        "立即购买",
        "去付款",
        "转发",
        "评论",
        "回复",
        "删除",
        "移除",
        "退出登录",
        "send",
        "publish",
        "post",
        "place order",
        "buy now",
        "delete",
    )

    fun isControlTool(toolId: String): Boolean = toolId in controlToolIds

    /** 判断某个应用包名是否属于不可豁免的安全黑名单（白名单 UI 中也用于禁用勾选）。 */
    fun isHardBlacklistedPackage(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return false
        if (hardBlacklistedPackagePrefixes.any { pkg.equals(it, ignoreCase = true) || pkg.startsWith("$it.", ignoreCase = true) }) {
            return true
        }
        val lower = pkg.lowercase()
        return financialPackageKeywords.any { lower.contains(it) }
    }

    /** 判断前台包名或页面类名是否命中不可绕过的硬黑名单。 */
    fun hardBlacklistReason(
        packageName: String,
        activityName: String = "",
        deviceLocked: Boolean = false,
    ): String? {
        if (deviceLocked) {
            return "设备当前处于锁屏或息屏状态，禁止任何远程手机操控。"
        }
        val pkg = packageName.trim()
        if (pkg == SELF_PACKAGE) {
            return "为防止远程篡改安全开关、白名单或急停状态，禁止操控 Nexus 自身界面。"
        }
        if (isHardBlacklistedPackage(pkg)) {
            return "目标应用（$pkg）属于金融支付、系统安全设置或特权管理硬黑名单，禁止读取与操作。"
        }
        val actLower = activityName.trim().lowercase()
        if (actLower.isNotEmpty() && hardBlacklistedActivityKeywords.any { actLower.contains(it) }) {
            return "当前页面（${activityName.substringAfterLast('.')}）命中支付收银台、身份核验或系统安全界面硬黑名单，已自动停手交回给你本人处理。"
        }
        return null
    }

    /** 判断控件节点是否属于密码、验证码或敏感凭证输入区。 */
    fun isSensitiveNodeSignal(
        text: String,
        contentDesc: String,
        resourceId: String,
        className: String,
        isPassword: Boolean,
    ): Boolean {
        if (isPassword) return true
        val combined = "$text $contentDesc $resourceId $className".lowercase()
        return sensitiveFieldKeywords.any { combined.contains(it) }
    }

    /**
     * 统一动作安全裁决入口（双/三引擎共同必经的唯一事实源）。
     */
    fun evaluateAction(
        config: PhoneControlConfig,
        toolId: String,
        actionType: PhoneControlActionType,
        foregroundPackage: String,
        foregroundActivity: String = "",
        deviceLocked: Boolean = false,
        emergencyStopped: Boolean = false,
        stepCount: Int = 0,
        targetLabel: String = "",
        targetNode: UiNodeElement? = null,
        inputTextPreview: String = "",
        submitAfterInput: Boolean = false,
    ): PhoneControlDecision {
        // 1. 实验性总开关与风险告知前置拦截
        if (!config.masterEnabled || !config.riskAccepted) {
            return PhoneControlDecision.Deny(
                errorCode = "experimental_control_disabled",
                message = "实验性受控手机操控总开关未开启或未完成风险确认，本机已拒绝执行。",
            )
        }
        if (toolId == SCREENSHOT_TOOL_ID && !config.screenshotEnabled) {
            return PhoneControlDecision.Deny(
                errorCode = "screenshot_disabled",
                message = "受控截屏子开关（nexus.ui_screenshot）当前处于关闭状态，请在 6B 设置页按需单独开启。",
            )
        }

        // 2. 用户一键急停锁死保护
        if (emergencyStopped) {
            return PhoneControlDecision.Deny(
                errorCode = "USER_EMERGENCY_STOP",
                message = "用户已触发灵动岛紧急停止，当前操控会话已锁死；在用户主动解除前严禁继续调用任何操控工具。",
            )
        }

        // 3. 锁屏、黑名单应用与敏感收银台页面硬拦截（不可绕过）
        hardBlacklistReason(
            packageName = foregroundPackage,
            activityName = foregroundActivity,
            deviceLocked = deviceLocked,
        )?.let { reason ->
            return PhoneControlDecision.Deny(
                errorCode = if (deviceLocked) "device_locked" else "hard_blacklisted_screen",
                message = reason,
                foregroundPackage = foregroundPackage.ifBlank { null },
            )
        }

        // 4. 密码/验证码敏感节点硬拦截
        if (targetNode != null && (targetNode.password || targetNode.sensitiveMasked)) {
            return PhoneControlDecision.Deny(
                errorCode = "sensitive_field_blocked",
                message = "目标控件属于密码、验证码或敏感凭证区域，本机已硬拦截禁止点击或输入。",
                foregroundPackage = foregroundPackage.ifBlank { null },
            )
        }

        // 5. 默认空白名单准入校验
        val pkg = foregroundPackage.trim()
        if (pkg.isEmpty()) {
            return PhoneControlDecision.Deny(
                errorCode = "foreground_unknown",
                message = "未能识别当前前台应用包名，为确保白名单安全已拒绝执行。",
            )
        }
        if (pkg !in config.allowedPackages) {
            return PhoneControlDecision.Deny(
                errorCode = "app_not_whitelisted",
                message = "当前前台应用（$pkg）不在受控手机操控白名单内，已拒绝读取与操作。请先告知用户前往 Nexus「设置 → 实验性手机操控 → 应用白名单」按需勾选放行。",
                foregroundPackage = pkg,
            )
        }

        // 6. 防失控步数上限熔断（仅针对写操作计数；用户显式设为 0 即关闭上限时不拦截）
        if (config.isStepLimitEnabled && actionType.isWriteAction && stepCount >= config.maxStepsPerSession) {
            return PhoneControlDecision.Deny(
                errorCode = "step_limit_reached",
                message = "单次连续操作已达到安全上限（${config.maxStepsPerSession} 步），已自动暂停以防死循环。请向用户汇报进展，用户发送新消息、点击灵动岛「重置」或等待 90 秒后会自动清零继续。",
                foregroundPackage = pkg,
            )
        }

        // 7. 读类动作（inspect / screenshot）通过以上全部安全门禁后直接放行
        if (!actionType.isWriteAction) {
            return PhoneControlDecision.Allow
        }

        // 8. 按三档确认策略判断是否需要在灵动岛弹出确认条
        val summary = buildActionSummary(actionType, targetLabel, inputTextPreview, submitAfterInput)
        val submitSignal = if (actionType == PhoneControlActionType.INPUT && submitAfterInput) " 发送 提交 submit" else ""
        val combinedSignal = "$targetLabel ${targetNode?.text.orEmpty()} ${targetNode?.contentDesc.orEmpty()} ${targetNode?.resourceId.orEmpty()}$submitSignal".lowercase()

        val matchedHighRisk = highRiskActionKeywords.firstOrNull { combinedSignal.contains(it) }
        if (matchedHighRisk != null) {
            return PhoneControlDecision.RequireConfirmation(
                riskLabel = "资金/高危确认",
                reason = "动作命中高危关键词「$matchedHighRisk」，请确认是否允许执行。",
                actionSummary = summary,
            )
        }

        return when (config.confirmMode) {
            PhoneControlConfirmMode.HIGH_RISK_ONLY -> PhoneControlDecision.Allow
            PhoneControlConfirmMode.SENSITIVE_INTERACTION -> {
                val matchedSensitive = sensitiveInteractionKeywords.firstOrNull { combinedSignal.contains(it) }
                if (matchedSensitive != null) {
                    PhoneControlDecision.RequireConfirmation(
                        riskLabel = "审慎操作确认",
                        reason = "当前为审慎模式，动作命中「$matchedSensitive」，请确认是否放行。",
                        actionSummary = summary,
                    )
                } else {
                    PhoneControlDecision.Allow
                }
            }
            PhoneControlConfirmMode.EVERY_STEP -> PhoneControlDecision.RequireConfirmation(
                riskLabel = "严格逐步确认",
                reason = "当前已开启每步确认模式，请确认是否允许执行该步操作。",
                actionSummary = summary,
            )
        }
    }

    /** 根据用户引擎偏好与各引擎实时就绪状态决定本次使用的引擎（纯函数）。 */
    fun resolveEngine(
        mode: PhoneControlEngineMode,
        statuses: List<PhoneControlEngineStatus>,
    ): PhoneControlEngineKind? {
        val ready = statuses.filter { it.available }.map { it.kind }.toSet()
        return when (mode) {
            PhoneControlEngineMode.ACCESSIBILITY_ONLY ->
                PhoneControlEngineKind.ACCESSIBILITY.takeIf { it in ready }
            PhoneControlEngineMode.SHIZUKU_ONLY ->
                PhoneControlEngineKind.SHIZUKU.takeIf { it in ready }
            PhoneControlEngineMode.ROOT_ONLY ->
                PhoneControlEngineKind.ROOT.takeIf { it in ready }
            PhoneControlEngineMode.AUTO -> listOf(
                PhoneControlEngineKind.ACCESSIBILITY,
                PhoneControlEngineKind.SHIZUKU,
                PhoneControlEngineKind.ROOT,
            ).firstOrNull { it in ready }
        }
    }

    /** 将支持像素或 0..1 归一化的坐标安全钳制到屏幕有效整数像素范围内，防越界与注入。 */
    fun resolvePoint(
        rawX: Double?,
        rawY: Double?,
        screenWidth: Int,
        screenHeight: Int,
    ): Pair<Int, Int>? {
        if (rawX == null || rawY == null || !rawX.isFinite() || !rawY.isFinite()) return null
        val maxW = screenWidth.coerceAtLeast(1)
        val maxH = screenHeight.coerceAtLeast(1)
        val px = if (rawX in 0.0..1.0 && rawY in 0.0..1.0) {
            (rawX * maxW).toInt()
        } else {
            rawX.toInt()
        }
        val py = if (rawX in 0.0..1.0 && rawY in 0.0..1.0) {
            (rawY * maxH).toInt()
        } else {
            rawY.toInt()
        }
        return px.coerceIn(1, maxW - 1) to py.coerceIn(1, maxH - 1)
    }

    /** 将语义方向（up/down/left/right）转换为适合大多数信息流与页面的平滑滑动起止点。 */
    fun resolveDirectionSwipe(
        direction: String,
        screenWidth: Int,
        screenHeight: Int,
    ): IntArray? {
        val w = screenWidth.coerceAtLeast(100)
        val h = screenHeight.coerceAtLeast(100)
        val cx = w / 2
        val cy = h / 2
        return when (direction.trim().lowercase()) {
            // 手指向上滑 -> 页面内容向下滚动查看更多
            "up" -> intArrayOf(cx, (h * 0.72f).toInt(), cx, (h * 0.28f).toInt())
            // 手指向下滑 -> 页面内容向上滚动/下拉刷新
            "down" -> intArrayOf(cx, (h * 0.30f).toInt(), cx, (h * 0.74f).toInt())
            // 手指向左滑 -> 切换到右侧下一页
            "left" -> intArrayOf((w * 0.80f).toInt(), cy, (w * 0.20f).toInt(), cy)
            // 手指向右滑 -> 切换到左侧上一页
            "right" -> intArrayOf((w * 0.20f).toInt(), cy, (w * 0.80f).toInt(), cy)
            else -> null
        }
    }

    /** 钳制滑动手势持续时长（120..1200ms），避免极短无效手势或超长卡死手势。 */
    fun clampSwipeDurationMs(rawDurationMs: Int?): Int =
        (rawDurationMs ?: 320).coerceIn(120, 1_200)

    /** 校验安全文本输入长度并剔除控制字符，保护审计与底层粘贴链路。 */
    fun sanitizeInputText(raw: String): String =
        raw.replace("\u0000", "").take(2_000)

    /** 生成写入本地审计日志与灵动岛展示的脱敏摘要（绝不输出可能敏感的完整长文本）。 */
    fun buildActionSummary(
        actionType: PhoneControlActionType,
        targetLabel: String = "",
        inputTextPreview: String = "",
        submitAfterInput: Boolean = false,
    ): String {
        val cleanTarget = targetLabel.trim().take(24)
        return when (actionType) {
            PhoneControlActionType.INSPECT -> "读取当前界面结构"
            PhoneControlActionType.SCREENSHOT -> "采集受控界面截图"
            PhoneControlActionType.TAP -> if (cleanTarget.isNotEmpty()) "点击「$cleanTarget」" else "点击屏幕指定位置"
            PhoneControlActionType.SWIPE -> if (cleanTarget.isNotEmpty()) "滑动（$cleanTarget）" else "滑动当前页面"
            PhoneControlActionType.INPUT -> {
                val len = inputTextPreview.length
                val submitSuffix = if (submitAfterInput) "并提交" else ""
                if (cleanTarget.isNotEmpty()) "向「$cleanTarget」输入 $len 字$submitSuffix" else "向输入框填入 $len 字$submitSuffix"
            }
            PhoneControlActionType.KEY -> if (cleanTarget.isNotEmpty()) "执行导航键「$cleanTarget」" else "执行系统导航键"
            PhoneControlActionType.SEQUENCE -> if (cleanTarget.isNotEmpty()) "连续动作（$cleanTarget）" else "执行受控连续动作"
        }
    }
}
