package com.sargarus.aiweb

/**
 * Pure Kotlin aggregation for Android UI frame-pacing measurements.
 *
 * The refresh-rate budget is supplied by the display. This is not a measurement
 * of Chromium renderer FPS or GPU throughput.
 */
internal object PerformanceMetrics {
    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val DEFAULT_REFRESH_RATE_HZ = 60f
    private const val MIN_REFRESH_RATE_HZ = 30f
    private const val MAX_REFRESH_RATE_HZ = 240f

    data class FrameSummary(
        val sampleCount: Int,
        val averageFrameMs: Double,
        val p95FrameMs: Double,
        val estimatedFps: Double,
        val refreshRateHz: Float,
        val frameBudgetMs: Double,
        val overBudgetFrames: Int,
        val severeJankFrames: Int
    )

    fun summarizeFrameIntervals(
        intervalsNanos: List<Long>,
        refreshRateHz: Float = DEFAULT_REFRESH_RATE_HZ
    ): FrameSummary? {
        val samples = intervalsNanos.filter { it > 0L }.sorted()
        if (samples.isEmpty()) return null

        val effectiveRefreshRateHz = refreshRateHz
            .takeIf { it.isFinite() && it in MIN_REFRESH_RATE_HZ..MAX_REFRESH_RATE_HZ }
            ?: DEFAULT_REFRESH_RATE_HZ
        val frameBudgetNanos = NANOS_PER_SECOND / effectiveRefreshRateHz
        val average = samples.average()
        val p95Index = ((samples.size - 1) * 0.95).toInt().coerceIn(0, samples.lastIndex)

        return FrameSummary(
            sampleCount = samples.size,
            averageFrameMs = average / 1_000_000.0,
            p95FrameMs = samples[p95Index] / 1_000_000.0,
            estimatedFps = NANOS_PER_SECOND / average,
            refreshRateHz = effectiveRefreshRateHz,
            frameBudgetMs = frameBudgetNanos / 1_000_000.0,
            overBudgetFrames = samples.count { it > frameBudgetNanos },
            severeJankFrames = samples.count { it > frameBudgetNanos * 2.0 }
        )
    }
}
