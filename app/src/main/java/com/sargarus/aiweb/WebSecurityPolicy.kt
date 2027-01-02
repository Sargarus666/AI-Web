package com.sargarus.aiweb

import java.net.URI
import java.util.Locale

/**
 * URL policy for the native download bridge and imported browser bookmarks.
 * Keep this independent of Android APIs so it can be covered by JVM unit tests.
 */
internal object WebSecurityPolicy {
    private val trustedProviderHosts = setOf(
        "chatgpt.com",
        "openai.com",
        "google.com",
        "deepseek.com",
        "grok.com",
        "x.ai"
    )

    fun isTrustedDownloadPage(rawUrl: String?): Boolean {
        val uri = parse(rawUrl) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        // The native download bridge trusts provider pages only on the standard HTTPS port.
        if (uri.port != -1 && uri.port != 443) return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return trustedProviderHosts.any { host == it || host.endsWith(".$it") }
    }

    fun isSafeBookmarkUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank() || rawUrl.length > 4096) return false
        val uri = parse(rawUrl) ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        return (scheme == "https" || scheme == "http") &&
            uri.host != null &&
            uri.userInfo == null
    }

    private fun parse(rawUrl: String?): URI? {
        if (rawUrl.isNullOrBlank()) return null
        return runCatching { URI(rawUrl) }.getOrNull()
    }
}
