package com.eterultimate.eteruee.mediagen.provider

import com.eterultimate.eteruee.mediagen.provider.providers.withCustomHeaders
import kotlinx.serialization.json.Json
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaGenerationCustomHeadersTest {
    @Test
    fun headersSurviveProviderCopyAndSerializationForAllAdapters() {
        val headers = listOf(
            MediaGenerationCustomHeader("authorization", "custom"),
            MediaGenerationCustomHeader("X-Workspace", "test"),
            MediaGenerationCustomHeader("", "ignored"),
        )
        val adapters = listOf(
            MediaGenerationProviderSetting.Aliyun(workspaceId = "test"),
            MediaGenerationProviderSetting.OpenAI(),
            MediaGenerationProviderSetting.OpenRouter(),
            MediaGenerationProviderSetting.MiniMax(),
            MediaGenerationProviderSetting.Volcengine(),
            MediaGenerationProviderSetting.ApiMart(),
        )
        for (adapter in adapters) {
            val configured = adapter.copyProvider(customHeaders = headers, baseUrl = "https://test.example/api")
            val json = Json.encodeToString<MediaGenerationProviderSetting>(configured)
            val restored = Json.decodeFromString<MediaGenerationProviderSetting>(json)
            assertEquals(headers, restored.customHeaders)
            val request = Request.Builder().url("https://test.example/api").header("Authorization", "old")
                .build().withCustomHeaders(restored)
            assertEquals(listOf("custom"), request.headers("Authorization"))
            assertEquals("test", request.header("X-Workspace"))
            val expected = mapOf("authorization" to "custom", "X-Workspace" to "test")
            assertEquals(expected, restored.downloadHeaders("https://test.example:443/output"))
            assertTrue(restored.downloadHeaders("https://test.example:444/output").isEmpty())
            assertTrue(restored.downloadHeaders("https://test.example.invalid/output").isEmpty())
            assertTrue(restored.downloadHeaders("http://test.example/output").isEmpty())
        }
    }

    @Test
    fun aliyunWorkspaceOriginIsResolvedBeforeMatchingDownloadHeaders() {
        val setting = MediaGenerationProviderSetting.Aliyun(
            workspaceId = "test-id",
            customHeaders = listOf(MediaGenerationCustomHeader("X-Workspace", "test")),
        )
        val output = "https://test-id.cn-beijing.maas.aliyuncs.com/api/v1/output"
        assertEquals("test", setting.downloadHeaders(output)["X-Workspace"])
        assertTrue(setting.copy(workspaceId = "other").downloadHeaders(output).isEmpty())
        assertTrue(setting.copy(workspaceId = "bad.example/path").downloadHeaders(output).isEmpty())
    }
}
