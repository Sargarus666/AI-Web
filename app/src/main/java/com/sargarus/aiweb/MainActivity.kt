package com.sargarus.aiweb

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.Context
import android.content.ContentValues
import android.content.ClipboardManager
import android.content.ClipData
import android.provider.MediaStore
import android.util.Base64
import android.net.Uri
import android.os.Environment
import android.os.Message
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.widget.Toast
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.EditText
import java.io.File
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.ValueCallback
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcessClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import java.net.InetAddress
import java.util.concurrent.Executors
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Pull-to-refresh is armed only inside a touch band positioned below the
 * AI Web top bar. Touches at the physical top edge and all other vertical
 * gestures stay with Android's system UI or the WebView.
 */
private const val MAX_BLOB_BASE64_CHARS = 32_000_000

internal fun shouldClearWebViewMemoryCache(trimLevel: Int): Boolean = when (trimLevel) {
    // RUNNING_CRITICAL is genuine pressure while the app is visible.
    android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
    // These legacy levels indicate the process is in the background under pressure.
    android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
    android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE,
    android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> true
    // UI_HIDDEN is only a lifecycle notification, not memory pressure.
    // RUNNING_LOW / RUNNING_MODERATE are intentionally non-destructive.
    else -> false
}

private class EdgeOnlySwipeRefreshLayout(
    context: Context,
    private val touchBandTopPx: Int,
    private val touchBandHeightPx: Int
) : SwipeRefreshLayout(context) {
    private var gestureStartedInBand = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val y = event.y
            gestureStartedInBand = y >= touchBandTopPx &&
                y <= touchBandTopPx + touchBandHeightPx
            if (!gestureStartedInBand) return false
        } else if (!gestureStartedInBand) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL) {
                gestureStartedInBand = false
            }
            return false
        }

        val intercepted = super.onInterceptTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL) {
            gestureStartedInBand = false
        }
        return intercepted
    }
}

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var root: FrameLayout
    private lateinit var scrim: View
    private lateinit var drawer: LinearLayout
    private val prefs by lazy { getSharedPreferences("aiweb", MODE_PRIVATE) }
    private val rendererResponsivenessTracker = RendererResponsivenessTracker()
    private val homeUrl = "https://chatgpt.com/"
    private val googleAiModeUrl = "https://www.google.com/ai"
    private val bookmarksKey = "browser_bookmarks"
    private val customServicesKey = "custom_ai_services"
    private val customIconRequest = 4112
    private var pendingCustomName: String? = null
    private var pendingCustomUrl: String? = null
    private var pendingCustomExistingJson: String? = null
    private var drawerWidthPx = 0
    private var drawerOpen = false
    private var homeScreen: View? = null
    private var edgeDownX = 0f
    private var edgeDownY = 0f
    private var trackingEdgeSwipe = false
    @Volatile private var currentPageUrl: String? = null
    private var pageLoadStartedAtMs: Long? = null
    private var launchStartedElapsedMs = 0L
    private var startupDrawRecorded = false
    private var hasResumedBefore = false
    private var frameProbeActive = false
    private var frameProbeStartNanos = 0L
    private var frameProbeLastNanos = 0L
    private val frameProbeIntervalsNanos = ArrayList<Long>()
    private var frameProbeReport: TextView? = null
    private var frameProbeDialog: AlertDialog? = null
    private val frameProbeCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameProbeActive) return
            if (frameProbeStartNanos == 0L) frameProbeStartNanos = frameTimeNanos
            if (frameProbeLastNanos > 0L) {
                val interval = frameTimeNanos - frameProbeLastNanos
                if (interval in 1L..1_000_000_000L) frameProbeIntervalsNanos.add(interval)
            }
            frameProbeLastNanos = frameTimeNanos
            if (frameTimeNanos - frameProbeStartNanos >= 10_000_000_000L) {
                finishFramePacingProbe()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }
    private var lastWebViewMemoryTrimAtMs = 0L
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserRequest = 4107
    private var pendingSavedState: Bundle? = null
    private val dnsWarmupExecutorDelegate = lazy {
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "AIWeb-DNS-warmup").apply {
                priority = Thread.MIN_PRIORITY
                isDaemon = true
            }
        }
    }
    private val dnsWarmupExecutor by dnsWarmupExecutorDelegate

    private val theme: String get() = prefs.getString("theme", "oled") ?: "oled"
    private val accent: Int get() {
        val saved = prefs.getString("accent", "system") ?: "system"
        if (theme == "oled") return Color.WHITE
        return if (theme == "monet" && saved == "system") monetAccent()
        else runCatching { Color.parseColor(saved) }.getOrDefault(monetAccent())
    }

    private fun isDark(): Boolean = theme != "white"
    private fun pageBackground(): Int = when (theme) {
        "oled" -> Color.BLACK
        "white" -> Color.rgb(250, 250, 250)
        else -> systemColor("system_neutral1_950", Color.rgb(18, 20, 27))
    }
    private fun surface(): Int = when (theme) {
        "oled" -> Color.BLACK
        "white" -> Color.rgb(242, 243, 247)
        else -> systemColor("system_neutral2_800", Color.rgb(37, 40, 49))
    }
    private fun foreground(): Int = if (theme == "oled") Color.WHITE
        else if (theme == "monet") systemColor("system_neutral1_50", Color.WHITE)
        else if (isDark()) Color.WHITE else Color.rgb(27, 28, 32)
    private fun muted(): Int = if (theme == "monet") systemColor("system_neutral2_200", Color.rgb(185, 188, 198))
        else if (isDark()) Color.rgb(185, 188, 198) else Color.rgb(92, 95, 105)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        pendingSavedState = savedInstanceState
        launchStartedElapsedMs = android.os.SystemClock.elapsedRealtime()
        showStartupScreen()
        startWebViewInitialization()
    }

    private fun showStartupScreen() {
        val bg = pageBackground()
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val splash = FrameLayout(this).apply { setBackgroundColor(bg) }
        configureWindowInsets(splash, bg)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_aiweb)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "AI Web"
        }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { bottomMargin = dp(16) })
        content.addView(TextView(this).apply {
            text = "AI Web"
            textSize = 26f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        splash.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(splash)
    }

    @androidx.annotation.OptIn(markerClass = [WebViewCompat.ExperimentalAsyncStartUp::class])
    private fun startWebViewInitialization() {
        val executor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "AIWeb-WebView-startup").apply { priority = Thread.NORM_PRIORITY }
        }
        val config = WebViewStartUpConfig.Builder(executor)
            .setShouldRunUiThreadStartUpTasks(true)
            .build()
        try {
            WebViewCompat.startUpWebView(
                applicationContext,
                config,
                object : WebViewCompat.WebViewStartUpCallback {
                    override fun onSuccess(result: WebViewStartUpResult) {
                        executor.shutdown()
                        if (isFinishing || isDestroyed) return
                        buildInterface()
                        val savedState = pendingSavedState
                        pendingSavedState = null
                        if (savedState != null) {
                            webView.restoreState(savedState)
                            hideHomeScreen()
                        } else {
                            showHomeScreen()
                        }
                        warmProviderDns()
                    }
                }
            )
        } catch (_: Exception) {
            executor.shutdown()
            if (!isFinishing && !isDestroyed) {
                buildInterface()
                val savedState = pendingSavedState
                pendingSavedState = null
                if (savedState != null) {
                    webView.restoreState(savedState)
                    hideHomeScreen()
                } else {
                    showHomeScreen()
                }
                warmProviderDns()
            }
        }
    }

    /** Enable text and URL Web Share on HTTPS pages in the main frame. */
    private fun installWebShare(view: WebView) {
        // Never let a WebView quirk take the whole app down at startup.
        runCatching { installWebShareOrThrow(view) }
    }

    private fun installWebShareOrThrow(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        // "https://*" is not a valid origin rule (WebView throws
        // IllegalArgumentException); "*" is the only all-origins rule.
        // HTTPS-only is enforced in the listener and in the script below.
        val origins = setOf("*")
        WebViewCompat.addWebMessageListener(view, "AIWebShare", origins) { _, message, sourceOrigin, isMainFrame, reply ->
            if (!isMainFrame || sourceOrigin.scheme != "https") return@addWebMessageListener
            val request = runCatching { JSONObject(message.data ?: "") }.getOrNull()
                ?: return@addWebMessageListener
            val id = request.optString("id").take(64)
            val title = request.optString("title").take(1000)
            val text = request.optString("text").take(100000)
            val url = request.optString("url").take(8192)
            val payload = listOf(text, url).filter { it.isNotBlank() }.joinToString("\n")
            val response = JSONObject().put("id", id)
            if (payload.isBlank() && title.isBlank()) {
                response.put("error", "No shareable content")
            } else {
                try {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, payload.ifBlank { title })
                        if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                    }
                    startActivity(Intent.createChooser(intent, null))
                } catch (_: Exception) {
                    response.put("error", "Could not open the share sheet")
                }
            }
            reply.postMessage(response.toString())
        }
        WebViewCompat.addDocumentStartJavaScript(view, WEB_SHARE_SCRIPT, origins)
    }

    private val WEB_SHARE_SCRIPT = """
        (() => {
          if (window !== window.top || location.protocol !== 'https:' || navigator.share || !window.AIWebShare) return;
          let counter = 0;
          const pending = new Map();
          AIWebShare.onmessage = event => {
            let result;
            try { result = JSON.parse(event.data); } catch (_) { return; }
            const item = pending.get(result.id);
            if (!item) return;
            pending.delete(result.id);
            clearTimeout(item.timer);
            if (result.error) item.reject(new DOMException(result.error, 'AbortError'));
            else item.resolve();
          };
          if (!navigator.canShare) Object.defineProperty(navigator, 'canShare', { configurable: true, value: data => !!data && !(data.files && data.files.length) && !!(data.title || data.text || data.url) });
          Object.defineProperty(navigator, 'share', { configurable: true, value: data => {
            if (!data || (!data.title && !data.text && !data.url))
              return Promise.reject(new TypeError('No shareable content'));
            if (data.files && data.files.length)
              return Promise.reject(new TypeError('Sharing files is not supported'));
            if (navigator.userActivation && !navigator.userActivation.isActive)
              return Promise.reject(new DOMException('User activation required', 'NotAllowedError'));
            let url = '';
            try { if (data.url) url = new URL(data.url, document.baseURI).href; }
            catch (_) { return Promise.reject(new TypeError('Invalid URL')); }
            const id = String(++counter);
            return new Promise((resolve, reject) => {
              const timer = setTimeout(() => { pending.delete(id); reject(new DOMException('Share timed out', 'AbortError')); }, 30000);
              pending.set(id, {resolve, reject, timer});
              AIWebShare.postMessage(JSON.stringify({id, title: String(data.title || ''), text: String(data.text || ''), url}));
            });
          }});
        })();
    """.trimIndent()

    private fun warmProviderDns() {
        if (!prefs.getBoolean("webview_preload", true)) return
        dnsWarmupExecutor.execute {
            // Resolve only DNS records; do not open speculative HTTP/TLS connections.
            listOf("chatgpt.com", "www.google.com", "chat.deepseek.com", "grok.com").forEach { host ->
                try { InetAddress.getAllByName(host) } catch (_: Exception) { }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildInterface() {
        val bg = pageBackground()
        root = FrameLayout(this).apply { setBackgroundColor(bg) }
        configureWindowInsets(root, bg)
        webView = WebView(this).apply {
            setBackgroundColor(if (isDark()) Color.BLACK else Color.WHITE)
            // Keep the renderer responsive while this WebView is visible, but let
            // Android lower its priority when the app is showing the home screen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
            }
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = true
            // Keep the original forced GPU layer enabled by default.
            // Users can switch to Android's standard WebView rendering in Settings.
            settings.javaScriptCanOpenWindowsAutomatically = false
            setLayerType(
                if (prefs.getBoolean("webview_hardware", true)) View.LAYER_TYPE_HARDWARE
                else View.LAYER_TYPE_NONE,
                null
            )
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Keep Chromium Safe Browsing explicitly enabled on supported Android versions.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
            enableBackForwardCacheIfSupported(this)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(DownloadBridge(), "AIWebNative")
            installWebShare(this)
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?): Boolean {
                    this@MainActivity.fileChooserCallback?.onReceiveValue(null)
                    this@MainActivity.fileChooserCallback = filePathCallback
                    return try {
                        val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                        intent.addCategory(Intent.CATEGORY_OPENABLE)
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                        startActivityForResult(intent, fileChooserRequest)
                        true
                    } catch (_: Exception) {
                        this@MainActivity.fileChooserCallback?.onReceiveValue(null)
                        this@MainActivity.fileChooserCallback = null
                        Toast.makeText(this@MainActivity, "Не удалось открыть выбор файла", Toast.LENGTH_LONG).show()
                        false
                    }
                }
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popup = WebView(this@MainActivity)
                    popup.settings.javaScriptEnabled = true
                    popup.settings.domStorageEnabled = true
                    popup.settings.allowFileAccess = false
                    popup.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        popup.settings.safeBrowsingEnabled = true
                    }
                    popup.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            val target = request.url
                            if (target.scheme == "http" || target.scheme == "https") {
                                webView.loadUrl(target.toString())
                            } else {
                                openExternalLink(target)
                            }
                            v.destroy()
                            return true
                        }
                    }
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    currentPageUrl = url
                    pageLoadStartedAtMs = android.os.SystemClock.elapsedRealtime()
                    super.onPageStarted(view, url, favicon)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    currentPageUrl = url
                    pageLoadStartedAtMs?.let { started ->
                        prefs.edit().putLong("diagnostics_last_load_ms", (android.os.SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)).apply()
                    }
                    pageLoadStartedAtMs = null
                    super.onPageFinished(view, url)
                    if (::swipeRefresh.isInitialized) swipeRefresh.isRefreshing = false
                    captureNavigationTiming(view)
                    view.evaluateJavascript(BLOB_DOWNLOAD_SCRIPT, null)
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val scheme = uri.scheme?.lowercase() ?: return true
                    if (scheme == "http" || scheme == "https") {
                        currentPageUrl = uri.toString()
                        return false
                    }
                    currentPageUrl = null
                    openExternalLink(uri)
                    return true
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: android.webkit.RenderProcessGoneDetail
                ): Boolean {
                    recoverFromRendererTermination(view)
                    return true
                }
            }
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                enqueueDownload(url, userAgent, contentDisposition, mimeType)
            })
            // Do not consume long presses: WebView must handle text selection natively.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                settings.forceDark = if (isDark()) android.webkit.WebSettings.FORCE_DARK_ON
                    else android.webkit.WebSettings.FORCE_DARK_OFF
            }
        }
        // Observe renderer stalls on Android 10+ without killing the renderer.
        // WebView may report the same unresponsive episode repeatedly; the tracker
        // counts only state transitions and never changes renderer policy.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            webView.setWebViewRenderProcessClient(object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(
                    view: WebView,
                    renderer: android.webkit.WebViewRenderProcess?
                ) {
                    if (view !== webView) return
                    if (rendererResponsivenessTracker.onUnresponsive()) {
                        prefs.edit()
                            .putInt(
                                "diagnostics_renderer_unresponsive_count",
                                prefs.getInt("diagnostics_renderer_unresponsive_count", 0) + 1
                            )
                            .putBoolean("diagnostics_renderer_currently_unresponsive", true)
                            .apply()
                    }
                }

                override fun onRenderProcessResponsive(
                    view: WebView,
                    renderer: android.webkit.WebViewRenderProcess?
                ) {
                    if (view !== webView) return
                    if (rendererResponsivenessTracker.onResponsive()) {
                        prefs.edit()
                            .putInt(
                                "diagnostics_renderer_recovered_count",
                                prefs.getInt("diagnostics_renderer_recovered_count", 0) + 1
                            )
                            .putBoolean("diagnostics_renderer_currently_unresponsive", false)
                            .apply()
                    }
                }
            })
        }

        // Open the custom menu only for links and images. For ordinary text,
        // return false so Android WebView keeps its native text-selection flow.
        webView.setOnLongClickListener {
            val hit = webView.hitTestResult
            val isContextTarget = hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE
            if (isContextTarget && !hit.extra.isNullOrBlank()) {
                showWebContextMenu()
                true
            } else {
                false
            }
        }

        // Keep the Android status bar and AI Web header clear. The refresh
        // gesture may start in the tall content band directly below the header.
        swipeRefresh = EdgeOnlySwipeRefreshLayout(this, dp(64), dp(208)).apply {
            setColorSchemeColors(accent)
            setProgressBackgroundColorSchemeColor(surface())
            setProgressViewOffset(false, dp(64), dp(120))
            setOnChildScrollUpCallback { _, _ -> webView.canScrollVertically(-1) }
            setOnRefreshListener { webView.reload() }
        }
        swipeRefresh.addView(webView, -1, -1)
        root.addView(swipeRefresh, FrameLayout.LayoutParams(-1, -1))
        homeScreen = buildHomeScreen()
        root.addView(homeScreen, FrameLayout.LayoutParams(-1, -1))

        scrim = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            alpha = 0f
            visibility = View.GONE
            setOnClickListener { closeDrawer() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        drawer = buildDrawer()
        val screenWidthDp = resources.configuration.screenWidthDp.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        drawerWidthPx = dp(WindowLayout.drawerWidthDp(screenWidthDp))
        val drawerParams = FrameLayout.LayoutParams(drawerWidthPx, -1, Gravity.START)
        root.addView(drawer, drawerParams)
        drawer.translationX = -drawerWidthPx.toFloat()
        drawer.isClickable = true
        drawer.isFocusable = true
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
                if (!startupDrawRecorded && launchStartedElapsedMs > 0L) {
                    startupDrawRecorded = true
                    prefs.edit().putLong(
                        "diagnostics_cold_start_ready_ms",
                        (android.os.SystemClock.elapsedRealtime() - launchStartedElapsedMs).coerceAtLeast(0L)
                    ).putLong("diagnostics_cold_start_recorded_at", System.currentTimeMillis()).apply()
                }
                return true
            }
        })
        setContentView(root)
    }

    private fun showWebViewDiagnostics() {
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
        } else null
        val memoryInfo = android.os.Debug.MemoryInfo()
        runCatching { android.os.Debug.getMemoryInfo(memoryInfo) }
        val runtime = Runtime.getRuntime()
        val usedHeapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val pssMb = memoryInfo.totalPss / 1024
        val bfcacheSupported = WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)
        val rendererRestarts = prefs.getInt("diagnostics_renderer_restarts", 0)
        val lastLoad = prefs.getLong("diagnostics_last_load_ms", -1L)
        val gpuMode = if (::webView.isInitialized && webView.layerType == View.LAYER_TYPE_HARDWARE) {
            "Аппаратный слой WebView"
        } else {
            "Стандартная отрисовка Android"
        }
        val report = TextView(this).apply {
            textSize = 14f
            setTextColor(foreground())
            setPadding(dp(20), dp(12), dp(20), dp(12))
            text = buildString {
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Устройство: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("WebView: ${packageInfo?.versionName ?: "недоступно"}")
                appendLine("Пакет движка: ${packageInfo?.packageName ?: "не определён"}")
                appendLine("Рендеринг: Chromium Blink")
                appendLine("GPU: $gpuMode")
                appendLine("BackForwardCache: ${if (bfcacheSupported) "поддерживается" else "не поддерживается"}")
                appendLine("Память процесса (PSS): ${pssMb} МБ")
                appendLine("Heap приложения: ${usedHeapMb} МБ")
                appendLine("Запуск до первого кадра: ${prefs.getLong("diagnostics_cold_start_ready_ms", -1L).let { if (it < 0) "нет данных" else "$it мс" }}")
                appendLine("Возврат из фона до кадра: ${prefs.getLong("diagnostics_warm_resume_ms", -1L).let { if (it < 0) "нет данных" else "$it мс" }}")
                appendLine("Последняя загрузка: ${if (lastLoad >= 0) "$lastLoad мс" else "пока нет данных"}")
                appendLine("Navigation Timing — DNS / Connect / TTFB: " +
                    listOf("dns", "connect", "ttfb").joinToString(" / ") { formatNavigationMetric(it) })
                appendLine("DOM Interactive / DOMContentLoaded / Load: " +
                    listOf("dom_interactive", "dom_content_loaded", "load").joinToString(" / ") { formatNavigationMetric(it) })
                appendLine("Размер передачи документа: ${prefs.getLong("diagnostics_nav_transfer_bytes", -1L).let { if (it < 0) "нет данных" else "$it байт" }}")
                appendLine("Перезапуски Renderer: $rendererRestarts")
                appendLine("Зависания Renderer: ${prefs.getInt("diagnostics_renderer_unresponsive_count", 0)}; восстановлено: ${prefs.getInt("diagnostics_renderer_recovered_count", 0)}")
                appendLine("Состояние Renderer: ${if (prefs.getBoolean("diagnostics_renderer_currently_unresponsive", false)) "не отвечает" else "отвечает / нет данных"}")
                appendLine("События нехватки памяти: ${prefs.getInt("diagnostics_memory_pressure_events", 0)}")
                appendLine("Очистки кэша памяти WebView: ${prefs.getInt("diagnostics_webview_cache_trims", 0)}")
                appendLine("Последний уровень trim: ${prefs.getInt("diagnostics_last_memory_trim_level", -1).let { if (it < 0) "нет данных" else it.toString() }}")
                appendLine()
                append("DNS-проверка сервисов: выполняется…")
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Диагностика AI Web")
            .setView(ScrollView(this).apply { addView(report) })
            .setPositiveButton("Закрыть", null)
            .create()
        dialog.setOnDismissListener { stopFramePacingProbe() }
        dialog.show()
        startFramePacingProbe(report, dialog)
        val hosts = listOf(
            "ChatGPT" to "chatgpt.com",
            "Google AI" to "www.google.com",
            "DeepSeek" to "chat.deepseek.com",
            "Grok" to "grok.com"
        )
        dnsWarmupExecutor.execute {
            val results = hosts.map { (name, host) ->
                val resolved = runCatching { InetAddress.getAllByName(host).isNotEmpty() }.getOrDefault(false)
                "$name: ${if (resolved) "DNS OK" else "DNS ошибка"}"
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed && dialog.isShowing) {
                    report.append("\n" + results.joinToString("\n"))
                    report.append("\n\nDNS проверяет только разрешение имени; доступность сайта и авторизацию не подтверждает.")
                }
            }
        }
    }

    /**
     * Samples Android UI frame callbacks for ten seconds while diagnostics is open.
     * This measures app/UI frame pacing, not Chromium's independent renderer FPS.
     */
    private fun startFramePacingProbe(report: TextView, dialog: AlertDialog) {
        stopFramePacingProbe()
        frameProbeIntervalsNanos.clear()
        frameProbeStartNanos = 0L
        frameProbeLastNanos = 0L
        frameProbeReport = report
        frameProbeDialog = dialog
        frameProbeActive = true
        report.append("\n\nКадры интерфейса: измерение 10 секунд…")
        Choreographer.getInstance().postFrameCallback(frameProbeCallback)
    }

    private fun finishFramePacingProbe() {
        frameProbeActive = false
        val refreshRateHz = runCatching { windowManager.defaultDisplay.refreshRate }.getOrDefault(60f)
        val summary = PerformanceMetrics.summarizeFrameIntervals(frameProbeIntervalsNanos, refreshRateHz)
        val message = if (summary == null) {
            "Кадры интерфейса: недостаточно данных."
        } else {
            prefs.edit()
                .putInt("diagnostics_frame_samples", summary.sampleCount)
                .putFloat("diagnostics_frame_refresh_rate_hz", summary.refreshRateHz)
                .putFloat("diagnostics_frame_budget_ms", summary.frameBudgetMs.toFloat())
                .putFloat("diagnostics_frame_avg_ms", summary.averageFrameMs.toFloat())
                .putFloat("diagnostics_frame_p95_ms", summary.p95FrameMs.toFloat())
                .putFloat("diagnostics_frame_fps", summary.estimatedFps.toFloat())
                .putInt("diagnostics_frame_over_budget", summary.overBudgetFrames)
                .putInt("diagnostics_frame_severe_jank", summary.severeJankFrames)
                .putLong("diagnostics_frame_measured_at", System.currentTimeMillis())
                .apply()
            buildString {
                appendLine("Кадры интерфейса (10 сек):")
                appendLine("Средний интервал: ${"%.2f".format(java.util.Locale.US, summary.averageFrameMs)} мс")
                appendLine("95-й перцентиль: ${"%.2f".format(java.util.Locale.US, summary.p95FrameMs)} мс")
                appendLine("Оценка частоты: ${"%.1f".format(java.util.Locale.US, summary.estimatedFps)} FPS")
                appendLine("Частота экрана: ${"%.0f".format(java.util.Locale.US, summary.refreshRateHz)} Гц")
                appendLine("Интервалы >${"%.2f".format(java.util.Locale.US, summary.frameBudgetMs)} мс (бюджет кадра): ${summary.overBudgetFrames}")
                append("Интервалы >${"%.2f".format(java.util.Locale.US, summary.frameBudgetMs * 2.0)} мс (двойной бюджет): ${summary.severeJankFrames}")
            }
        }
        if (frameProbeDialog?.isShowing == true) frameProbeReport?.append("\n\n$message")
        frameProbeReport = null
        frameProbeDialog = null
    }

    private fun stopFramePacingProbe() {
        if (frameProbeActive) Choreographer.getInstance().removeFrameCallback(frameProbeCallback)
        frameProbeActive = false
        frameProbeReport = null
        frameProbeDialog = null
    }

    /**
     * Persist numeric Navigation Timing API values locally; no page content or URLs are collected.
     */
    private fun captureNavigationTiming(view: WebView) {
        view.evaluateJavascript(NAVIGATION_TIMING_SCRIPT) { raw ->
            if (isFinishing || isDestroyed || raw.isNullOrBlank() || raw == "null") return@evaluateJavascript
            val encoded = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
            val timing = runCatching { JSONObject(encoded) }.getOrNull() ?: return@evaluateJavascript
            val editor = prefs.edit()
            fun putMetric(name: String, key: String) {
                val value = timing.optDouble(name, -1.0)
                if (value.isFinite() && value >= 0.0) editor.putFloat("diagnostics_nav_$key", value.toFloat())
            }
            putMetric("dns", "dns_ms")
            putMetric("connect", "connect_ms")
            putMetric("ttfb", "ttfb_ms")
            putMetric("domInteractive", "dom_interactive_ms")
            putMetric("domContentLoaded", "dom_content_loaded_ms")
            putMetric("load", "load_ms")
            val transfer = timing.optDouble("transferSize", -1.0)
            if (transfer >= 0.0 && transfer <= Long.MAX_VALUE.toDouble()) {
                editor.putLong("diagnostics_nav_transfer_bytes", transfer.toLong())
            }
            editor.putLong("diagnostics_nav_timing_recorded_at", System.currentTimeMillis()).apply()
        }
    }

    private fun formatNavigationMetric(name: String): String {
        val value = prefs.getFloat("diagnostics_nav_${name}_ms", -1f)
        return if (value < 0f) "—" else "${"%.0f".format(java.util.Locale.US, value)} мс"
    }

    private fun enableBackForwardCacheIfSupported(target: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            runCatching {
                WebSettingsCompat.setBackForwardCacheEnabled(target.settings, true)
            }
        }
    }

    /**
     * Rebuild the WebView after Chromium's isolated renderer is killed or crashes.
     * A terminated WebView instance is never reused.
     */
    private fun recoverFromRendererTermination(terminatedView: WebView) {
        // A stale or duplicate termination callback must not destroy the replacement WebView
        // or increment diagnostics more than once for the same renderer failure.
        if (terminatedView !== webView) return

        // A terminated renderer cannot deliver the matching responsive callback.
        // Reset the tracker and ignore any late callbacks from the replaced WebView.
        rendererResponsivenessTracker.reset()
        prefs.edit()
            .putInt("diagnostics_renderer_restarts", prefs.getInt("diagnostics_renderer_restarts", 0) + 1)
            .putBoolean("diagnostics_renderer_currently_unresponsive", false)
            .apply()
        val restoreUrl = currentPageUrl ?: terminatedView.url
        val returnToHome = homeScreen?.visibility == View.VISIBLE || restoreUrl.isNullOrBlank()
        (terminatedView.parent as? ViewGroup)?.removeView(terminatedView)
        terminatedView.destroy()
        if (isFinishing || isDestroyed) return

        currentPageUrl = null
        buildInterface()
        if (returnToHome) {
            showHomeScreen()
        } else {
            hideHomeScreen()
            webView.loadUrl(restoreUrl!!)
        }
        Toast.makeText(this, "WebView восстановлен после сбоя движка", Toast.LENGTH_SHORT).show()
    }

    /**
     * Draws the app background behind system bars while keeping all interactive
     * content inside the safe area. The IME is included so bottom controls remain
     * reachable when the keyboard is open. Older Android versions keep decor fitting.
     */
    private fun configureWindowInsets(target: View, background: Int) {
        window.decorView.systemUiVisibility = if (isDark()) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }

            val initialLeft = target.paddingLeft
            val initialTop = target.paddingTop
            val initialRight = target.paddingRight
            val initialBottom = target.paddingBottom
            target.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(
                    initialLeft + safe.left,
                    initialTop + safe.top,
                    initialRight + safe.right,
                    initialBottom + max(safe.bottom, ime.bottom)
                )
                insets
            }
            target.requestApplyInsets()
        } else {
            window.statusBarColor = background
            window.navigationBarColor = background
        }
    }

    private fun buildHomeScreen(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(28), dp(24), dp(28))
            setBackgroundColor(pageBackground())
        }
        page.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_aiweb)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "AI Web"
        }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { bottomMargin = dp(18) })
        page.addView(TextView(this).apply {
            text = "AI Web"
            textSize = 30f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
            gravity = Gravity.CENTER
        })
        page.addView(TextView(this).apply {
            text = "Выберите AI-сервис"
            textSize = 14f
            setTextColor(muted())
            gravity = Gravity.CENTER
            setPadding(0, dp(7), 0, dp(28))
        })
        val services = listOf(
            Triple(R.drawable.ic_brand_chatgpt, "ChatGPT", homeUrl),
            Triple(R.drawable.ic_brand_google, "Google AI", googleAiModeUrl),
            Triple(R.drawable.ic_brand_deepseek, "DeepSeek", "https://chat.deepseek.com/"),
            Triple(R.drawable.ic_brand_grok, "Grok", "https://grok.com/")
        )
        services.forEach { (icon, title, url) ->
            addHomeServiceCard(page, title, url, iconRes = icon)
        }
        readCustomServices().forEach { service ->
            addHomeServiceCard(page, service.optString("name"), service.optString("url"),
                iconFile = service.optString("icon").takeIf { it.isNotBlank() })
        }
        return ScrollView(this).apply {
            isFillViewport = true
            addView(page, ViewGroup.LayoutParams(-1, -2))
            setBackgroundColor(pageBackground())
        }
    }

    private fun showHomeScreen() {
        closeDrawer()
        currentPageUrl = null
        if (!::webView.isInitialized || homeScreen == null) return
        swipeRefresh.visibility = View.GONE
        homeScreen?.visibility = View.VISIBLE
    }

    private fun hideHomeScreen() {
        homeScreen?.visibility = View.GONE
        if (::swipeRefresh.isInitialized) swipeRefresh.visibility = View.VISIBLE
    }

    private fun buildDrawer(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(26), dp(18), dp(16))
            setBackgroundColor(pageBackground())
            elevation = dp(18).toFloat()
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        drawerContent(scroll, mainDrawerContent())
        return panel
    }

    private fun mainDrawerContent(): LinearLayout {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(5), dp(20))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_aiweb)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "AI Web"
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            addView(TextView(this@MainActivity).apply {
                text = "AI Web"; textSize = 24f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(foreground()); setPadding(dp(12), dp(2), 0, dp(2))
            })
        })
        content.addView(label("ИИ-СЕРВИСЫ"))
        content.addView(brandNavItem(R.drawable.ic_brand_chatgpt, "ChatGPT", "chatgpt.com") { navigate(homeUrl) })
        content.addView(brandNavItem(R.drawable.ic_brand_google, "Google AI", "google.com/ai") { navigate(googleAiModeUrl) })
        content.addView(brandNavItem(R.drawable.ic_brand_deepseek, "DeepSeek", "chat.deepseek.com") { navigate("https://chat.deepseek.com/") })
        content.addView(brandNavItem(R.drawable.ic_brand_grok, "Grok", "grok.com") { navigate("https://grok.com/") })

        content.addView(label("МОИ ИИ"))
        content.addView(navItem("◉", "Мои ИИ", "Выбор сервиса и управление своими ИИ") {
            showMyAiInDrawer()
        })

        content.addView(label("ИЗБРАННОЕ"))
        content.addView(navItem(if (isBookmarked()) "★" else "☆",
            if (isBookmarked()) "Убрать из избранного" else "Добавить в избранное",
            "Сохранить открытую страницу") { addBookmark() })
        content.addView(navItem("★", "Избранное", "${readBookmarks().size} сохранённых страниц") {
            showBookmarksInDrawer()
        })

        content.addView(label("ЗАГРУЗКИ"))
        content.addView(navItem("↓", "Загрузки", "Файлы, сохранённые на устройстве") {
            showDownloadsInDrawer()
        })
        content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        content.addView(navItem("⚙", "Настройки", "Внешний вид и оформление") { showSettingsInDrawer() })
        return content
    }

    private fun showMyAiInDrawer() {
        val scroll = drawer.getChildAt(0) as? ScrollView ?: return
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navItem("‹", "Назад", "Главное меню") {
            drawerContent(scroll, mainDrawerContent())
        })
        content.addView(TextView(this).apply {
            text = "Мои ИИ"
            textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
            setPadding(dp(4), dp(16), dp(4), dp(12))
        })
        content.addView(navItem("⌂", "Выбор сервиса", "Открыть стартовую страницу с ИИ-сервисами") {
            closeDrawer()
            showHomeScreen()
        })
        content.addView(navItem("＋", "Добавить свой ИИ", "Название, адрес сайта и иконка") {
            showAddCustomServiceDialog()
        })
        val services = readCustomServices()
        if (services.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "Здесь появятся добавленные тобой ИИ-сервисы."
                textSize = 13f
                setTextColor(muted())
                setPadding(dp(8), dp(12), dp(8), dp(12))
            })
        } else {
            services.forEach { service -> content.addView(customServiceManageItem(service)) }
        }
        drawerContent(scroll, content)
    }

    private fun drawerContent(scroll: ScrollView, content: View) {
        scroll.removeAllViews()
        scroll.addView(content)
    }

    private fun showSettingsInDrawer() {
        val scroll = drawer.getChildAt(0) as? ScrollView ?: return
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navItem("‹", "Назад", "Главное меню") { drawerContent(scroll, mainDrawerContent()) })
        content.addView(TextView(this).apply {
            text = "Настройки"; textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground()); setPadding(dp(4), dp(16), dp(4), dp(16))
        })
        content.addView(sectionTitle("ВНЕШНИЙ ВИД"))
        content.addView(label("ТЕМА"))
        content.addView(themeOption("OLED black", "Чёрный фон, белые элементы", "oled"))
        content.addView(themeOption("White", "Светлая тема", "white"))
        content.addView(themeOption("Monet", "Цвета Android", "monet"))
        content.addView(label("ЦВЕТ АКЦЕНТА"))
        content.addView(accentPalette())

        content.addView(sectionTitle("МОИ ИИ-СЕРВИСЫ"))
        content.addView(navItem("＋", "Добавить свой ИИ", "Название, адрес сайта и оригинальная иконка") { showAddCustomServiceDialog() })
        readCustomServices().forEach { service -> content.addView(customServiceManageItem(service)) }

        content.addView(sectionTitle("РЕЗЕРВНОЕ КОПИРОВАНИЕ"))
        content.addView(navItem("↑", "Создать резервную копию", "Сохранить настройки и избранное в JSON-файл") {
            exportBackup()
        })
        content.addView(navItem("↓", "Восстановить из копии", "Импортировать ранее сохранённые настройки") {
            importBackup()
        })

        content.addView(sectionTitle("БРАУЗЕР"))
        content.addView(navItem("ⓘ", "Диагностика WebView", "Версия Chromium, Renderer, память и DNS сервисов") {
            showWebViewDiagnostics()
        })
        content.addView(settingToggle(
            "Принудительный GPU-слой WebView",
            "Включено — аппаратный слой; выключено — стандартная отрисовка Android",
            "webview_hardware",
            true
        ) { enabled ->
            webView.setLayerType(
                if (enabled) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE,
                null
            )
        })
        content.addView(settingToggle(
            "Предзагрузка страниц",
            "Лёгкая DNS-подготовка без открытия соединений",
            "webview_preload",
            true
        ) { enabled ->
            if (enabled) warmProviderDns()
        })
        content.addView(navItem("⌫", "Очистка кэша", "Удалить временные файлы WebView") {
            webView.clearCache(true)
            Toast.makeText(this, "Кэш WebView очищен", Toast.LENGTH_SHORT).show()
        })
        content.addView(navItem("◉", "Очистка cookies", "Удалить cookies и завершить сеансы сайтов") {
            AlertDialog.Builder(this)
                .setTitle("Очистить cookies?")
                .setMessage("Вы выйдете из аккаунтов на сайтах. Продолжить?")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ ->
                    CookieManager.getInstance().removeAllCookies {
                        CookieManager.getInstance().flush()
                        runOnUiThread {
                            Toast.makeText(this, "Cookies очищены", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .show()
        })

        content.addView(View(this), LinearLayout.LayoutParams(1, dp(22)))
        content.addView(View(this).apply {
            setBackgroundColor(muted().withAlpha(65))
        }, LinearLayout.LayoutParams(-1, dp(1)))
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(14), dp(4), dp(10))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_aiweb)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "AI Web"
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(TextView(this@MainActivity).apply {
                    text = "AI Web"
                    textSize = 13f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(foreground())
                })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@MainActivity).apply {
                        text = "Версия ${appVersion()}"
                        textSize = 11f
                        setTextColor(muted())
                    })
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_github)
                        setColorFilter(foreground())
                        contentDescription = "Открыть проект AI Web на GitHub"
                        isClickable = true
                        isFocusable = true
                        setPadding(dp(8), dp(2), dp(4), dp(2))
                        setOnClickListener {
                            openExternalLink(Uri.parse("https://github.com/Sargarus666/AI-Web"))
                        }
                    }, LinearLayout.LayoutParams(dp(32), dp(28)))
                })
            })
        })
        drawerContent(scroll, content)
    }

    private fun settingToggle(
        title: String,
        description: String,
        key: String,
        defaultValue: Boolean,
        onChanged: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(8), dp(9))
            setBackgroundColor(if (theme == "oled") Color.BLACK else surface())
        }
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(TextView(this).apply {
            text = title
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
        })
        copy.addView(TextView(this).apply {
            text = description
            textSize = 11f
            setTextColor(muted())
        })
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(android.widget.Switch(this).apply {
            isChecked = prefs.getBoolean(key, defaultValue)
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean(key, enabled).apply()
                onChanged(enabled)
            }
        })
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        }
        return row
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (_: Exception) {
        "1.0"
    }

    private fun isBookmarked(): Boolean {
        val url = webView.url ?: return false
        return readBookmarks().any { it.optString("url") == url }
    }

    private fun readBookmarks(): MutableList<JSONObject> {
        return runCatching {
            val array = JSONArray(prefs.getString(bookmarksKey, "[]") ?: "[]")
            MutableList(array.length()) { array.getJSONObject(it) }
                .filter { WebSecurityPolicy.isSafeBookmarkUrl(it.optString("url")) }
                .take(500)
                .toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun saveBookmarks(items: List<JSONObject>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        prefs.edit().putString(bookmarksKey, array.toString()).apply()
    }

    private fun addBookmark() {
        val url = webView.url
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "Сначала откройте страницу", Toast.LENGTH_SHORT).show()
            return
        }
        val items = readBookmarks()
        if (items.removeAll { it.optString("url") == url }) {
            saveBookmarks(items)
            Toast.makeText(this, "Удалено из избранного", Toast.LENGTH_SHORT).show()
        } else {
            val title = webView.title?.takeIf { it.isNotBlank() } ?: Uri.parse(url).host.orEmpty()
            items.add(0, JSONObject().put("title", title).put("url", url))
            saveBookmarks(items)
            Toast.makeText(this, "Добавлено в избранное", Toast.LENGTH_SHORT).show()
        }
        val scroll = drawer.getChildAt(0) as? ScrollView
        if (scroll != null) drawerContent(scroll, mainDrawerContent())
    }

    private fun showBookmarksInDrawer() {
        val scroll = drawer.getChildAt(0) as? ScrollView ?: return
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navItem("‹", "Назад", "Главное меню") { drawerContent(scroll, mainDrawerContent()) })
        content.addView(TextView(this).apply {
            text = "Избранное"; textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground()); setPadding(dp(4), dp(16), dp(4), dp(12))
        })
        val items = readBookmarks()
        if (items.isEmpty()) content.addView(TextView(this).apply {
            text = "Здесь будут сохранённые страницы. Добавляйте их через пункт «Добавить в избранное»."
            textSize = 14f; setTextColor(muted()); setPadding(dp(5), dp(12), dp(5), dp(12))
        })
        items.forEach { item ->
            val url = item.optString("url")
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(navItem("★", item.optString("title", url), Uri.parse(url).host ?: url) {
                closeDrawer(); webView.loadUrl(url)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "×"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(muted())
                setOnClickListener {
                    val updated = readBookmarks()
                    updated.removeAll { it.optString("url") == url }
                    saveBookmarks(updated)
                    showBookmarksInDrawer()
                }
            }, LinearLayout.LayoutParams(dp(40), dp(54)))
            content.addView(row)
        }
        if (items.isNotEmpty()) content.addView(navItem("⌫", "Очистить избранное", "Удалить все сохранённые страницы") {
            saveBookmarks(emptyList()); showBookmarksInDrawer()
        })
        drawerContent(scroll, content)
    }

    private fun showDownloadsInDrawer() {
        val scroll = drawer.getChildAt(0) as? ScrollView ?: return
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        data class DownloadEntry(val title: String, val statusText: String, val uri: Uri?, val mime: String, val downloadId: Long? = null)
        val entries = mutableListOf<DownloadEntry>()

        // Downloads started by AI Web itself.
        manager.query(DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or
                DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_SUCCESSFUL or DownloadManager.STATUS_FAILED
        ))?.use {
            val idCol = it.getColumnIndex(DownloadManager.COLUMN_ID)
            val titleCol = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val statusCol = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val doneCol = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (it.moveToNext()) {
                val id = it.getLong(idCol)
                val status = it.getInt(statusCol)
                val done = if (doneCol >= 0) it.getLong(doneCol) else 0L
                val total = if (totalCol >= 0) it.getLong(totalCol) else -1L
                val progress = if (total > 0) "${((done * 100) / total).coerceIn(0, 100)}%" else ""
                val label = when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Загружено · нажмите, чтобы открыть"
                    DownloadManager.STATUS_FAILED -> "Ошибка загрузки"
                    DownloadManager.STATUS_PAUSED -> "Приостановлено"
                    else -> "Загрузка · $progress"
                }
                entries.add(DownloadEntry(
                    (it.getString(titleCol) ?: "Файл"), label,
                    manager.getUriForDownloadedFile(id),
                    manager.getMimeTypeForDownloadedFile(id)
                        ?: getMimeTypeFromName(it.getString(titleCol) ?: "Файл"), id
                ))
            }
        }

        // Also list files downloaded by other apps into Android's shared Downloads folder.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE, MediaStore.Downloads.RELATIVE_PATH
            )
            contentResolver.query(collection, projection, null, null, MediaStore.Downloads.DATE_ADDED + " DESC")?.use { files ->
                val idCol = files.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = files.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val mimeCol = files.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                val pathCol = files.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
                while (files.moveToNext()) {
                    val relativePath = files.getString(pathCol).orEmpty()
                    if (!relativePath.startsWith(Environment.DIRECTORY_DOWNLOADS)) continue
                    val name = files.getString(nameCol) ?: "Файл"
                    if (entries.any { it.title == name }) continue
                    val mime = files.getString(mimeCol) ?: getMimeTypeFromName(name)
                    val uri = Uri.withAppendedPath(collection, files.getLong(idCol).toString())
                    entries.add(DownloadEntry(name, "Папка «Загрузки» · нажмите, чтобы открыть", uri, mime))
                }
            }
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navItem("‹", "Назад", "Главное меню") { drawerContent(scroll, mainDrawerContent()) })
        content.addView(TextView(this).apply {
            text = "Скачанные файлы"; textSize = 25f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground()); setPadding(dp(4), dp(16), dp(4), dp(12))
        })
        if (entries.isEmpty()) content.addView(TextView(this).apply {
            text = "В папке «Загрузки» пока нет файлов."
            textSize = 14f; setTextColor(muted()); setPadding(dp(5), dp(12), dp(5), dp(12))
        })
        entries.forEach { entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val fileItem = navItem(
                if (entry.title.endsWith(".apk", true)) "▣" else "↓",
                entry.title,
                entry.statusText
            ) { openDownloadedFile(entry.uri, entry.mime, entry.title) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
            }
            row.addView(fileItem)
            val menuButton = TextView(this).apply {
                text = "⋮"
                textSize = 25f
                gravity = Gravity.CENTER
                setTextColor(foreground())
                contentDescription = "Действия с файлом: ${entry.title}"
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(54))
            }
            fun showFileMenu(anchor: View) {
                val popup = android.widget.PopupMenu(this@MainActivity, anchor)
                val isApk = entry.title.endsWith(".apk", true)
                popup.menu.add(if (isApk) "Установить APK" else "Открыть")
                popup.menu.add("Поделиться")
                popup.menu.add("Удалить")
                popup.setOnMenuItemClickListener { item ->
                    when (item.title.toString()) {
                        "Установить APK", "Открыть" -> {
                            openDownloadedFile(entry.uri, entry.mime, entry.title)
                            true
                        }
                        "Поделиться" -> {
                            val uri = entry.uri
                            if (uri == null) {
                                Toast.makeText(this@MainActivity, "Файл ещё не готов", Toast.LENGTH_SHORT).show()
                            } else {
                                try {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = entry.mime
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        clipData = android.content.ClipData.newUri(contentResolver, entry.title, uri)
                                    }
                                    startActivity(Intent.createChooser(share, "Поделиться файлом"))
                                } catch (_: Exception) {
                                    Toast.makeText(this@MainActivity, "Не удалось поделиться файлом", Toast.LENGTH_SHORT).show()
                                }
                            }
                            true
                        }
                        "Удалить" -> {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Удалить файл?")
                                .setMessage(entry.title)
                                .setNegativeButton("Отмена", null)
                                .setPositiveButton("Удалить") { _, _ ->
                                    try {
                                        if (entry.downloadId != null) manager.remove(entry.downloadId)
                                        else if (entry.uri != null) contentResolver.delete(entry.uri, null, null)
                                        showDownloadsInDrawer()
                                    } catch (_: Exception) {
                                        Toast.makeText(this@MainActivity, "Не удалось удалить файл", Toast.LENGTH_SHORT).show()
                                    }
                                }.show()
                            true
                        }
                        else -> false
                    }
                }
                popup.show()
            }
            menuButton.setOnClickListener { showFileMenu(menuButton) }
            fileItem.setOnLongClickListener {
                showFileMenu(fileItem)
                true
            }
            row.addView(menuButton)
            content.addView(row)
        }
        drawerContent(scroll, content)
    }

    private fun getMimeTypeFromName(name: String): String =
        if (name.endsWith(".apk", true)) "application/vnd.android.package-archive"
        else android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"

    private fun openDownloadedFile(uri: Uri?, mime: String, fileName: String = "") {
        if (uri == null) {
            Toast.makeText(this, "Файл ещё не готов", Toast.LENGTH_SHORT).show()
            return
        }
        if (fileName.endsWith(".apk", true) || mime == "application/vnd.android.package-archive") {
            installDownloadedApk(uri)
            return
        }
        try {
            val resolvedMime = contentResolver.getType(uri)
                ?.takeIf { it.contains("/") && !it.endsWith("/*") }
                ?: mime.takeIf { it.contains("/") && !it.endsWith("/*") }
                ?: getMimeTypeFromName(fileName)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(contentResolver, "Скачанный файл", uri)
            }
            startActivity(Intent.createChooser(viewIntent, "Открыть файл"))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Нет приложения для открытия этого типа файла", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть файл", Toast.LENGTH_LONG).show()
        }
    }

    private fun installDownloadedApk(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Разрешить установку APK")
                .setMessage("Android запрещает установку приложений из AI Web. Разреши установку из этого источника в системных настройках, затем нажми на APK ещё раз.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Настройки") { _, _ ->
                    try {
                        startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        ))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Открой настройки «Установка неизвестных приложений» для AI Web", Toast.LENGTH_LONG).show()
                    }
                }
                .show()
            return
        }
        try {
            val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(contentResolver, "APK", uri)
            }
            startActivity(installIntent)
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Не найден системный установщик пакетов", Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, "Android не разрешил установку. Проверь разрешение для AI Web.", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось запустить установку APK", Toast.LENGTH_LONG).show()
        }
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 10f
        letterSpacing = 0.12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(muted())
        setPadding(dp(5), dp(24), dp(5), dp(8))
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        letterSpacing = 0.14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(accent)
        setPadding(dp(5), dp(28), dp(5), dp(5))
    }

    private fun brandNavItem(iconRes: Int, title: String, subtitle: String, action: () -> Unit): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        item.addView(ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(foreground())
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = title
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            setMargins(0, 0, dp(10), 0)
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title; textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
        })
        texts.addView(TextView(this).apply { text = subtitle; textSize = 11f; setTextColor(muted()) })
        item.addView(texts)
        item.layoutParams = LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(1) }
        return item
    }

    private fun navItem(icon: String, title: String, subtitle: String, action: () -> Unit): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val symbol = TextView(this).apply {
            text = icon
            textSize = 21f
            setTextColor(accent)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        texts.addView(TextView(this).apply {
            text = title; textSize = 14f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setTextColor(foreground())
        })
        texts.addView(TextView(this).apply { text = subtitle; textSize = 11f; setTextColor(muted()) })
        item.addView(symbol)
        item.addView(texts)
        val lp = LinearLayout.LayoutParams(-1, dp(54))
        lp.bottomMargin = dp(1)
        item.layoutParams = lp
        return item
    }

    private fun themeOption(title: String, description: String, value: String): View {
        val selected = theme == value
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(12), dp(10))
            setBackgroundColor(if (theme == "oled") Color.BLACK else if (selected) accent.withAlpha(38) else surface())
            setOnClickListener {
                prefs.edit().putString("theme", value).apply()
                recreate()
            }
        }
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(TextView(this).apply {
            text = title; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(foreground())
        })
        copy.addView(TextView(this).apply { text = description; textSize = 11f; setTextColor(muted()) })
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = if (selected) "●" else "○"; textSize = 20f; setTextColor(accent)
        })
        val lp = LinearLayout.LayoutParams(-1, dp(58))
        lp.bottomMargin = dp(7)
        row.layoutParams = lp
        return row
    }

    private fun accentPalette(): View {
        val colors = listOf("#8AB4F8", "#D0BCFF", "#F2B8B5", "#A8DAB5", "#FDD663", "#FFB86B")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), dp(10), dp(7), dp(10))
            setBackgroundColor(if (theme == "oled") Color.BLACK else surface())
        }
        colors.forEach { hex ->
            val color = Color.parseColor(hex)
            val dot = TextView(this).apply {
                text = if (prefs.getString("accent", "system") == hex) "✓" else ""
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                background = rounded(color, dp(50), if (prefs.getString("accent", "system") == hex) dp(3) else 0, Color.WHITE, Color.WHITE)
                setOnClickListener { prefs.edit().putString("accent", hex).apply(); recreate() }
                contentDescription = "Цвет акцента $hex"
            }
            val lp = LinearLayout.LayoutParams(0, dp(34), 1f)
            lp.leftMargin = dp(3); lp.rightMargin = dp(3)
            row.addView(dot, lp)
        }
        return row
    }

    private val drawerInterpolator by lazy { DecelerateInterpolator(1.7f) }

    private fun openDrawer() {
        if (!::drawer.isInitialized || drawerOpen) return
        drawerOpen = true
        drawer.animate().cancel()
        scrim.animate().cancel()
        scrim.visibility = View.VISIBLE
        scrim.animate()
            .alpha(1f)
            .setDuration(250)
            .setInterpolator(drawerInterpolator)
            .start()
        drawer.animate()
            .translationX(0f)
            .setDuration(280)
            .setInterpolator(drawerInterpolator)
            .start()
    }

    private fun closeDrawer() {
        if (!::drawer.isInitialized || !drawerOpen) return
        drawerOpen = false
        drawer.animate().cancel()
        scrim.animate().cancel()
        val width = if (drawer.width > 0) drawer.width.toFloat() else drawerWidthPx.toFloat()
        drawer.animate()
            .translationX(-width)
            .setDuration(240)
            .setInterpolator(drawerInterpolator)
            .withEndAction {
                if (!drawerOpen) {
                    scrim.visibility = View.GONE
                    scrim.alpha = 0f
                }
            }
            .start()
        scrim.animate()
            .alpha(0f)
            .setDuration(200)
            .setInterpolator(drawerInterpolator)
            .start()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edgeDownX = event.rawX
                edgeDownY = event.rawY
                trackingEdgeSwipe = !drawerOpen && event.rawX <= dp(28)
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - edgeDownX
                val dy = event.rawY - edgeDownY
                if (trackingEdgeSwipe && dx > dp(64) && kotlin.math.abs(dy) < dp(90)) {
                    openDrawer()
                }
                trackingEdgeSwipe = false
            }
            MotionEvent.ACTION_CANCEL -> trackingEdgeSwipe = false
        }
        return super.dispatchTouchEvent(event)
    }

    private fun navigate(url: String) {
        closeDrawer()
        webView.loadUrl(url)
    }

    private fun openExternalLink(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Native long-press menu for links and images inside WebView.
     * Image URLs are downloaded through DownloadManager so provider cookies
     * and the WebView user-agent can be reused.
     */
    private fun showWebContextMenu() {
        if (!::webView.isInitialized) return
        val hit = webView.hitTestResult ?: return
        val targetUrl = hit.extra?.trim()?.takeIf { it.isNotEmpty() } ?: return

        val isImage = hit.type == WebView.HitTestResult.IMAGE_TYPE ||
            hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        val isLink = hit.type == WebView.HitTestResult.ANCHOR_TYPE ||
            hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE

        if (!isImage && !isLink) return
        val validWebUrl = runCatching {
            val uri = Uri.parse(targetUrl)
            (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)

        val actions = mutableListOf<String>()
        if (isLink || isImage) actions.add("Копировать ссылку")
        if (isImage) actions.add("Сохранить изображение")
        if (actions.isEmpty()) return

        AlertDialog.Builder(this)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "Копировать ссылку" -> copyToClipboard(targetUrl)
                    "Сохранить изображение" -> {
                        if (!validWebUrl) {
                            Toast.makeText(this, "Сохранение доступно для обычных HTTP/HTTPS изображений", Toast.LENGTH_LONG).show()
                        } else {
                            enqueueDownload(
                                targetUrl,
                                webView.settings.userAgentString,
                                null,
                                "image/*"
                            )
                        }
                    }
                }
            }
            .show()
    }

    private fun copyToClipboard(value: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Ссылка", value))
        Toast.makeText(this, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
    }

    private fun enqueueDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        try {
            val uri = Uri.parse(url)
            val request = DownloadManager.Request(uri)
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                .substringAfterLast('/').ifBlank { "download" }
            val cookies = CookieManager.getInstance().getCookie(url)
            if (!cookies.isNullOrBlank()) request.addRequestHeader("Cookie", cookies)
            if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
            request.setTitle(fileName)
            request.setDescription("Загрузка из AI Web")
            request.setMimeType(mimeType ?: "application/octet-stream")
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "Загрузка началась: $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось начать загрузку: ${e.localizedMessage ?: "ошибка"}", Toast.LENGTH_LONG).show()
        }
    }

    private inner class DownloadBridge {
        @JavascriptInterface
        fun saveBlob(base64: String, fileName: String, mimeType: String) {
            // The bridge is visible to web frames, so accept writes only while a
            // supported AI provider is the top-level HTTPS page.
            if (!WebSecurityPolicy.isTrustedDownloadPage(currentPageUrl)) return
            if (base64.length > MAX_BLOB_BASE64_CHARS) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Файл слишком большой для сохранения через AI Web", Toast.LENGTH_LONG).show()
                }
                return
            }
            Thread {
                var savedUri: Uri? = null
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
                        .take(180).replace(Regex("[^a-zA-Z0-9._ -]"), "_").ifBlank { "download" }
                    val safeMime = mimeType.substringBefore(';').trim()
                        .takeIf { it.matches(Regex("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+")) }
                        ?: "application/octet-stream"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                            put(MediaStore.Downloads.MIME_TYPE, safeMime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        savedUri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("Не удалось создать файл")
                        contentResolver.openOutputStream(savedUri!!)?.use { it.write(bytes) }
                            ?: throw IllegalStateException("Не удалось записать файл")
                    } else {
                        // MediaStore.Downloads was introduced in API 29. On older
                        // Android versions use the app-specific Downloads directory
                        // rather than requesting broad legacy storage permissions.
                        val legacyDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                        if (!legacyDir.exists() && !legacyDir.mkdirs()) {
                            throw IllegalStateException("Не удалось создать папку загрузок")
                        }
                        java.io.File(legacyDir, safeName).outputStream().use { it.write(bytes) }
                    }
                    runOnUiThread { Toast.makeText(this@MainActivity, "Файл сохранён: $safeName", Toast.LENGTH_LONG).show() }
                } catch (e: Exception) {
                    savedUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                    runOnUiThread { Toast.makeText(this@MainActivity, "Ошибка сохранения: " + e.localizedMessage, Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null ||
            (data.data == null && data.clipData == null)) {
            if (requestCode == fileChooserRequest) {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = null
            }
            if (requestCode == customIconRequest) {
                pendingCustomName = null
                pendingCustomUrl = null
                pendingCustomExistingJson = null
            }
            return
        }
        val uri = data.data ?: data.clipData!!.getItemAt(0).uri
        when (requestCode) {
            fileChooserRequest -> {
                val callback = fileChooserCallback ?: return
                fileChooserCallback = null
                val clip = data.clipData
                val results = when {
                    clip != null -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                    else -> arrayOf(uri)
                }
                callback.onReceiveValue(results)
            }
            backupExportRequest -> writeBackup(uri)
            backupImportRequest -> readBackup(uri)
            customIconRequest -> {
                val existing = pendingCustomExistingJson?.let { runCatching { JSONObject(it) }.getOrNull() }
                saveCustomService(pendingCustomName.orEmpty(), pendingCustomUrl.orEmpty(), uri, existing)
                pendingCustomName = null
                pendingCustomUrl = null
                pendingCustomExistingJson = null
            }
        }
    }

    private fun readCustomServices(): MutableList<JSONObject> = runCatching {
        val array = JSONArray(prefs.getString(customServicesKey, "[]") ?: "[]")
        (0 until array.length()).map { array.getJSONObject(it) }
            .filter { it.optString("name").isNotBlank() && WebSecurityPolicy.isSafeBookmarkUrl(it.optString("url")) }.toMutableList()
    }.getOrDefault(mutableListOf())

    private fun saveCustomServices(items: List<JSONObject>) {
        prefs.edit().putString(customServicesKey, JSONArray(items).toString()).apply()
    }

    private fun addHomeServiceCard(page: LinearLayout, title: String, url: String, iconRes: Int? = null, iconFile: String? = null) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(13), dp(18), dp(13))
            background = rounded(surface(), dp(18), dp(1), muted().withAlpha(70))
            isClickable = true
            isFocusable = true
            setOnClickListener { hideHomeScreen(); webView.loadUrl(url) }
        }
        card.addView(ImageView(this).apply {
            if (iconRes != null) setImageResource(iconRes)
            else if (iconFile != null) setCustomServiceIcon(this, iconFile)
            if (iconRes != null) setColorFilter(foreground())
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = title
        }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(16) })
        card.addView(TextView(this).apply {
            text = title; textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(TextView(this).apply {
            text = "›"; textSize = 28f; setTextColor(muted())
        })
        page.addView(card, LinearLayout.LayoutParams(-1, dp(68)).apply { bottomMargin = dp(10) })
    }

    private fun customServiceNavItem(service: JSONObject): View {
        val name = service.optString("name")
        val url = service.optString("url")
        val iconName = service.optString("icon")
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
            isClickable = true
            isFocusable = true
            setOnClickListener { navigate(url) }
        }
        item.addView(ImageView(this).apply {
            if (iconName.isNotBlank()) setCustomServiceIcon(this, iconName)
            else {
                setImageResource(R.drawable.ic_aiweb)
                setColorFilter(foreground())
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(10) })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(TextView(this).apply {
            text = name; textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(foreground())
        })
        labels.addView(TextView(this).apply { text = Uri.parse(url).host ?: url; textSize = 11f; setTextColor(muted()) })
        item.addView(labels)
        item.layoutParams = LinearLayout.LayoutParams(-1, dp(54))
        return item
    }

    private fun customServiceManageItem(service: JSONObject): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(customServiceNavItem(service), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = "✎"; textSize = 21f; gravity = Gravity.CENTER; setTextColor(muted())
            setOnClickListener { showEditCustomServiceDialog(service) }
        }, LinearLayout.LayoutParams(dp(42), dp(52)))
        row.addView(TextView(this).apply {
            text = "×"; textSize = 23f; gravity = Gravity.CENTER; setTextColor(muted())
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Удалить " + service.optString("name") + "?")
                    .setMessage("Сервис исчезнет из бокового меню и с главного экрана.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        saveCustomServices(readCustomServices().filterNot { it.optString("id") == service.optString("id") })
                        service.optString("icon").takeIf { it.isNotBlank() }?.let { File(filesDir, "custom_ai_icons/$it").delete() }
                        refreshServiceViews()
                    }.show()
            }
        }, LinearLayout.LayoutParams(dp(42), dp(52)))
        return row
    }

    private fun refreshServiceViews() {
        if (::drawer.isInitialized) {
            val scroll = drawer.getChildAt(0) as? ScrollView
            if (scroll != null) drawerContent(scroll, mainDrawerContent())
        }
        if (::root.isInitialized && homeScreen != null) {
            val visibility = homeScreen?.visibility ?: View.VISIBLE
            root.removeView(homeScreen)
            homeScreen = buildHomeScreen()
            root.addView(homeScreen, FrameLayout.LayoutParams(-1, -1))
            homeScreen?.visibility = visibility
        }
    }

    private fun showAddCustomServiceDialog() = showCustomServiceDialog(null)
    private fun showEditCustomServiceDialog(service: JSONObject) = showCustomServiceDialog(service)

    private fun showCustomServiceDialog(existing: JSONObject?) {
        val nameInput = EditText(this).apply {
            hint = "Например, Claude"; setText(existing?.optString("name") ?: ""); setSingleLine(true)
        }
        val urlInput = EditText(this).apply {
            hint = "https://example.com"; setText(existing?.optString("url") ?: ""); setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), 0)
            addView(nameInput); addView(urlInput)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Добавить свой ИИ" else "Изменить ИИ-сервис")
            .setView(box).setNegativeButton("Отмена", null)
            .setNeutralButton("Выбрать иконку", null)
            .setPositiveButton(if (existing == null) "Добавить" else "Сохранить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val url = normalizeCustomServiceUrl(urlInput.text.toString().trim())
                if (name.isBlank() || url == null) {
                    Toast.makeText(this, "Сначала укажи название и корректный адрес сайта", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                pendingCustomName = name; pendingCustomUrl = url
                pendingCustomExistingJson = existing?.toString()
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "image/*" }
                startActivityForResult(intent, customIconRequest)
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val url = normalizeCustomServiceUrl(urlInput.text.toString().trim())
                if (name.isBlank() || url == null) {
                    Toast.makeText(this, "Укажи название и корректный адрес сайта", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                saveCustomService(name, url, null, existing)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun normalizeCustomServiceUrl(raw: String): String? {
        val candidate = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return null
        return candidate.takeIf { (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank() }
    }

    /**
     * Normalizes user-selected icons to PNG and removes a flat opaque border/background
     * sampled from the four corners. This prevents a white/black image rectangle from
     * being recolored together with the actual logo.
     */
    private fun readCustomIcon(uri: Uri): Bitmap {
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("Не удалось прочитать изображение")
        val maxSide = 256
        val scale = min(1f, maxSide.toFloat() / max(decoded.width, decoded.height).toFloat())
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1), true)
        } else decoded
        val bitmap = scaled.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Не удалось обработать изображение")
        if (bitmap !== decoded && bitmap !== scaled) decoded.recycle()
        val w = bitmap.width
        val h = bitmap.height
        if (w < 2 || h < 2) return bitmap

        val corners = intArrayOf(
            bitmap.getPixel(0, 0), bitmap.getPixel(w - 1, 0),
            bitmap.getPixel(0, h - 1), bitmap.getPixel(w - 1, h - 1)
        )
        val opaqueCorners = corners.all { Color.alpha(it) >= 240 }
        val avgR = corners.map { Color.red(it) }.average().toInt()
        val avgG = corners.map { Color.green(it) }.average().toInt()
        val avgB = corners.map { Color.blue(it) }.average().toInt()
        val cornerSpread = corners.maxOf { c ->
            kotlin.math.abs(Color.red(c) - avgR) +
                kotlin.math.abs(Color.green(c) - avgG) +
                kotlin.math.abs(Color.blue(c) - avgB)
        }

        // Only key out a clearly uniform, opaque corner color; leave photographs,
        // gradients and already-transparent logos untouched.
        if (opaqueCorners && cornerSpread <= 105) {
            val bg = Color.rgb(avgR, avgG, avgB)
            for (y in 0 until h) for (x in 0 until w) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) < 8) continue
                val distance = kotlin.math.abs(Color.red(pixel) - Color.red(bg)) +
                    kotlin.math.abs(Color.green(pixel) - Color.green(bg)) +
                    kotlin.math.abs(Color.blue(pixel) - Color.blue(bg))
                when {
                    distance <= 72 -> bitmap.setPixel(x, y, Color.TRANSPARENT)
                    distance < 150 -> {
                        val alpha = ((distance - 72) * 255 / 78).coerceIn(0, 255)
                        bitmap.setPixel(x, y, Color.argb(alpha, Color.red(pixel), Color.green(pixel), Color.blue(pixel)))
                    }
                }
            }
        }
        if (scaled !== decoded) scaled.recycle()
        if (decoded !== bitmap && decoded !== scaled) decoded.recycle()
        return bitmap
    }

    private fun setCustomServiceIcon(view: ImageView, iconName: String) {
        val file = File(filesDir, "custom_ai_icons/$iconName")
        val bitmap = if (file.isFile) runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() else null
        if (bitmap == null) {
            view.setImageResource(R.drawable.ic_aiweb)
            view.setColorFilter(foreground())
            return
        }
        view.setImageBitmap(bitmap)
        // Tint only images with transparency (the logo silhouette), never an opaque
        // rectangular background. Opaque artwork is preserved as selected.
        var hasTransparentPixel = false
        loop@ for (y in 0 until bitmap.height step 4) {
            for (x in 0 until bitmap.width step 4) {
                if (Color.alpha(bitmap.getPixel(x, y)) < 250) {
                    hasTransparentPixel = true
                    break@loop
                }
            }
        }
        if (hasTransparentPixel) view.setColorFilter(foreground()) else view.clearColorFilter()
        view.scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private fun saveCustomService(name: String, url: String, iconUri: Uri?, existing: JSONObject? = null) {
        if (name.isBlank() || normalizeCustomServiceUrl(url) == null) return
        val services = readCustomServices()
        val id = existing?.optString("id")?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString()
        val oldIcon = existing?.optString("icon").orEmpty()
        var iconName = oldIcon
        if (iconUri != null) {
            runCatching {
                val folder = File(filesDir, "custom_ai_icons").apply { mkdirs() }
                iconName = "$id.png"
                val normalized = readCustomIcon(iconUri)
                File(folder, iconName).outputStream().use { output ->
                    if (!normalized.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw IllegalStateException("Не удалось сохранить PNG-иконку")
                    }
                }
            }.onFailure {
                Toast.makeText(this, "Не удалось сохранить иконку: " + it.localizedMessage, Toast.LENGTH_LONG).show()
                return
            }
        }
        val updated = JSONObject().put("id", id).put("name", name)
            .put("url", normalizeCustomServiceUrl(url)).put("icon", iconName)
        val index = services.indexOfFirst { it.optString("id") == id }
        if (index >= 0) services[index] = updated else services.add(updated)
        saveCustomServices(services)
        Toast.makeText(this, if (existing == null) "ИИ-сервис добавлен" else "Изменения сохранены", Toast.LENGTH_SHORT).show()
        refreshServiceViews()
    }

    private val backupExportRequest = 4110
    private val backupImportRequest = 4111

    private fun exportBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "AI-Web-backup.json")
        }
        startActivityForResult(intent, backupExportRequest)
    }

    private fun importBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        startActivityForResult(intent, backupImportRequest)
    }

    private fun writeBackup(uri: Uri) {
        try {
            val values = JSONObject()
            prefs.all.forEach { (key, value) ->
                when (value) {
                    is String -> values.put(key, value)
                    is Boolean -> values.put(key, value)
                    is Int -> values.put(key, value)
                    is Long -> values.put(key, value)
                    is Float -> values.put(key, value.toDouble())
                    is Set<*> -> values.put(key, JSONArray(value.filterIsInstance<String>()))
                }
            }
            val customIcons = JSONObject()
            readCustomServices().forEach { service ->
                val iconName = service.optString("icon")
                if (iconName.matches(Regex("[a-fA-F0-9-]+\\.png"))) {
                    val iconFile = File(filesDir, "custom_ai_icons/$iconName")
                    if (iconFile.isFile && iconFile.length() <= 1_500_000L) {
                        customIcons.put(iconName, Base64.encodeToString(iconFile.readBytes(), Base64.NO_WRAP))
                    }
                }
            }
            val backup = JSONObject()
                .put("format", "aiweb-backup")
                .put("version", 1)
                .put("createdAt", System.currentTimeMillis())
                .put("preferences", values)
                .put("customIcons", customIcons)
            contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(backup.toString(2))
            } ?: throw IllegalStateException("Не удалось открыть файл для записи")
            Toast.makeText(this, "Резервная копия сохранена", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка копирования: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun readBackup(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("Восстановить резервную копию?")
            .setMessage("Текущие настройки и избранное будут заменены данными из файла. Cookies и входы в AI-сервисы не копируются.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Восстановить") { _, _ ->
                try {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("Не удалось прочитать файл")
                    val backup = JSONObject(raw)
                    require(backup.optString("format") == "aiweb-backup") { "Это не резервная копия AI Web" }
                    val values = backup.getJSONObject("preferences")
                    val editor = prefs.edit().clear()
                    values.keys().forEach { key ->
                        when (val value = values.get(key)) {
                            is String -> editor.putString(key, value)
                            is Boolean -> editor.putBoolean(key, value)
                            is Int -> editor.putInt(key, value)
                            is Long -> editor.putLong(key, value)
                            is Double -> editor.putFloat(key, value.toFloat())
                            is JSONArray -> editor.putStringSet(key, (0 until value.length()).map { value.getString(it) }.toSet())
                        }
                    }
                    editor.commit()
                    backup.optJSONObject("customIcons")?.let { icons ->
                        val folder = File(filesDir, "custom_ai_icons").apply { mkdirs() }
                        icons.keys().forEach { fileName ->
                            if (fileName.matches(Regex("[a-fA-F0-9-]+\\.png"))) {
                                runCatching {
                                    val bytes = Base64.decode(icons.getString(fileName), Base64.DEFAULT)
                                    if (bytes.size <= 1_500_000) File(folder, fileName).writeBytes(bytes)
                                }
                            }
                        }
                    }
                    Toast.makeText(this, "Копия восстановлена. Перезапустите AI Web для применения всех настроек.", Toast.LENGTH_LONG).show()
                    drawerContent(drawer.getChildAt(0) as ScrollView, mainDrawerContent())
                } catch (e: Exception) {
                    Toast.makeText(this, "Не удалось восстановить копию: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun showDownloads() = showDownloadsInDrawer()

    private fun systemColor(name: String, fallback: Int): Int {
        if (Build.VERSION.SDK_INT < 31) return fallback
        val id = resources.getIdentifier(name, "color", "android")
        return if (id == 0) fallback else runCatching { getColor(id) }.getOrDefault(fallback)
    }
    private fun monetAccent(): Int {
        if (Build.VERSION.SDK_INT >= 31) {
            val id = resources.getIdentifier("system_accent1_500", "color", "android")
            if (id != 0) return runCatching { getColor(id) }.getOrDefault(Color.rgb(180, 190, 255))
        }
        return Color.rgb(180, 190, 255)
    }

    private fun rounded(color: Int, radius: Int, strokeWidth: Int = 0, strokeColor: Int = color, unused: Int = color) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    private fun Int.withAlpha(alpha: Int): Int = (this and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawerOpen) closeDrawer()
        else if (homeScreen?.visibility == View.VISIBLE) super.onBackPressed()
        else if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else showHomeScreen()
    }

    private fun trimWebViewMemoryCache(trimLevel: Int) {
        prefs.edit()
            .putInt("diagnostics_memory_pressure_events", prefs.getInt("diagnostics_memory_pressure_events", 0) + 1)
            .putInt("diagnostics_last_memory_trim_level", trimLevel)
            .apply()
        if (!::webView.isInitialized || isFinishing || isDestroyed) return

        val now = android.os.SystemClock.elapsedRealtime()
        // Avoid repeating the same cache trim when Android sends adjacent callbacks.
        if (lastWebViewMemoryTrimAtMs != 0L && now - lastWebViewMemoryTrimAtMs < 5_000L) return
        lastWebViewMemoryTrimAtMs = now
        runCatching {
            // Clear only WebView's in-memory resource cache. Keep disk cache,
            // cookies, local storage and page history intact.
            webView.clearCache(false)
        }.onSuccess {
            prefs.edit()
                .putInt("diagnostics_webview_cache_trims", prefs.getInt("diagnostics_webview_cache_trims", 0) + 1)
                .apply()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (shouldClearWebViewMemoryCache(level)) trimWebViewMemoryCache(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimWebViewMemoryCache(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    override fun onPause() {
        stopFramePacingProbe()
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
        if (hasResumedBefore && ::root.isInitialized) {
            val resumeStartedAt = android.os.SystemClock.elapsedRealtime()
            root.postOnAnimation {
                prefs.edit().putLong(
                    "diagnostics_warm_resume_ms",
                    (android.os.SystemClock.elapsedRealtime() - resumeStartedAt).coerceAtLeast(0L)
                ).putLong("diagnostics_warm_resume_recorded_at", System.currentTimeMillis()).apply()
            }
        }
        hasResumedBefore = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::webView.isInitialized) webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        currentPageUrl = null
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.clearHistory()
            webView.destroy()
        }
        if (dnsWarmupExecutorDelegate.isInitialized()) dnsWarmupExecutor.shutdownNow()
        super.onDestroy()
    }
    private val NAVIGATION_TIMING_SCRIPT = """
        (function() {
          var n = performance.getEntriesByType('navigation')[0];
          if (!n) return null;
          return JSON.stringify({
            dns: n.domainLookupEnd - n.domainLookupStart,
            connect: n.connectEnd - n.connectStart,
            ttfb: n.responseStart - n.requestStart,
            domInteractive: n.domInteractive,
            domContentLoaded: n.domContentLoadedEventEnd,
            load: n.loadEventEnd,
            transferSize: n.transferSize
          });
        })();
    """.trimIndent()

    private val BLOB_DOWNLOAD_SCRIPT = """
        (function() {
          if (window.__aiWebBlobHook) return;
          window.__aiWebBlobHook = true;
          document.addEventListener("click", function(event) {
            var a = event.target && event.target.closest ? event.target.closest("a[download]") : null;
            if (!a || !a.href || !a.href.startsWith("blob:")) return;
            event.preventDefault(); event.stopPropagation();
            fetch(a.href).then(function(r) { return r.blob(); }).then(function(blob) {
              var reader = new FileReader();
              reader.onload = function() {
                var data = String(reader.result).split(",")[1] || "";
                window.AIWebNative.saveBlob(data, a.download || "download", blob.type || "application/octet-stream");
              };
              reader.readAsDataURL(blob);
            }).catch(function() {});
          }, true);
        })();
    """.trimIndent()
}
