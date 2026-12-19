package com.sargarus.aiweb

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var header: TextView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var oled = true

    private val sites = linkedMapOf(
        "ChatGPT" to "https://chatgpt.com/",
        "Google AI Studio" to "https://aistudio.google.com/",
        "DeepSeek" to "https://chat.deepseek.com/",
        "Grok" to "https://grok.com/"
    )
    private val prefs by lazy { getSharedPreferences("aiweb", MODE_PRIVATE) }
    private var current = "ChatGPT"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        oled = prefs.getBoolean("oled", true)
        val foreground = if (oled) Color.WHITE else Color.BLACK
        val background = if (oled) Color.BLACK else 0xfff5f5f7.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(background)
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18, 12, 18, 12)
            setBackgroundColor(background)
        }
        val menu = TextView(this).apply {
            text = "☰"
            textSize = 26f
            setTextColor(foreground)
            contentDescription = "Открыть список AI-сервисов"
        }
        header = TextView(this).apply {
            text = "AI Web"
            textSize = 20f
            setPadding(18, 0, 0, 0)
            setTextColor(foreground)
        }
        val refresh = TextView(this).apply {
            text = "↻"
            textSize = 26f
            setTextColor(foreground)
            contentDescription = "Обновить страницу"
        }
        bar.addView(menu)
        bar.addView(header, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(refresh)
        menu.setOnClickListener { showMenu() }
        refresh.setOnClickListener { web.reload() }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val intent = params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    return try {
                        startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                        true
                    } catch (_: Exception) {
                        filePathCallback = null
                        false
                    }
                }
            }
            setDownloadListener(DownloadListener { url, userAgent, disposition, mime, _ ->
                try {
                    val request = DownloadManager.Request(Uri.parse(url)).apply {
                        setMimeType(mime)
                        addRequestHeader("User-Agent", userAgent)
                        CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setDestinationInExternalPublicDir(
                            Environment.DIRECTORY_DOWNLOADS,
                            URLUtil.guessFileName(url, disposition, mime)
                        )
                    }
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                    Toast.makeText(this@MainActivity, "Загрузка началась", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Не удалось начать загрузку", Toast.LENGTH_SHORT).show()
                }
            })
        }

        root.addView(bar)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            setBackgroundColor(background)
        }
        listOf("AI-сервисы", "Избранное", "Загрузки", "Настройки").forEach { label ->
            val item = TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(foreground)
                setPadding(6, 10, 6, 10)
                isClickable = true
                isFocusable = true
            }
            item.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            item.setOnClickListener {
                when (label) {
                    "AI-сервисы" -> showMenu()
                    "Избранное" -> favorites()
                    "Загрузки" -> startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                    else -> settings()
                }
            }
            bottom.addView(item)
        }
        root.addView(bottom)
        setContentView(root)
        open(prefs.getString("site", "ChatGPT") ?: "ChatGPT")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val result = if (resultCode == RESULT_OK) WebChromeClient.FileChooserParams.parseResult(resultCode, data) else null
            filePathCallback?.onReceiveValue(result)
            filePathCallback = null
        }
    }

    private fun open(name: String) {
        current = if (sites.containsKey(name)) name else "ChatGPT"
        header.text = current
        prefs.edit().putString("site", current).apply()
        web.loadUrl(sites.getValue(current))
    }

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setTitle("AI Web · платформы")
            .setItems(sites.keys.toTypedArray()) { _, index -> open(sites.keys.elementAt(index)) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun favorites() {
        val names = (prefs.getString("favorites", "") ?: "")
            .split("|").filter { it.isNotBlank() && sites.containsKey(it) }
        val options = (names + "＋ Добавить текущий сайт").distinct()
        AlertDialog.Builder(this)
            .setTitle("Избранное")
            .setItems(options.toTypedArray()) { _, index ->
                val choice = options[index]
                if (choice.startsWith("＋")) {
                    prefs.edit().putString("favorites", (names + current).distinct().joinToString("|")).apply()
                    Toast.makeText(this, "Добавлено в избранное", Toast.LENGTH_SHORT).show()
                } else open(choice)
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun settings() {
        AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setItems(arrayOf("Переключить OLED Black", "Очистить кэш", "Очистить cookies")) { _, index ->
                when (index) {
                    0 -> {
                        oled = !oled
                        prefs.edit().putBoolean("oled", oled).apply()
                        recreate()
                    }
                    1 -> {
                        web.clearCache(true)
                        Toast.makeText(this, "Кэш очищен", Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        CookieManager.getInstance().removeAllCookies {
                            CookieManager.getInstance().flush()
                            Toast.makeText(this, "Cookies очищены", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.stopLoading()
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val FILE_CHOOSER_REQUEST = 701
    }
}
