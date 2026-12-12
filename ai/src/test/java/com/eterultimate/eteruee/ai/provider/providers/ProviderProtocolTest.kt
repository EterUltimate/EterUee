package com.eterultimate.eteruee.ai.provider.providers

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.provider.BalanceOption
import com.eterultimate.eteruee.ai.provider.BalanceQueryMethod
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.provider.providers.chatgpt.parseCodexModels
import com.eterultimate.eteruee.ai.provider.providers.google.InteractionsAPI
import com.eterultimate.eteruee.ai.provider.providers.google.interactionsUrl
import com.eterultimate.eteruee.ai.provider.providers.openai.ResponseAPI
import com.eterultimate.eteruee.ai.ui.MessageChunk
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessageChoice
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.ai.util.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderProtocolTest {
    private fun client(reply: String, inspect: (Request) -> Unit = {}): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(reply.toResponseBody())
                .build()
        }
        .build()

    @Test
    fun postBalanceUsesTheSameKeyInBodyAndHeader() = runBlocking {
        val http = client("""{"balance_infos":[{"total_available":"123.45"}]}""") { request ->
            assertEquals("POST", request.method)
            assertEquals("https://example.org/v1/platform/balance", request.url.toString())
            assertEquals("Bearer test-token", request.header("Authorization"))
            val body = requireNotNull(request.body)
            assertEquals("json", body.contentType()?.subtype)
            val jsonText = Buffer().also { body.writeTo(it) }.readUtf8()
            assertEquals("""{"token":"test-token","api":"https://example.org/v1"}""", jsonText)
        }
        val setting = ProviderSetting.OpenAI(
            apiKey = "test-token", baseUrl = "https://example.org/v1",
            balanceOption = BalanceOption(
                enabled = true,
                method = BalanceQueryMethod.POST,
                apiPath = "/platform/balance",
                body = """{"token":"{{apiKey}}","api":"{{baseUrl}}"}""",
                resultPath = "balance_infos[0].total_available"
            )
        )
        assertEquals("123.45", OpenAIProvider(http).getBalance(setting))
    }

    @Test
    fun modelListSkipsUnsupportedModelsAndFallsBackToId() = runBlocking {
        val http = client("""
            {"models":[
              {"name":"models/incomplete"},
              {"supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-4","supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent())
        val models = GoogleProvider(http).listModels(ProviderSetting.Google(apiKey = "test"))
        assertEquals("gemini-4", models.single().displayName)
    }

    @Test
    fun interactionsUsesCorrectVertexRegionAndXhighEffort() {
        val vertex = ProviderSetting.Google(vertexAI = true, useServiceAccount = true, projectId = "demo")
        assertEquals(
            "https://aiplatform.eu.rep.googleapis.com/v1/projects/demo/locations/eu/interactions",
            vertex.copy(location = "eu").interactionsUrl()
        )
        assertEquals(
            "https://aiplatform.googleapis.com/v1/projects/demo/locations/global/interactions",
            vertex.copy(location = "global").interactionsUrl()
        )
        val params = TextGenerationParams(
            Model(modelId = "gemini-3-pro-preview", abilities = listOf(ModelAbility.REASONING)),
            reasoningLevel = ReasoningLevel.XHIGH,
        )
        val messages = listOf(UIMessage.user("Hello"))
        val body = InteractionsAPI(client("{}")).buildRequestBody(messages, params, false)
        assertEquals("xhigh", body.getValue("generation_config").jsonObject.getValue("thinking_level").jsonPrimitive.content)
        val generated = GoogleProvider(client("{}")).buildCompletionRequestBody(messages, params)
        val config = generated.getValue("generationConfig").jsonObject.getValue("thinkingConfig").jsonObject
        assertEquals("xhigh", config.getValue("thinkingLevel").jsonPrimitive.content)
    }

    @Test
    fun googleStandaloneSignatureSurvivesAnEmptyDelta() {
        val provider = GoogleProvider(client("{}"))
        val delta = provider.parseMessagePart(json.parseToJsonElement("""{"thoughtSignature":"sig"}""").jsonObject)
        val result = UIMessage.assistant("hello") + chunk(delta)
        val part = provider.buildContents(listOf(result)).single().jsonObject.getValue("parts").jsonArray.single()
        assertEquals("sig", part.jsonObject.getValue("thoughtSignature").jsonPrimitive.content)
    }

    @Test
    fun searchTraceReplaysSignedServerStepsAndFunctionCalls() {
        val provider = GoogleProvider(client("{}"))
        for (trace in listOf("gemini-search-tool", "gemini-search-continue")) {
            val path = "/stream-traces/generated/google-generateContent/$trace/events.jsonl"
            val lines = requireNotNull(javaClass.getResourceAsStream(path)).bufferedReader().use { it.readLines() }
            val parts = lines.filter { it.isNotBlank() }.flatMap { line ->
                val event = json.parseToJsonElement(line).jsonObject.getValue("data").jsonPrimitive.content
                json.parseToJsonElement(event).jsonObject["candidates"]?.jsonArray.orEmpty().flatMap { candidate ->
                    candidate.jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                }
            }.map { it.jsonObject }
            val expected = parts.mapNotNull { it["thoughtSignature"] }
            assertTrue(expected.isNotEmpty())
            val message = parts.fold(UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())) { acc, part ->
                val parsed = provider.parseMessagePart(part)
                val executed = if (parsed is UIMessagePart.Tool) {
                    parsed.copy(output = listOf(UIMessagePart.Text("ok")))
                } else parsed
                acc + chunk(executed)
            }
            val replayed = provider.buildContents(listOf(message)).flatMap { it.jsonObject.getValue("parts").jsonArray }
            assertEquals(trace, expected, replayed.mapNotNull { it.jsonObject["thoughtSignature"] })
        }
    }

    private fun chunk(part: UIMessagePart): MessageChunk {
        val delta = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(part))
        return MessageChunk("id", "model", listOf(UIMessageChoice(0, delta, null, null)))
    }

    @Test
    fun claudeRedactedThinkingRoundTripsWithoutRewritingThePayload() {
        val provider = ClaudeProvider(client("{}"))
        val content = json.parseToJsonElement(
            """[{"type":"thinking","thinking":"think","signature":"sig"},{"type":"redacted_thinking","data":"opaque"}]"""
        ).jsonArray
        val parsed = provider.parseMessage(content)
        val body = provider.buildMessageRequest(
            ProviderSetting.Claude(promptCaching = false), listOf(parsed), TextGenerationParams(Model("test"))
        )
        assertEquals(content, body.getValue("messages").jsonArray.single().jsonObject["content"])
    }

    @Test
    fun codexModelVisibilityAndDeveloperMessagesRespectAccountMode() {
        val models = parseCodexModels("""{"models":[{"slug":"show","visibility":"list"},{"slug":"hidden"}]}""")
        assertEquals("show", models.single().modelId)
        val body = ResponseAPI(client("{}")).buildRequestBody(
            ProviderSetting.OpenAI(useChatGptAccount = true),
            listOf(UIMessage.system("context"), UIMessage.user("hello")),
            TextGenerationParams(models.single(), temperature = 0.2f, topP = 0.3f, maxTokens = 10),
            stream = true
        )
        assertFalse(body.keys.any { it in setOf("instructions", "temperature", "top_p", "max_output_tokens") })
        assertEquals("developer", body.getValue("input").jsonArray.first().jsonObject.getValue("role").jsonPrimitive.content)
        assertTrue("include" in body)
    }
}
