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
}
