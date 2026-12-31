package com.sargarus.aiweb

import android.content.ComponentCallbacks2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewMemoryPolicyTest {
    @Test
    fun ignoresNonCriticalRunningPressure() {
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
    }

    @Test
    fun ignoresUiHiddenLifecycleCallback() {
        // UI_HIDDEN (20) means the UI moved to the background; it is not
        // itself a memory-pressure level and must not flush WebView's cache.
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
    }

    @Test
    fun clearsCacheOnlyForExplicitMemoryPressureLevels() {
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun ignoresUnknownTrimLevels() {
        assertFalse(shouldClearWebViewMemoryCache(-1))
        assertFalse(shouldClearWebViewMemoryCache(999))
    }
}
