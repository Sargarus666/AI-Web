package com.sargarus.aiweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PerformanceMetricsTest {
    @Test
    fun returnsNullWhenThereAreNoPositiveFrameIntervals() {
        assertNull(PerformanceMetrics.summarizeFrameIntervals(emptyList()))
        assertNull(PerformanceMetrics.summarizeFrameIntervals(listOf(0L, -1L)))
    }

    @Test
    fun summarizesStableSixtyHertzFrames() {
        val frame = 16_000_000L
        val result = PerformanceMetrics.summarizeFrameIntervals(List(100) { frame })!!

        assertEquals(100, result.sampleCount)
        assertEquals(16.0, result.averageFrameMs, 0.001)
        assertEquals(16.0, result.p95FrameMs, 0.001)
        assertEquals(62.5, result.estimatedFps, 0.01)
        assertEquals(60f, result.refreshRateHz, 0.001f)
        assertEquals(16.6667, result.frameBudgetMs, 0.001)
        assertEquals(0, result.overBudgetFrames)
        assertEquals(0, result.severeJankFrames)
    }

    @Test
    fun appliesNinetyHertzFrameBudget() {
        val result = PerformanceMetrics.summarizeFrameIntervals(
            listOf(11_111_111L, 11_111_112L, 22_222_223L), 90f
        )!!

        assertEquals(90f, result.refreshRateHz, 0.001f)
        assertEquals(11.1111, result.frameBudgetMs, 0.001)
        assertEquals(2, result.overBudgetFrames)
        assertEquals(1, result.severeJankFrames)
    }

    @Test
    fun appliesOneHundredTwentyHertzFrameBudget() {
        val result = PerformanceMetrics.summarizeFrameIntervals(
            listOf(8_333_333L, 8_333_334L, 16_666_667L), 120f
        )!!

        assertEquals(120f, result.refreshRateHz, 0.001f)
        assertEquals(8.3333, result.frameBudgetMs, 0.001)
        assertEquals(2, result.overBudgetFrames)
        assertEquals(1, result.severeJankFrames)
    }

    @Test
    fun fallsBackToSixtyHertzForInvalidDisplayRefreshRates() {
        val result = PerformanceMetrics.summarizeFrameIntervals(listOf(16_000_000L), Float.NaN)!!

        assertEquals(60f, result.refreshRateHz, 0.001f)
        assertEquals(0, result.overBudgetFrames)
    }
}
