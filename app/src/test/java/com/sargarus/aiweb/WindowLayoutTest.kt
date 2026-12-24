package com.sargarus.aiweb

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowLayoutTest {
    @Test fun compactPhoneLeavesSideMargin() {
        assertEquals(312, WindowLayout.drawerWidthDp(360))
    }

    @Test fun wideScreenUsesMaximumWidth() {
        assertEquals(336, WindowLayout.drawerWidthDp(800))
    }

    @Test fun splitScreenUsesAvailableWindowWidth() {
        assertEquals(272, WindowLayout.drawerWidthDp(320))
    }

    @Test fun invalidOrExtremelyNarrowWidthNeverGoesNegative() {
        assertEquals(0, WindowLayout.drawerWidthDp(0))
        assertEquals(0, WindowLayout.drawerWidthDp(40))
    }
}
