// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
package dev.ringagent.app.control

import dev.ringagent.root.RootControlBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneControlUiTreeParserTest {

    @Test
    fun buildSnapshotPrunesNoiseRedactsPasswordsAndAssignsCompactRefs() {
        val raw = listOf(
            // 空容器应被过滤
            RawUiNode(className = "android.widget.FrameLayout", bounds = UiNodeBounds(0, 0, 1080, 2400)),
            // 屏幕外不可见节点应被过滤
            RawUiNode(text = "屏幕外按钮", clickable = true, bounds = UiNodeBounds(0, 2500, 300, 2600)),
            // 正常按钮
            RawUiNode(text = "搜索附近美食", resourceId = "com.demo:id/btn_search", clickable = true, bounds = UiNodeBounds(40, 120, 960, 220)),
            // 密码输入框必须强制脱敏
            RawUiNode(text = "mySecret123", resourceId = "com.demo:id/et_pwd", editable = true, password = true, bounds = UiNodeBounds(40, 300, 960, 400)),
            // 短信验证码输入框必须强制脱敏
            RawUiNode(text = "654321", contentDesc = "请输入短信验证码", editable = true, bounds = UiNodeBounds(40, 450, 960, 550)),
        )

        val snap = PhoneControlUiTreeParser.buildSnapshot(
            packageName = "com.demo",
            activityName = "com.demo.MainActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1_000L,
            engine = PhoneControlEngineKind.ACCESSIBILITY,
            rawNodes = raw,
        )

        assertEquals(3, snap.elements.size)
        assertEquals(1, snap.elements[0].ref)
        assertEquals("搜索附近美食", snap.elements[0].text)
        assertTrue(snap.elements[1].sensitiveMasked)
        assertEquals("", snap.elements[1].text)
        assertTrue(snap.elements[2].sensitiveMasked)
        assertEquals("", snap.elements[2].text)

        val jsonText = snap.toCompactJson("演示应用").toString()
        assertFalse("JSON 绝不能泄露密码原文", jsonText.contains("mySecret123"))
        assertFalse("JSON 绝不能泄露验证码原文", jsonText.contains("654321"))
        assertTrue("必须携带防提示注入声明", jsonText.contains("untrusted UI data"))
    }

    @Test
    fun parseUiAutomatorXmlExtractsPackageNodesAndEntities() {
        val sampleXml = """
            <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <hierarchy rotation="0">
              <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.example.shop" clickable="false" enabled="true" bounds="[0,0][1080,2376]">
                <node index="1" text="加入购物车 &amp; 结算" resource-id="com.example.shop:id/add_cart" class="android.widget.Button" package="com.example.shop" content-desc="" checkable="false" checked="false" clickable="true" enabled="true" password="false" scrollable="false" bounds="[100,1800][980,1920]" />
                <node index="2" text="998877" resource-id="com.example.shop:id/pay_pwd" class="android.widget.EditText" package="com.example.shop" clickable="true" enabled="true" password="true" scrollable="false" bounds="[100,900][980,1020]" />
              </node>
            </hierarchy>
        """.trimIndent()

        val (pkg, nodes) = PhoneControlUiTreeParser.parseUiAutomatorXml(sampleXml)
        assertEquals("com.example.shop", pkg)
        val snap = PhoneControlUiTreeParser.buildSnapshot(
            packageName = pkg,
            activityName = "",
            screenWidth = 1080,
            screenHeight = 2376,
            capturedAtMs = 2_000L,
            engine = PhoneControlEngineKind.SHIZUKU,
            rawNodes = nodes,
        )
        assertEquals(2, snap.elements.size)
        assertEquals("加入购物车 & 结算", snap.elements[0].text)
        assertTrue(snap.elements[1].password)
        assertEquals("", snap.elements[1].text)
    }

    @Test
    fun findTargetElementPrioritizesRefAndIdAndSkipsSensitiveTextMatch() {
        val snap = UiTreeSnapshot(
            packageName = "com.demo",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 1_000L,
            engine = PhoneControlEngineKind.ACCESSIBILITY,
            elements = listOf(
                UiNodeElement(ref = 1, text = "搜索", resourceId = "com.demo:id/title", bounds = UiNodeBounds(10, 10, 200, 80), clickable = false),
                UiNodeElement(ref = 2, text = "搜索", resourceId = "com.demo:id/btn_search", bounds = UiNodeBounds(220, 10, 420, 80), clickable = true),
                UiNodeElement(ref = 3, text = "", resourceId = "com.demo:id/et_pwd", bounds = UiNodeBounds(10, 200, 420, 300), editable = true, password = true, sensitiveMasked = true),
            ),
        )

        assertEquals(1, PhoneControlUiTreeParser.findTargetElement(snap, ref = 1, targetText = "搜索", targetId = null)?.ref)
        assertEquals(2, PhoneControlUiTreeParser.findTargetElement(snap, ref = null, targetText = "搜索", targetId = null)?.ref)
        assertEquals(2, PhoneControlUiTreeParser.findTargetElement(snap, ref = null, targetText = null, targetId = "btn_search")?.ref)
        assertNull(PhoneControlUiTreeParser.findTargetElement(snap, ref = 99, targetText = null, targetId = null))
    }

    @Test
    fun dumpsysComponentAndFlagSecureParsersHandleAndroid16Output() {
        val dumpsysDisplays = """
              mCurrentFocus=Window{20da263 u0 com.example.shop/.CheckoutActivity}
              mFocusedApp=ActivityRecord{253232969 u0 com.example.shop/.CheckoutActivity t20036}
        """.trimIndent()
        val parsedRoot = RootControlBridge.parseForegroundComponent(dumpsysDisplays)
        assertNotNull(parsedRoot)
        assertEquals("com.example.shop", parsedRoot!!.first)
        assertEquals("com.example.shop.CheckoutActivity", parsedRoot.second)
        assertEquals(
            "com.example.shop/com.example.shop.CheckoutActivity",
            ShizukuPhoneControlUserService.parseComponentFromDumpsys(dumpsysDisplays),
        )

        val secureWindows = """
              mCurrentFocus=Window{abc123 u0 com.example.bank/com.example.bank.PayActivity}
              Window #4 Window{abc123 u0 com.example.bank/com.example.bank.PayActivity}:
                mAttrs={(0,0)(fillxfill) fl=LAYOUT_IN_SCREEN SECURE HARDWARE_ACCELERATED}
        """.trimIndent()
        assertTrue(RootControlBridge.detectFocusedWindowSecureFlag(secureWindows))
        assertTrue(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(secureWindows))

        val normalWindows = """
              mCurrentFocus=Window{abc123 u0 com.example.notes/com.example.notes.MainActivity}
              Window #4 Window{abc123 u0 com.example.notes/com.example.notes.MainActivity}:
                mAttrs={(0,0)(fillxfill) fl=LAYOUT_IN_SCREEN HARDWARE_ACCELERATED}
        """.trimIndent()
        assertFalse(RootControlBridge.detectFocusedWindowSecureFlag(normalWindows))
        assertFalse(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(normalWindows))
    }

    @Test
    fun priorityTruncationKeepsInteractiveButtonsAtBottomAndOmitsPassiveClassName() {
        val raw = buildList {
            // 前 95 条全是非交互纯文本
            for (i in 1..95) {
                add(
                    RawUiNode(
                        text = "消息条目 $i",
                        className = "android.widget.TextView",
                        bounds = UiNodeBounds(20, i * 20, 900, i * 20 + 18),
                    ),
                )
            }
            // 第 96 条是位于屏幕底部的关键可点击按钮
            add(
                RawUiNode(
                    text = "发送",
                    className = "android.widget.Button",
                    clickable = true,
                    bounds = UiNodeBounds(850, 2100, 1040, 2220),
                ),
            )
        }

        val snap = PhoneControlUiTreeParser.buildSnapshot(
            packageName = "com.demo.chat",
            activityName = "ChatActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 3_000L,
            engine = PhoneControlEngineKind.ACCESSIBILITY,
            rawNodes = raw,
            maxElements = 80,
        )
        assertTrue(snap.truncated)
        assertEquals(80, snap.elements.size)
        val sendNode = snap.elements.last()
        assertEquals("发送", sendNode.text)
        assertEquals(80, sendNode.ref)
        assertTrue("交互按钮应保留 cls 字段", sendNode.toCompactJson().has("cls"))
        assertFalse("纯展示文本应省略冗余 cls 字段压缩 Token", snap.elements.first().toCompactJson().has("cls"))
    }

    @Test
    fun buildSnapshotFiltersCrossWindowNotificationsAndDetectsSplitScreenBlacklist() {
        val raw = listOf(
            // 合法目标应用节点
            RawUiNode(
                text = "搜索商品",
                packageName = "com.example.shop",
                clickable = true,
                bounds = UiNodeBounds(40, 120, 960, 220),
            ),
            // 顶部横幅系统通知（包含潜在敏感验证码或私聊内容）必须被跨窗口过滤掉
            RawUiNode(
                text = "验证码 998877 切勿泄露",
                packageName = "com.android.systemui",
                clickable = true,
                bounds = UiNodeBounds(20, 40, 1060, 180),
            ),
            // 分屏另一侧的支付应用窗口
            RawUiNode(
                text = "余额 8888.00",
                packageName = "com.eg.android.AlipayGphone",
                clickable = false,
                bounds = UiNodeBounds(0, 1200, 1080, 2300),
            ),
            // 不可见的黑名单残留节点不应误报分屏黑名单
            RawUiNode(
                text = "后台窗口",
                packageName = "com.android.settings",
                visibleToUser = false,
                bounds = UiNodeBounds(0, 0, 1080, 1200),
            ),
        )

        val snap = PhoneControlUiTreeParser.buildSnapshot(
            packageName = "com.example.shop",
            activityName = "com.example.shop.HomeActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 4_000L,
            engine = PhoneControlEngineKind.ROOT,
            rawNodes = raw,
        )

        assertEquals(1, snap.elements.size)
        assertEquals("搜索商品", snap.elements[0].text)
        val jsonText = snap.toCompactJson("演示商城").toString()
        assertFalse("跨窗口系统通知横幅不得进入 UI 快照", jsonText.contains("998877"))
        assertFalse("分屏另一侧窗口文本不得进入 UI 快照", jsonText.contains("8888.00"))
        assertEquals(
            "com.eg.android.AlipayGphone",
            PhoneControlUiTreeParser.findHardBlacklistedVisiblePackage(raw),
        )
        assertNull(
            PhoneControlUiTreeParser.findHardBlacklistedVisiblePackage(
                raw.filterNot { it.packageName == "com.eg.android.AlipayGphone" },
            ),
        )
    }

    @Test
    fun detectFocusedWindowSecureFlagIsFailClosedAndHandlesSplitDisplaysAndOverlays() {
        // 空输出或找不到焦点窗口块必须 Fail-Closed（返回 true 拒绝截屏）。
        assertTrue(RootControlBridge.detectFocusedWindowSecureFlag(""))
        assertTrue(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(""))
        val missingFocusWindows = """
            Window #1 Window{aaa u0 com.example.notes/com.example.notes.MainActivity}:
              mAttrs={(0,0)(fillxfill) fl=LAYOUT_IN_SCREEN}
        """.trimIndent()
        assertTrue(RootControlBridge.detectFocusedWindowSecureFlag(missingFocusWindows))
        assertTrue(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(missingFocusWindows))

        // Android 11+ mCurrentFocus 仅在 dumpsys window displays 中，窗口属性在 dumpsys window windows 中。
        val splitDisplays = """
            mCurrentFocus=Window{20da263 u0 com.example.notes/.MainActivity}
        """.trimIndent()
        val splitNormalWindows = """
            Window #4 Window{20da263 u0 com.example.notes/com.example.notes.MainActivity}:
              mAttrs={(0,0)(fillxfill) fl=LAYOUT_IN_SCREEN HARDWARE_ACCELERATED}
              isVisible=true
        """.trimIndent()
        assertFalse(RootControlBridge.detectFocusedWindowSecureFlag(splitNormalWindows, splitDisplays))
        assertFalse(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(splitNormalWindows, splitDisplays))

        // 即使焦点窗口本身正常，只要同屏存在可见的 SECURE 覆盖窗（如安全键盘/分屏银行）也必须拦截。
        val splitWithSecureOverlay = """
            Window #4 Window{20da263 u0 com.example.notes/com.example.notes.MainActivity}:
              mAttrs={(0,0)(fillxfill) fl=LAYOUT_IN_SCREEN}
              isVisible=true
            Window #5 Window{99bb11 u0 com.example.bank/com.example.bank.SecureKeyboard}:
              mAttrs={(0,1200)(1080x1200) fl=FLAG_SECURE}
              isVisible=true
        """.trimIndent()
        assertTrue(RootControlBridge.detectFocusedWindowSecureFlag(splitWithSecureOverlay, splitDisplays))
        assertTrue(ShizukuPhoneControlUserService.detectFocusedWindowSecureFlag(splitWithSecureOverlay, splitDisplays))
    }

    @Test
    fun validHierarchyCheckRejectsEmptyRootAndSnapshotBuildsRedactedTextSummary() {
        assertFalse(RootControlBridge.hasValidHierarchyNodes(""))
        assertFalse(RootControlBridge.hasValidHierarchyNodes("<?xml version='1.0'?><hierarchy rotation=\"0\" />"))
        assertTrue(
            RootControlBridge.hasValidHierarchyNodes(
                "<?xml version='1.0'?><hierarchy rotation=\"0\"><node text=\"赞\" bounds=\"[0,0][100,100]\" /></hierarchy>",
            ),
        )

        val snap = PhoneControlUiTreeParser.buildSnapshot(
            packageName = "com.example.social",
            activityName = "FeedActivity",
            screenWidth = 1080,
            screenHeight = 2400,
            capturedAtMs = 5_000L,
            engine = PhoneControlEngineKind.ROOT,
            rawNodes = listOf(
                RawUiNode(text = "朋友圈", packageName = "com.example.social", bounds = UiNodeBounds(40, 80, 300, 140)),
                RawUiNode(text = "朋友圈", packageName = "com.example.social", bounds = UiNodeBounds(40, 200, 300, 260)),
                RawUiNode(contentDesc = "评论与点赞", packageName = "com.example.social", clickable = true, bounds = UiNodeBounds(900, 600, 1020, 680)),
                RawUiNode(text = "secret999", packageName = "com.example.social", editable = true, password = true, bounds = UiNodeBounds(40, 800, 900, 900)),
            ),
        )

        val summary = snap.buildVisibleTextSummary()
        assertEquals(listOf("朋友圈", "评论与点赞"), summary)

        val afterUiJson = snap.toAfterUiJson(appLabel = "社交演示")
        val summaryArr = afterUiJson.getJSONArray("visible_text_summary")
        assertEquals(2, summaryArr.length())
        assertEquals("朋友圈", summaryArr.getString(0))
        assertEquals("评论与点赞", summaryArr.getString(1))
        assertFalse("可见文字摘要绝不能泄露密码原文", afterUiJson.toString().contains("secret999"))
    }
}
