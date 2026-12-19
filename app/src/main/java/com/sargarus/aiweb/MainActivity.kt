package com.sargarus.aiweb

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.webkit.*
import android.widget.*

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var header: TextView
    private val sites = linkedMapOf(
        "ChatGPT" to "https://chatgpt.com/",
        "Google AI Studio" to "https://aistudio.google.com/",
        "DeepSeek" to "https://chat.deepseek.com/",
        "Grok" to "https://grok.com/"
    )
    private val prefs by lazy { getSharedPreferences("aiweb", MODE_PRIVATE) }
    private var current = "ChatGPT"
    private var oled = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        oled = prefs.getBoolean("oled", true)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(if(oled) Color.BLACK else 0xfff5f5f7.toInt()) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(18,12,18,12) }
        val menu = TextView(this).apply { text = "☰"; textSize = 26f; setTextColor(if(oled) Color.WHITE else Color.BLACK) }
        header = TextView(this).apply { text = "AI Web"; textSize = 20f; setPadding(18,0,0,0); setTextColor(if(oled) Color.WHITE else Color.BLACK) }
        val refresh = TextView(this).apply { text = "↻"; textSize = 26f; setPadding(0,0,0,0); setTextColor(if(oled) Color.WHITE else Color.BLACK) }
        bar.addView(menu); bar.addView(header, LinearLayout.LayoutParams(0,-2,1f)); bar.addView(refresh)
        menu.setOnClickListener { showMenu() }; refresh.setOnClickListener { web.reload() }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            setDownloadListener { url, _, disposition, mime, _ ->
                try {
                    val req = DownloadManager.Request(android.net.Uri.parse(url)).setMimeType(mime)
                    req.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url,disposition,mime))
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                } catch (_: Exception) { Toast.makeText(this@MainActivity,"Ошибка загрузки",Toast.LENGTH_SHORT).show() }
            }
        }
        root.addView(bar); root.addView(web, LinearLayout.LayoutParams(-1,0,1f))
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(8,10,8,10) }
        listOf("AI-сервисы","Избранное","Загрузки","Настройки").forEach { label ->
            val t = TextView(this).apply { text=label; textSize=12f; gravity=Gravity.CENTER; setTextColor(if(oled) Color.WHITE else Color.BLACK); setPadding(8,8,8,8) }
            t.layoutParams=LinearLayout.LayoutParams(0,-2,1f)
            t.setOnClickListener { when(label) {
                "AI-сервисы" -> showMenu()
                "Избранное" -> favorites()
                "Загрузки" -> startActivity(android.content.Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                else -> settings()
            } }
            bottom.addView(t)
        }
        root.addView(bottom); setContentView(root)
        open(prefs.getString("site","ChatGPT") ?: "ChatGPT")
    }

    private fun open(name:String) {
        current = if(sites.containsKey(name)) name else "ChatGPT"
        header.text = current
        prefs.edit().putString("site",current).apply()
        web.loadUrl(sites[current]!!)
    }
    private fun showMenu() {
        AlertDialog.Builder(this).setTitle("AI Web · платформы").setItems(sites.keys.toTypedArray()) { _,i -> open(sites.keys.elementAt(i)) }.setNegativeButton("Закрыть",null).show()
    }
    private fun favorites() {
        val old = prefs.getString("favorites","") ?: ""
        val names = old.split("|").filter { it.isNotBlank() }
        AlertDialog.Builder(this).setTitle("Избранное").setItems((names + "＋ Добавить текущий сайт").distinct().toTypedArray()) { _,i ->
            val choice=(names + "＋ Добавить текущий сайт").distinct()[i]
            if(choice.startsWith("＋")) prefs.edit().putString("favorites",(names+current).distinct().joinToString("|")).apply() else open(choice)
        }.setNegativeButton("Закрыть",null).show()
    }
    private fun settings() {
        AlertDialog.Builder(this).setTitle("Настройки").setItems(arrayOf("Переключить OLED Black","Очистить кэш","Очистить cookies")) { _,i ->
            when(i) {
                0 -> { oled=!oled; prefs.edit().putBoolean("oled",oled).apply(); recreate() }
                1 -> web.clearCache(true)
                2 -> { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
            }
        }.setNegativeButton("Закрыть",null).show()
    }
    override fun onBackPressed() { if(::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed() }
}
