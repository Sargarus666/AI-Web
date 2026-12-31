package com.sargarus.aiweb

import android.content.ComponentCallbacks2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewMemoryPolicyTest {
    @Test
    fun ignoresLowRunningPressure() {
        assertFalse(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
    }

    @Test
    fun clearsAtCriticalPressureAndWhenAppMovesToBackground() {
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(shouldClearWebViewMemoryCache(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }
}
