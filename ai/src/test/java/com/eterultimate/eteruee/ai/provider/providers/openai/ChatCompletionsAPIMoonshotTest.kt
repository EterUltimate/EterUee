package com.eterultimate.eteruee.ai.provider.providers.openai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for Moonshot (api.moonshot.cn) thinking.keep handling:
 * - K2.6 kept-thinking via thinking.keep = "all" (#1586)
 */
class ChatCompletionsAPIMoonshotTest {

    private lateinit var api: ChatCompletionsAPI

    @Before
    fun setUp() {
        api = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())
    }

    // Helper to invoke private buildChatCompletionRequest via reflection
    private fun buildRequest(
        modelId: String,
        reasoningLevel: ReasoningLevel,
        messages: List<UIMessage> = listOf(UIMessage.user("hi")),
        host: String = "api.moonshot.cn",
        stream: Boolean = true,
    ): JsonObject {
        val method = ChatCompletionsAPI::class.java.getDeclaredMethod(
            "buildChatCompletionRequest",
            List::class.java,
            TextGenerationParams::class.java,
            ProviderSetting.OpenAI::class.java,
            Boolean::class.javaPrimitiveType
        )
        method.isAccessible = true
        val model = Model(
            modelId = modelId,
            abilities = listOf(ModelAbility.REASONING)
        )
        val params = TextGenerationParams(
            model = model,
            reasoningLevel = reasoningLevel,
        )
        val providerSetting = ProviderSetting.OpenAI(baseUrl = "https://$host/v1")
        return method.invoke(
            api,
            messages,
            params,
            providerSetting,
            stream
        ) as JsonObject
    }

    private fun prefill(text: String) = UIMessage.assistant(text).copy(hiddenPrefill = true)

    @Test
    fun unclosedPrefillPreservesTrailingWhitespaceAndEmptyVisibleText() {
        val prompt = prefill("  <think>\n   Plan the reply \n")
        for (model in listOf("kimi-k2.6", "kimi-k3", "kimi-k3.1-pro")) {
            for (host in listOf("api.moonshot.cn", "api.moonshot.ai")) {
                val request = buildRequest(
                    model, ReasoningLevel.HIGH, listOf(UIMessage.user("hi"), prompt, UIMessage.user(" ")), host
                )
                val messages = request.getValue("messages").jsonArray
                assertEquals(2, messages.size)
                val tail = messages.last().jsonObject
                assertEquals(JsonPrimitive("Plan the reply \n"), tail["reasoning_content"])
                assertEquals(JsonPrimitive(""), tail["content"])
                assertEquals(JsonPrimitive(true), tail["partial"])
            }
        }
        assertEquals("  <think>\n   Plan the reply \n", prompt.toText())
    }

    @Test
    fun closedPrefillMovesOnlyTheOpeningReasoningBlock() {
        val prompt = prefill("<think>\nPlan\n</think>\n\nMara <think>literal</think> ")
        val body = buildRequest("kimi-k3", ReasoningLevel.HIGH, listOf(prompt), stream = false)
        val tail = body.getValue("messages").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive("Plan"), tail["reasoning_content"])
        assertEquals(JsonPrimitive("Mara <think>literal</think> "), tail["content"])
        assertEquals(JsonPrimitive(true), tail["partial"])
        val blank = buildRequest("kimi-k3", ReasoningLevel.HIGH, listOf(UIMessage.user("hi"), prefill("<think>  ")))
        assertEquals(1, blank.getValue("messages").jsonArray.size)
    }

    @Test
    fun historyVisibleContinuationAndSyntheticMessagesDoNotMoveTags() {
        val literal = "<think>Visible"
        val messages = listOf(prefill(literal), UIMessage.user("hi"), UIMessage.assistant(literal))
        val body = buildRequest("kimi-k3", ReasoningLevel.HIGH, messages)
        val history = body.getValue("messages").jsonArray
        assertFalse("partial" in history.first().jsonObject)
        assertEquals(JsonPrimitive(true), history.last().jsonObject["partial"])
        for (message in listOf(history.first(), history.last())) {
            assertFalse("reasoning_content" in message.jsonObject)
            assertEquals(JsonPrimitive(literal), message.jsonObject["content"])
        }
        val injected = UIMessage.assistant(literal).copy(isSynthetic = true)
        val injectedBody = buildRequest("kimi-k3", ReasoningLevel.HIGH, listOf(injected))
        val tail = injectedBody.getValue("messages").jsonArray.single().jsonObject
        assertFalse("partial" in tail)
        assertFalse("reasoning_content" in tail)
        assertEquals(JsonPrimitive(literal), tail["content"])
    }

    @Test
    fun otherGatewaysAndExplicitReasoningAreNotReinterpreted() {
        val literal = "<think>visible"
        for (host in listOf("openrouter.ai", "api.moonshot.cn.proxy.example", "gateway.example")) {
            val body = buildRequest("kimi-k3", ReasoningLevel.HIGH, listOf(prefill(literal)), host)
            val tail = body.getValue("messages").jsonArray.single().jsonObject
            assertFalse("partial" in tail)
            assertFalse("reasoning_content" in tail)
            assertEquals(JsonPrimitive(literal), tail["content"])
        }
        val explicit = prefill("").copy(parts = listOf(UIMessagePart.Reasoning("already native")))
        val body = buildRequest("kimi-k3", ReasoningLevel.HIGH, listOf(explicit))
        val tail = body.getValue("messages").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive("already native"), tail["reasoning_content"])
        assertEquals(JsonPrimitive(true), tail["partial"])
        assertEquals(JsonPrimitive(""), tail["content"])
    }

    @Test
    fun k3UsesOnlySupportedEffortsWithoutAThinkingSwitch() {
        for (model in listOf("kimi-k3", "kimi-k3.1-pro", "k3")) {
            for ((level, effort) in mapOf(
                ReasoningLevel.OFF to null, ReasoningLevel.AUTO to null, ReasoningLevel.LOW to "low",
                ReasoningLevel.MEDIUM to "high", ReasoningLevel.XHIGH to "high", ReasoningLevel.MAX to "max",
            )) {
                val body = buildRequest(model, level)
                assertFalse("thinking" in body)
                assertEquals(effort, body["reasoning_effort"]?.jsonPrimitive?.content)
            }
        }
    }

    // #1586: K2.6 思考开启时发送 thinking.keep = "all"（保留式思考）
    @Test
    fun `k2_6 sends thinking keep all when reasoning enabled`() {
        val body = buildRequest("kimi-k2.6", ReasoningLevel.HIGH)
        val thinking = body["thinking"]?.jsonObject
        assertEquals("enabled", thinking?.get("type")?.jsonPrimitive?.content)
        assertEquals("all", thinking?.get("keep")?.jsonPrimitive?.content)
    }

    // #1586: K2.6 关闭思考时不发送 keep（文档推荐 keep 与 enabled 搭配）
    @Test
    fun `k2_6 omits keep when reasoning disabled`() {
        val body = buildRequest("kimi-k2.6", ReasoningLevel.OFF)
        val thinking = body["thinking"]?.jsonObject
        assertEquals("disabled", thinking?.get("type")?.jsonPrimitive?.content)
        assertFalse(thinking?.containsKey("keep") == true)
    }

    // #1586: K2.5 不支持 keep 参数，即使思考开启也不发送
    @Test
    fun `k2_5 never sends keep`() {
        val body = buildRequest("kimi-k2.5", ReasoningLevel.HIGH)
        val thinking = body["thinking"]?.jsonObject
        assertEquals("enabled", thinking?.get("type")?.jsonPrimitive?.content)
        assertFalse(thinking?.containsKey("keep") == true)
    }
}
