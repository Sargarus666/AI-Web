package com.sargarus.aiweb

import android.app.Activity
import android.os.Bundle
import android.webkit.*
import android.view.*
import android.widget.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var title: TextView
    private lateinit var drawer: LinearLayout
    private lateinit var root: LinearLayout
    private val sites = linkedMapOf(
        "ChatGPT" to "https://chatgpt.com/",
        "Google AI Studio" to "https://aistudio.google.com/",
        "DeepSeek" to "https://chat.deepseek.com/",
        "Grok" to "https://grok.com/"
    )
    private var current = "ChatGPT"
    private val prefs by lazy { getSharedPreferences("aiweb", MODE_PRIVATE) }
    private var oled = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        oled = prefs.getBoolean("oled", true)
        buildUi()
        openSite(prefs.getString("site", "ChatGPT") ?: "ChatGPT")
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(color: Int, radius: Int = 18): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun buildUi() {
        val surface = if (oled) Color.BLACK else Color.rgb(247,247,250)
        val card = if (oled) Color.rgb(24,24,27) else Color.WHITE
        val ink = if (oled) Color.WHITE else Color.rgb(25,25,30)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(surface) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10)); setBackgroundColor(surface)
        }
        val menu = TextView(this).apply { text = "☰"; textSize = 25f; setTextColor(ink); setPadding(0,0,dp(18),0) }
        menu.setOnClickListener { showDrawer(card, ink) }
        title = TextView(this).apply { text = "AI Web"; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink) }
        val spacer = Space(this)
        val reload = TextView(this).apply { text = "↻"; textSize = 26f; setTextColor(ink) }
        reload.setOnClickListener { web.reload() }
        bar.addView(menu); bar.addView(title); bar.addView(spacer, LinearLayout.LayoutParams(0,1,1f)); bar.addView(reload)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url ?: return false
                    return if (url.scheme == "http" || url.scheme == "https") false else true
                }
            }
            webChromeClient = WebChromeClient()
            setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                try {
                    val req = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                    req.setMimeType(mimeType)
                    req.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS,
                        URLUtil.guessFileName(url, contentDisposition, mimeType))
                    (getSystemService(DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(req)
                    Toast.makeText(this@MainActivity, "Загрузка началась", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) { Toast.makeText(this@MainActivity, "Не удалось скачать файл", Toast.LENGTH_SHORT).show() }
            }
        }
        root.addView(bar)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(6),dp(8),dp(6),dp(8)); setBackgroundColor(surface)
        }
        listOf("AI Web" to "⌂", "Избранное" to "☆", "Загрузки" to "↓", "Настройки" to "⚙").forEach { (label, glyph) ->
            val item = TextView(this).apply {
                text = "$glyph\n$label"; gravity = Gravity.CENTER; textSize = 11f; setTextColor(ink)
                setPadding(dp(8),dp(3),dp(8),dp(3))
            }
            item.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            item.setOnClickListener {
                when(label) {
                    "AI Web" -> showDrawer(card, ink)
                    "Избранное" -> showFavorites()
                    "Загрузки" -> startActivity(android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))
                    "Настройки" -> showSettings(card, ink)
                }
            }
            nav.addView(item)
        }
        root.addView(nav)
        setContentView(root)
    }

    private fun openSite(name: String) {
        current = if (sites.containsKey(name)) name else "ChatGPT"
        title.text = current
        prefs.edit().putString("site", current).apply()
        web.loadUrl(sites[current]!!)
    }

    private fun showDrawer(card: Int, ink: Int) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20),dp(20),dp(20),dp(20)); background = bg(card,22) }
        val heading = TextView(this).apply { text = "AI ПЛАТФОРМЫ"; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ink); setPadding(0,0,0,dp(12)) }
        panel.addView(heading)
        sites.keys.forEach { name ->
            val b = TextView(this).apply { text = name; textSize = 17f; setTextColor(ink); setPadding(dp(14),dp(14),dp(14),dp(14)); background = bg(if(name==current) Color.rgb(65,85,180) else card) }
            b.setOnClickListener { (panel.parent as? android.widget.PopupWindow)?.dismiss(); openSite(name) }
            panel.addView(b)
        }
        val popup = PopupWindow(panel, dp(280), -1, true)
        popup.setBackgroundDrawable(bg(card)); popup.elevation = dp(12).toFloat()
        popup.showAtLocation(root, Gravity.START or Gravity.TOP, dp(10), dp(64))
    }

    private fun showFavorites() {
        val saved = prefs.getString("favorites", "") ?: ""
        val names = saved.split("|").filter { it.isNotBlank() }
        val choices = (names + "Добавить текущий сайт").distinct().toTypedArray()
        AlertDialogBuilder("Избранное", choices) { choice ->
            if(choice == "Добавить текущий сайт") {
                prefs.edit().putString("favorites", (names + current).distinct().joinToString("|")).apply()
                Toast.makeText(this, "Добавлено: $current", Toast.LENGTH_SHORT).show()
            } else openSite(choice)
        }.show()
    }

    private fun showSettings(card: Int, ink: Int) {
        val items = arrayOf(if(oled) "OLED Black: включена" else "OLED Black: выключена", "Очистить кэш", "Очистить cookies")
        AlertDialog.Builder(this).setTitle("Настройки").setItems(items) { _, which ->
            when(which) {
                0 -> { oled = !oled; prefs.edit().putBoolean("oled",oled).apply(); recreate() }
                1 -> { web.clearCache(true); Toast.makeText(this,"Кэш очищен",Toast.LENGTH_SHORT).show() }
                2 -> { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); Toast.makeText(this,"Cookies очищены",Toast.LENGTH_SHORT).show() }
            }
        }.setNegativeButton("Закрыть",null).show()
    }

    private fun AlertDialogBuilder(title: String, items: Array<String>, action: (String)->Unit) =
        android.app.AlertDialog.Builder(this).setTitle(title).setItems(items) { _, which -> action(items[which]) }.setNegativeButton("Закрыть",null)

    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
