package com.sargarus.aiweb

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/**
 * Isolated GeckoView proof-of-integration screen.
 *
 * The production browser surface remains untouched until navigation, storage,
 * downloads, file upload and lifecycle delegates have been ported and tested.
 */
class GeckoViewProbeActivity : Activity() {
    private lateinit var geckoView: GeckoView
    private var session: GeckoSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        header.addView(Button(this).apply {
            text = "Назад"
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "  GeckoView 162 · тест"
            textSize = 16f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        geckoView = GeckoView(this)
        root.addView(geckoView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        val runtime = GeckoRuntimeHolder.get(this)
        val newSession = GeckoSession()
        // GeckoView requires a content delegate to be attached before opening
        // the session on supported runtime versions.
        newSession.setContentDelegate(object : GeckoSession.ContentDelegate {})
        newSession.open(runtime)
        geckoView.setSession(newSession)
        session = newSession
        newSession.loadUri("https://chatgpt.com/")
    }

    override fun onDestroy() {
        session?.let { runCatching { it.close() } }
        session = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private object GeckoRuntimeHolder {
    @Volatile private var instance: GeckoRuntime? = null

    fun get(activity: Activity): GeckoRuntime {
        return instance ?: synchronized(this) {
            instance ?: GeckoRuntime.create(activity.applicationContext).also {
                instance = it
            }
        }
    }
}
