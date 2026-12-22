package com.sargarus.aiweb.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartAndDrawerAnimation() = benchmarkRule.measureRepeated(
        packageName = "com.sargarus.aiweb",
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        compilationMode = CompilationMode.None(),
        startupMode = StartupMode.COLD,
        iterations = 5,
        setupBlock = { pressHome() }
    ) {
        startActivityAndWait()
        check(device.wait(Until.hasObject(By.text("Выберите AI-сервис")), 15_000)) {
            "AI Web home screen did not become ready"
        }
        val centerY = device.displayHeight / 2
        device.swipe(1, centerY, device.displayWidth / 2, centerY, 12)
        device.wait(Until.hasObject(By.text("Настройки")), 3_000)
        device.pressBack()
    }
}
