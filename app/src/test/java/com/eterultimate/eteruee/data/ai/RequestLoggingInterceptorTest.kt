package com.eterultimate.eteruee.data.ai

import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestLoggingInterceptorTest {
    @Test
    fun diagnosticLogsExcludeSecrets() {
        val url = "https://user:pass@test.example/secret-path?api_key=secret-key".toHttpUrl().forDiagnosticLog()
        assertTrue(url.contains("test.example"))
        assertFalse(url.contains("secret"))
        assertFalse(url.contains("pass"))
        val headers = headersOf(
            "Authorization", "Bearer secret",
            "X-Private-Header", "secret",
            "Cookie", "secret",
            "Content-Length", "12",
        ).forDiagnosticLog()
        assertEquals("12", headers["Content-Length"])
        assertFalse(headers.values.any { "secret" in it })
    }
}
