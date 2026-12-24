package com.sargarus.aiweb

import kotlin.math.min

/**
 * Calculates a drawer width from the app window width rather than the physical
 * display width, so split-screen and narrow windows remain within their bounds.
 */
internal fun calculateDrawerWidthPx(windowWidthDp: Int, density: Float): Int {
    val safeDensity = density.takeIf { it > 0f } ?: 1f
    val drawerWidthDp = min(336, (windowWidthDp - 48).coerceAtLeast(0))
    return (drawerWidthDp * safeDensity).toInt()
}
