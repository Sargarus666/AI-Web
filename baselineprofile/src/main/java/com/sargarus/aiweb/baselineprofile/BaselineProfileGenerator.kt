package com.sargarus.aiweb.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startupAndHomeScreen() = baselineProfileRule.collect(
        packageName = "com.sargarus.aiweb",
        includeInStartupProfile = true
    ) {
        pressHome()
        startActivityAndWait()
        check(device.wait(Until.hasObject(By.text("Выберите AI-сервис")), 15_000)) {
            "AI Web home screen did not become ready"
        }
    }
}
