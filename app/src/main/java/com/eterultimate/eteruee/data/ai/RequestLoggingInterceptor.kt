package com.eterultimate.eteruee.data.ai

import com.eterultimate.eteruee.common.android.LogEntry
import com.eterultimate.eteruee.common.android.Logging
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.HttpUrl

class RequestLoggingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!Logging.isRequestLoggingEnabled()) {
            return chain.proceed(chain.request())
        }

        val request = chain.request()
        val startTime = System.currentTimeMillis()

        val requestHeaders = request.headers.forDiagnosticLog()

        val response: Response
        var error: String? = null

        try {
            response = chain.proceed(request)
        } catch (e: Exception) {
            error = e.javaClass.simpleName
            Logging.logRequest(
                LogEntry.RequestLog(
                    tag = "HTTP",
                    url = request.url.forDiagnosticLog(),
                    method = request.method,
                    requestHeaders = requestHeaders,
                    requestBody = null,
                    error = error
                )
            )
            throw e
        }

        val durationMs = System.currentTimeMillis() - startTime
        val responseHeaders = response.headers.forDiagnosticLog()

        Logging.logRequest(
            LogEntry.RequestLog(
                tag = "HTTP",
                url = request.url.forDiagnosticLog(),
                method = request.method,
                requestHeaders = requestHeaders,
                requestBody = null,
                responseCode = response.code,
                responseHeaders = responseHeaders,
                durationMs = durationMs,
                error = error
            )
        )

        return response
    }

}

// Custom provider headers, signed URL paths, query values and payloads can contain credentials.
internal fun HttpUrl.forDiagnosticLog(): String = redact()
internal fun okhttp3.Headers.forDiagnosticLog(): Map<String, String> {
    val safe = setOf("accept", "accept-language", "content-length", "content-type", "date", "retry-after")
    return names().associateWith { if (it.lowercase() in safe) get(it).orEmpty() else "[redacted]" }
}
