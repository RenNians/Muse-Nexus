package dev.ringagent.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat

/**
 * 灵响内嵌 Muse 官方通话界面（方案 1）。
 *
 * 直接在 App 内部通过 WebView 承载 Muse 官方网页，保留持久化登录 Cookie，
 * 自动放行 WebRTC 麦克风权限，并在来电接听进入时尝试自动点击页面中的「通话」按钮。
 * 支持退到后台继续通话（由前台服务 microphone 类型保活），以及一键彻底挂断释放音频流。
 */
class MuseEmbeddedCallActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private var callerName by mutableStateOf("念念")
    private var greetingText by mutableStateOf("")
    private var entryUrl by mutableStateOf(RingAgentForegroundService.DEFAULT_MUSE_URL)
    private var autoStartCall by mutableStateOf(false)
    private var autoTriggerDispatched = false

    private var pageProgress by mutableIntStateOf(0)
    private var statusHint by mutableStateOf("正在加载 Muse 官方会话...")
    private var isEnding = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val pending = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (pending != null) {
            val allow = mutableListOf<String>()
            if (grants[Manifest.permission.RECORD_AUDIO] == true &&
                pending.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
            ) {
                allow.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
            }
            if (grants[Manifest.permission.CAMERA] == true &&
                pending.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            ) {
                allow.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            }
            if (allow.isNotEmpty()) {
                pending.grant(allow.toTypedArray())
                statusHint = "麦克风权限已放行，正在接通官方语音..."
            } else {
                pending.deny()
                statusHint = "未授予麦克风权限，无法进行语音通话"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLockScreenWakeup()
        applyLaunchExtras(intent)

        // 通知前台服务进入 Muse 内嵌通话保活态（开启 microphone 前台类型防止切后台断麦）
        notifyServiceMuseState(active = true)

        // 按返回键优先网页后退，否则挂到后台保持通话不断线；彻底挂断请点右上角「挂断退出」
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val view = webView
                    if (view != null && view.canGoBack()) {
                        view.goBack()
                    } else {
                        moveTaskToBack(true)
                    }
                }
            }
        )

        setContent {
            MaterialTheme {
                MuseEmbeddedCallScreen(
                    callerName = callerName,
                    greetingText = greetingText,
                    statusHint = statusHint,
                    progress = pageProgress,
                    autoStartCall = autoStartCall,
                    onTriggerCall = { triggerOfficialCallButton(force = true) },
                    onReload = {
                        autoTriggerDispatched = false
                        statusHint = "正在重新加载 Muse..."
                        webView?.reload()
                    },
                    onMinimize = { moveTaskToBack(true) },
                    onHangupExit = { hangupAndFinish() },
                    webViewFactory = { ctx -> createConfiguredWebView(ctx) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val previousUrl = entryUrl
        applyLaunchExtras(intent)
        notifyServiceMuseState(active = true)

        val view = webView ?: return
        if (entryUrl != previousUrl && entryUrl.isNotBlank()) {
            autoTriggerDispatched = false
            view.loadUrl(entryUrl)
        } else if (autoStartCall) {
            // 页面已在内存中预热，直接尝试触发官方通话按钮，实现秒连
            triggerOfficialCallButton(force = true)
        }
    }

    override fun onDestroy() {
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        notifyServiceMuseState(active = false)
        destroyWebViewSafely()
        super.onDestroy()
    }

    private fun applyLaunchExtras(launchIntent: Intent?) {
        if (launchIntent == null) return
        callerName = launchIntent.getStringExtra(EXTRA_CALLER_NAME).orEmpty().ifBlank { "念念" }
        greetingText = launchIntent.getStringExtra(EXTRA_GREETING_TEXT).orEmpty()
        entryUrl = launchIntent.getStringExtra(EXTRA_MUSE_URL)
            ?.trim()
            ?.ifBlank { RingAgentForegroundService.DEFAULT_MUSE_URL }
            ?: RingAgentForegroundService.DEFAULT_MUSE_URL
        autoStartCall = launchIntent.getBooleanExtra(EXTRA_AUTO_START_CALL, false)
        statusHint = if (autoStartCall) {
            "来电已接听，正在 App 内接通 Muse 官方通话..."
        } else {
            "Muse 官方会话已打开（登录态会自动保留）"
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(context: Context): WebView {
        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.parseColor("#111318"))
        }

        // 启用持久化 Cookie（含第三方 Cookie，兼容 Google/Meta 登录态与会话保持）
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            // 去除 "; wv)" 标记，避免 Google 等第三方登录页把 WebView 误判为受限嵌入式浏览器
            userAgentString = CHROME_MOBILE_UA
        }

        wv.addJavascriptInterface(MuseJsBridge(), "RingAgentBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (scheme == "http" || scheme == "https") {
                    // 所有网页跳转与 OAuth 回调都留在内嵌 WebView 内完成，避免跳走丢失登录态
                    return false
                }
                // 非 http(s) 协议（如外部 intent）安全忽略，防止意外跳离 App
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                if (autoStartCall && !autoTriggerDispatched) {
                    autoTriggerDispatched = true
                    triggerOfficialCallButton(force = false)
                } else if (!autoStartCall) {
                    statusHint = "已就绪：可在此直接登录或点击右上角「通话」"
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgress = newProgress
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    handleWebPermissionRequest(request)
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                if (pendingWebPermissionRequest === request) {
                    pendingWebPermissionRequest = null
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                // 处理登录弹窗（window.open），将弹窗目标地址平滑导回当前 WebView
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val tempWebView = WebView(context).apply {
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            popupView: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val target = request?.url?.toString()
                            if (!target.isNullOrBlank()) {
                                view?.loadUrl(target)
                            }
                            popupView?.destroy()
                            return true
                        }
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
        }

        webView = wv
        wv.loadUrl(entryUrl)
        return wv
    }

    /**
     * 处理网页 WebRTC 申请的麦克风/摄像头权限。
     * 已获得系统权限时直接秒放行，否则即时向用户拉起系统授权框。
     */
    private fun handleWebPermissionRequest(request: PermissionRequest) {
        val requested = request.resources
        val toGrant = mutableListOf<String>()
        val missingAndroidPermissions = mutableListOf<String>()

        if (requested.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                toGrant.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
            } else {
                missingAndroidPermissions.add(Manifest.permission.RECORD_AUDIO)
            }
        }

        if (requested.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                toGrant.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            } else {
                missingAndroidPermissions.add(Manifest.permission.CAMERA)
            }
        }

        if (missingAndroidPermissions.isEmpty()) {
            if (toGrant.isNotEmpty()) {
                request.grant(toGrant.toTypedArray())
                statusHint = "官方通话语音通道已授权"
            } else {
                request.deny()
            }
        } else {
            pendingWebPermissionRequest = request
            micPermissionLauncher.launch(missingAndroidPermissions.toTypedArray())
        }
    }

    /**
     * 注入轻量脚本查找并点击 Muse 页面里的「通话 / Call」按钮。
     * 若检测到处于未登录页则静默提示用户先完成登录，不强行误点其他按钮。
     */
    private fun triggerOfficialCallButton(force: Boolean) {
        val view = webView ?: return
        statusHint = if (force) "正在查找并点击 Muse 官方「通话」按钮..." else "页面已加载，正在自动触发官方通话..."
        val js = """
            (function() {
              if (window.__ringAgentAutoCallTimer) {
                clearInterval(window.__ringAgentAutoCallTimer);
                window.__ringAgentAutoCallTimer = null;
              }
              var attempts = 0;
              var maxAttempts = 24; // 最长轮询 12 秒，等待 SPA 渲染完成
              function isVisible(el) {
                if (!el) return false;
                var style = window.getComputedStyle(el);
                if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                var rect = el.getBoundingClientRect();
                return rect.width > 8 && rect.height > 8;
              }
              function findCallButton() {
                var candidates = document.querySelectorAll('button, [role="button"], a');
                for (var i = 0; i < candidates.length; i++) {
                  var el = candidates[i];
                  if (!isVisible(el)) continue;
                  var text = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                  var aria = (el.getAttribute('aria-label') || el.getAttribute('title') || '').trim();
                  var combined = (text + ' ' + aria).toLowerCase();
                  if (/挂断|结束|hang\s*up|end\s*call|leave/.test(combined)) continue;
                  if (text === '通话' || text === '语音通话' || text === 'Call' || text === 'Voice Call' ||
                      /^通话$/.test(text) || /^call$/i.test(text) ||
                      /开始通话|发起通话|start\s*call|voice\s*call/.test(combined)) {
                    return el;
                  }
                }
                return null;
              }
              function looksLikeLoginPage() {
                var href = (location.href || '').toLowerCase();
                if (/login|signin|sign-in|auth|oauth/.test(href)) return true;
                return !!document.querySelector('input[type="password"]');
              }
              function tick() {
                attempts++;
                var btn = findCallButton();
                if (btn) {
                  clearInterval(window.__ringAgentAutoCallTimer);
                  window.__ringAgentAutoCallTimer = null;
                  btn.click();
                  if (window.RingAgentBridge) {
                    window.RingAgentBridge.onAutoCallStatus('clicked');
                  }
                  return;
                }
                if (looksLikeLoginPage() && attempts >= 4) {
                  clearInterval(window.__ringAgentAutoCallTimer);
                  window.__ringAgentAutoCallTimer = null;
                  if (window.RingAgentBridge) {
                    window.RingAgentBridge.onAutoCallStatus('need_login');
                  }
                  return;
                }
                if (attempts >= maxAttempts) {
                  clearInterval(window.__ringAgentAutoCallTimer);
                  window.__ringAgentAutoCallTimer = null;
                  if (window.RingAgentBridge) {
                    window.RingAgentBridge.onAutoCallStatus('not_found');
                  }
                }
              }
              tick();
              window.__ringAgentAutoCallTimer = setInterval(tick, 500);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    /** 彻底挂断：先尝试触发网页挂断按钮，随后销毁 WebView 断开 WebRTC 音轨并释放保活。 */
    private fun hangupAndFinish() {
        if (isEnding) return
        isEnding = true
        val view = webView
        if (view != null) {
            val hangupJs = """
                (function() {
                  if (window.__ringAgentAutoCallTimer) {
                    clearInterval(window.__ringAgentAutoCallTimer);
                    window.__ringAgentAutoCallTimer = null;
                  }
                  var buttons = document.querySelectorAll('button, [role="button"]');
                  for (var i = 0; i < buttons.length; i++) {
                    var el = buttons[i];
                    var txt = ((el.innerText || el.textContent || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
                    if (/挂断|结束通话|end\s*call|hang\s*up/.test(txt)) {
                      el.click();
                      break;
                    }
                  }
                })();
            """.trimIndent()
            runCatching { view.evaluateJavascript(hangupJs, null) }
            view.postDelayed(
                {
                    notifyServiceMuseState(active = false)
                    destroyWebViewSafely()
                    finish()
                },
                180L,
            )
        } else {
            notifyServiceMuseState(active = false)
            finish()
        }
    }

    private fun destroyWebViewSafely() {
        val view = webView ?: return
        webView = null
        runCatching {
            CookieManager.getInstance().flush()
            view.stopLoading()
            view.loadUrl("about:blank")
            view.onPause()
            view.removeAllViews()
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }

    private fun notifyServiceMuseState(active: Boolean) {
        val action = if (active) {
            RingAgentForegroundService.ACTION_MUSE_EMBEDDED_STARTED
        } else {
            RingAgentForegroundService.ACTION_MUSE_EMBEDDED_ENDED
        }
        runCatching {
            startService(
                Intent(this, RingAgentForegroundService::class.java).apply {
                    this.action = action
                    putExtra(EXTRA_CALLER_NAME, callerName)
                }
            )
        }
    }

    private fun enableLockScreenWakeup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(KeyguardManager::class.java)
            km?.requestDismissKeyguard(this, null)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private inner class MuseJsBridge {
        @JavascriptInterface
        fun onAutoCallStatus(code: String) {
            runOnUiThread {
                statusHint = when (code) {
                    "clicked" -> "已自动点击官方「通话」按钮，正在与 $callerName 连线"
                    "need_login" -> "请先完成一次 Muse 登录，登录态将自动保存在 App 内"
                    "not_found" -> "未自动识别到「通话」按钮，请直接点击页面右上角「通话」"
                    else -> statusHint
                }
            }
        }
    }

    companion object {
        const val EXTRA_CALLER_NAME = "extra_muse_caller_name"
        const val EXTRA_GREETING_TEXT = "extra_muse_greeting_text"
        const val EXTRA_MUSE_URL = "extra_muse_url"
        const val EXTRA_AUTO_START_CALL = "extra_muse_auto_start_call"

        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        fun createIntent(
            context: Context,
            museUrl: String,
            callerName: String = "念念",
            greetingText: String = "",
            autoStartCall: Boolean = false,
        ): Intent {
            return Intent(context, MuseEmbeddedCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_MUSE_URL, museUrl)
                putExtra(EXTRA_CALLER_NAME, callerName)
                putExtra(EXTRA_GREETING_TEXT, greetingText)
                putExtra(EXTRA_AUTO_START_CALL, autoStartCall)
            }
        }
    }
}

@Composable
private fun MuseEmbeddedCallScreen(
    callerName: String,
    greetingText: String,
    statusHint: String,
    progress: Int,
    autoStartCall: Boolean,
    onTriggerCall: () -> Unit,
    onReload: () -> Unit,
    onMinimize: () -> Unit,
    onHangupExit: () -> Unit,
    webViewFactory: (Context) -> WebView,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF111318))
            .statusBarsPadding(),
    ) {
        // 顶部精简控制栏：展示来电主题、快捷触发官方通话、后台保留与彻底挂断
        Surface(
            color = Color(0xFF181C24),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (autoStartCall) "灵响 · 与 $callerName 官方通话中" else "灵响 · Muse 官方内嵌会话",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (greetingText.isNotBlank()) "事由：$greetingText" else statusHint,
                            color = Color(0xFF93C5FD),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = onMinimize,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("挂后台", fontSize = 12.sp, color = Color(0xFFE5E7EB))
                        }
                        Button(
                            onClick = onHangupExit,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9383A)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text("挂断退出", fontSize = 12.sp, color = Color.White)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = statusHint,
                        color = Color(0xFF9CA3AF),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = onReload,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("刷新", fontSize = 11.sp, color = Color(0xFFD1D5DB))
                        }
                        Button(
                            onClick = onTriggerCall,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp),
                        ) {
                            Text("触发通话", fontSize = 11.sp, color = Color.White)
                        }
                    }
                }
            }
        }

        if (progress in 1..99) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Color(0xFF3B82F6),
                trackColor = Color(0xFF1F2937),
            )
        } else {
            Spacer(modifier = Modifier.height(1.dp).fillMaxWidth().background(Color(0xFF272D3A)))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = webViewFactory,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
