package com.sargarus.aiweb

/**
 * Calculates the navigation drawer width from the app window width.
 * Kept independent of Android APIs so the sizing rules can be unit-tested.
 */
internal object WindowLayout {
    fun drawerWidthDp(screenWidthDp: Int): Int =
        minOf(336, (screenWidthDp - 48).coerceAtLeast(0))
}
