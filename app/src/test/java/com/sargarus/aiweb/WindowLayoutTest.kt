package com.sargarus.aiweb

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowLayoutTest {
    @Test
    fun drawerLeavesSideMarginOnCompactPhones() {
        assertEquals(272, calculateDrawerWidthPx(windowWidthDp = 320, density = 1f))
    }

    @Test
    fun drawerNeverExceedsMaximumWidthOnLargeScreens() {
        assertEquals(1008, calculateDrawerWidthPx(windowWidthDp = 800, density = 3f))
    }

    @Test
    fun drawerFitsNarrowSplitScreenWindows() {
        assertEquals(192, calculateDrawerWidthPx(windowWidthDp = 240, density = 1f))
    }

    @Test
    fun invalidWindowWidthProducesZeroWidthInsteadOfOverflow() {
        assertEquals(0, calculateDrawerWidthPx(windowWidthDp = 40, density = 2f))
    }
}
