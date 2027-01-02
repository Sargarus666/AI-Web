package com.sargarus.aiweb

/**
 * Tracks renderer responsiveness transitions. WebView may emit repeated
 * unresponsive callbacks while a renderer is stalled; count one episode
 * until a matching responsive callback arrives.
 */
internal class RendererResponsivenessTracker {
    var isUnresponsive: Boolean = false
        private set

    fun onUnresponsive(): Boolean {
        if (isUnresponsive) return false
        isUnresponsive = true
        return true
    }

    fun onResponsive(): Boolean {
        if (!isUnresponsive) return false
        isUnresponsive = false
        return true
    }

    /** A terminated renderer cannot send a matching responsive callback. */
    fun reset() {
        isUnresponsive = false
    }
}
