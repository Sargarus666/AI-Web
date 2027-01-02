package com.sargarus.aiweb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSecurityPolicyTest {
    @Test
    fun trustedProviderHostsAreAcceptedOverHttps() {
        assertTrue(WebSecurityPolicy.isTrustedDownloadPage("https://chatgpt.com/"))
        assertTrue(WebSecurityPolicy.isTrustedDownloadPage("https://chat.deepseek.com/"))
        assertTrue(WebSecurityPolicy.isTrustedDownloadPage("https://www.google.com/ai"))
        assertTrue(WebSecurityPolicy.isTrustedDownloadPage("https://grok.com/"))
    }

    @Test
    fun untrustedAndLookalikeHostsAreRejected() {
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("http://chatgpt.com/"))
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("https://chatgpt.com.evil.example/"))
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("https://evil.example/"))
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("https://user@chatgpt.com/"))
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("https://chatgpt.com:8443/"))
        assertTrue(WebSecurityPolicy.isTrustedDownloadPage("https://chatgpt.com:443/"))
        assertFalse(WebSecurityPolicy.isTrustedDownloadPage("javascript:alert(1)"))
    }

    @Test
    fun bookmarksOnlyAllowHttpAndHttpsUrls() {
        assertTrue(WebSecurityPolicy.isSafeBookmarkUrl("https://example.com/page"))
        assertTrue(WebSecurityPolicy.isSafeBookmarkUrl("http://example.com/page"))
        assertFalse(WebSecurityPolicy.isSafeBookmarkUrl("javascript:alert(1)"))
        assertFalse(WebSecurityPolicy.isSafeBookmarkUrl("file:///data/local/tmp/a"))
        assertFalse(WebSecurityPolicy.isSafeBookmarkUrl("data:text/html,hello"))
        assertFalse(WebSecurityPolicy.isSafeBookmarkUrl("https://user@example.com/"))
        assertFalse(WebSecurityPolicy.isSafeBookmarkUrl("not a url"))
    }
}
