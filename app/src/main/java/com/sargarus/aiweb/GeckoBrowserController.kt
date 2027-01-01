package com.sargarus.aiweb

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/**
 * Owns the production GeckoView browser session.
 *
 * The runtime is application-scoped so cookies, site storage and cache survive
 * Activity recreation. A session is Activity-scoped and must be closed by the
 * owner when the browser surface is permanently disposed.
 *
 * This class deliberately contains no WebView compatibility layer: callers
 * must use GeckoSession/GeckoView APIs so the migration cannot silently fall
 * back to Android System WebView.
 */
internal class GeckoBrowserController(
    context: Context,
    private val view: GeckoView
) : AutoCloseable {

    private val runtime: GeckoRuntime = GeckoRuntimeProvider.get(context)
    val session: GeckoSession = GeckoSession()
    private var opened = false
    @Volatile private var canNavigateBack = false

    private val navigationDelegate = object : GeckoSession.NavigationDelegate {
        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            canNavigateBack = canGoBack
        }
    }

    fun open(initialUri: String? = null) {
        check(!opened) { "Gecko browser session is already open" }
        session.setNavigationDelegate(navigationDelegate)
        session.open(runtime)
        opened = true
        view.setSession(session)
        if (!initialUri.isNullOrBlank()) {
            session.loadUri(initialUri)
        }
    }

    fun load(uri: String) {
        check(opened) { "Gecko browser session is not open" }
        session.loadUri(uri)
    }

    fun reload() {
        if (opened) session.reload()
    }

    fun stop() {
        if (opened) session.stop()
    }

    fun canGoBack(): Boolean = opened && canNavigateBack

    fun goBack() {
        if (canGoBack()) session.goBack()
    }

    fun setActive(active: Boolean) {
        if (opened) session.setActive(active)
    }

    override fun close() {
        if (!opened) return
        runCatching { session.setActive(false) }
        runCatching { view.releaseSession() }
        runCatching { session.close() }
        opened = false
    }
}

/** One persistent GeckoRuntime per application process/profile. */
private object GeckoRuntimeProvider {
    @Volatile private var instance: GeckoRuntime? = null

    fun get(context: Context): GeckoRuntime {
        return instance ?: synchronized(this) {
            instance ?: GeckoRuntime.create(context.applicationContext).also {
                instance = it
            }
        }
    }
}
