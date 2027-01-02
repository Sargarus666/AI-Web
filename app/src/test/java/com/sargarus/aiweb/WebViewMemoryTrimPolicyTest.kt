package com.sargarus.aiweb

import android.content.ComponentCallbacks2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewMemoryTrimPolicyTest {
    @Test
    fun clearsCacheForCriticalAndBackgroundPressure() {
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun preservesCacheForLifecycleAndNonCriticalPressure() {
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(shouldClearWebViewMemoryCache(-1))
        assertFalse(shouldClearWebViewMemoryCache(0))
    }
}
