package com.sargarus.aiweb

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse

/**
 * Owns the production GeckoView browser session.
 *
 * The runtime is application-scoped so cookies, site storage and cache survive
 * Activity recreation. A session is Activity-scoped and must be closed by the
 * owner when the browser surface is permanently disposed.
 *
 * This controller intentionally exposes browser events as callbacks instead
 * of leaking GeckoView delegates into the Activity.
 */
internal class GeckoBrowserController(
    context: Context,
    private val view: GeckoView,
    private val callbacks: Callbacks = Callbacks.None
) : AutoCloseable {

    interface Callbacks {
        fun onLocationChanged(url: String?) {}
        fun onCanGoBackChanged(canGoBack: Boolean) {}
        fun onCanGoForwardChanged(canGoForward: Boolean) {}
        fun onTitleChanged(title: String?) {}
        fun onPageStarted(url: String) {}
        fun onPageStopped(success: Boolean) {}
        fun onProgressChanged(progress: Int) {}
        fun onExternalResponse(response: WebResponse) {}
        fun onContextMenu(screenX: Int, screenY: Int, element: GeckoSession.ContentDelegate.ContextElement) {}
        fun onContentProcessCrashed() {}

        object None : Callbacks
    }

    private val runtime: GeckoRuntime = GeckoRuntimeProvider.get(context)
    val session: GeckoSession = GeckoSession()
    private var opened = false
    @Volatile private var canNavigateBack = false
    @Volatile private var canNavigateForward = false

    private val navigationDelegate = object : GeckoSession.NavigationDelegate {
        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            canNavigateBack = canGoBack
            callbacks.onCanGoBackChanged(canGoBack)
        }

        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
            canNavigateForward = canGoForward
            callbacks.onCanGoForwardChanged(canGoForward)
        }

        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
            hasUserGesture: Boolean
        ) {
            callbacks.onLocationChanged(url)
        }
    }

    private val progressDelegate = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            callbacks.onPageStarted(url)
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            callbacks.onPageStopped(success)
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            callbacks.onProgressChanged(progress.coerceIn(0, 100))
        }
    }

    private val contentDelegate = object : GeckoSession.ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) {
            callbacks.onTitleChanged(title)
        }

        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            callbacks.onExternalResponse(response)
        }

        override fun onContextMenu(
            session: GeckoSession,
            screenX: Int,
            screenY: Int,
            element: GeckoSession.ContentDelegate.ContextElement
        ) {
            callbacks.onContextMenu(screenX, screenY, element)
        }

        override fun onCrash(session: GeckoSession) {
            callbacks.onContentProcessCrashed()
        }

        override fun onKill(session: GeckoSession) {
            callbacks.onContentProcessCrashed()
        }
    }

    fun open(initialUri: String? = null) {
        check(!opened) { "Gecko browser session is already open" }
        session.setNavigationDelegate(navigationDelegate)
        session.setContentDelegate(contentDelegate)
        session.setProgressDelegate(progressDelegate)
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

    fun canGoForward(): Boolean = opened && canNavigateForward

    fun goBack() {
        if (canGoBack()) session.goBack()
    }

    fun goForward() {
        if (canGoForward()) session.goForward()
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
