package com.eterultimate.eteruee.ai.provider.providers.openai

import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.util.KeyRoulette
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class GlmReasoningTest {
    private fun body(host: String, id: String, level: ReasoningLevel): JsonObject {
        val builder = ChatCompletionsAPI::class.java.getDeclaredMethod(
            "buildChatCompletionRequest", List::class.java, TextGenerationParams::class.java,
            ProviderSetting.OpenAI::class.java, Boolean::class.javaPrimitiveType,
        ).also { it.isAccessible = true }
        val model = Model(modelId = id, abilities = listOf(ModelAbility.REASONING))
        return builder.invoke(
            ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default()),
            listOf(UIMessage.user("hi")),
            TextGenerationParams(model = model, reasoningLevel = level),
            ProviderSetting.OpenAI(baseUrl = "https://$host/v1"),
            true,
        ) as JsonObject
    }

    @Test fun fixedReasoningModelsAcceptOnlySupportedEffortValues() {
        val levels = mapOf(
            ReasoningLevel.OFF to null, ReasoningLevel.AUTO to null, ReasoningLevel.LOW to "low",
            ReasoningLevel.MEDIUM to "high", ReasoningLevel.XHIGH to "high", ReasoningLevel.MAX to "max"
        )
        for (host in listOf("open.bigmodel.cn", "api.z.ai", "gateway.example.org")) {
            for ((level, effort) in levels) {
                val body = body(host, "zai-org/GLM-5.4", level)
                assertFalse("thinking" in body)
                assertEquals(effort, body["reasoning_effort"]?.jsonPrimitive?.content)
            }
        }
        assertFalse("thinking" in body("open.bigmodel.cn", "glm-5.3-flashx-legal", ReasoningLevel.HIGH))
    }

    @Test fun preservesOlderModelsAndProviderSpecificRouting() {
        val old = body("open.bigmodel.cn", "glm-5.2", ReasoningLevel.OFF)
        assertEquals("disabled", old.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        val router = body("openrouter.ai", "z-ai/glm-5.4", ReasoningLevel.XHIGH)
        assertTrue("reasoning" in router)
        assertFalse("reasoning_effort" in router)
        val other = body("gateway.example.org", "not-glm-5.4", ReasoningLevel.XHIGH)
        assertEquals("xhigh", other.getValue("reasoning_effort").jsonPrimitive.content)
    }
}
