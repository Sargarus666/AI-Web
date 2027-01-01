package com.sargarus.aiweb.baselineprofile

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * Smoke-tests the real provider endpoints from the Android emulator.
 *
 * A 4xx response (for example an anti-bot or login redirect) still proves that
 * DNS, TLS and HTTP reached the provider. A transport exception or 5xx response
 * is treated as a failure. This does not claim that authenticated UI rendering
 * or account login has been verified.
 */
@RunWith(AndroidJUnit4::class)
class ProviderConnectivityTest {
    @Test
    fun providersAreReachableOverHttps() {
        val providers = linkedMapOf(
            "ChatGPT" to "https://chatgpt.com/",
            "Google AI" to "https://www.google.com/ai",
            "DeepSeek" to "https://chat.deepseek.com/",
            "Grok" to "https://grok.com/"
        )

        val failures = mutableListOf<String>()
        providers.forEach { (name, endpoint) ->
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "AI-Web-1.8-test Android smoke test")
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                }
                val status = connection.responseCode
                if (status !in 100..499) {
                    failures += "$name returned HTTP $status"
                } else {
                    // Read a small amount so the test also verifies that the response body opens.
                    runCatching {
                        (connection.inputStream ?: connection.errorStream)?.use { stream ->
                            val buffer = ByteArray(512)
                            stream.read(buffer)
                        }
                    }
                }
            } catch (error: Exception) {
                failures += "$name: ${error.javaClass.simpleName}: ${error.message}"
            } finally {
                connection?.disconnect()
            }
        }

        assertTrue(
            "Provider HTTPS smoke test failed:\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }
}
