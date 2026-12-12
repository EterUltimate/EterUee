package com.eterultimate.eteruee.ai.provider.providers

import com.eterultimate.eteruee.ai.core.InputSchema
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.provider.BuiltInTools
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ModelAbility
import com.eterultimate.eteruee.ai.provider.TextGenerationParams
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.util.json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiToolSchemaTest {
    private val provider = GoogleProvider(OkHttpClient())
    private val properties = json.parseToJsonElement(
        """{"title":{"type":"string","enum":["a","b"]},"format":{"type":"object","additionalProperties":true}}"""
    ).jsonObject
    private val tool = Tool(
        name = "write", description = "Write a title",
        parameters = { InputSchema.Obj(properties, required = listOf("title")) },
        execute = { emptyList() },
    )

    private fun body(
        host: String = "generativelanguage.googleapis.com",
        modelId: String = "gemini-4-hydrogen",
        builtIns: Set<BuiltInTools> = setOf(BuiltInTools.Search),
        functions: List<Tool> = listOf(tool),
    ) = provider.buildCompletionRequestBody(
        listOf(UIMessage.user("hello")),
        TextGenerationParams(
            Model(modelId = modelId, abilities = listOf(ModelAbility.TOOL), tools = builtIns),
            tools = functions,
        ),
        host,
    )

    private fun declaration(body: JsonObject) = body.getValue("tools").jsonArray.first().jsonObject
        .getValue("functionDeclarations").jsonArray.single().jsonObject

    @Test fun mixedToolsKeepJsonSchemaAndRequestServerStepsOnGoogleAndVertex() {
        for (host in listOf("generativelanguage.googleapis.com", "aiplatform.googleapis.com")) {
            for (id in listOf("gemini-3.8-flash", "gemini-4-hydrogen")) {
                val request = body(host, id)
                val declaration = declaration(request)
                val schema = declaration.getValue("parametersJsonSchema").jsonObject
                assertEquals("object", schema.getValue("type").jsonPrimitive.content)
                assertEquals(properties, schema.getValue("properties"))
                assertEquals("title", schema.getValue("required").jsonArray.single().jsonPrimitive.content)
                assertFalse("parameters" in declaration)
                assertEquals(2, request.getValue("tools").jsonArray.size)
                assertEquals("true", request.getValue("toolConfig").jsonObject
                    .getValue("includeServerSideToolInvocations").jsonPrimitive.content)
            }
        }
    }

    @Test fun preserveLegacyModelsAndThirdPartyGateways() {
        for (request in listOf(
            body(modelId = "gemini-2.5-pro"),
            body(modelId = "gemini-30-custom"),
            body(host = "generativelanguage.googleapis.com.gateway.example"),
            body(host = "proxy.example"),
        )) {
            val declaration = declaration(request)
            assertTrue("parameters" in declaration)
            assertFalse("parametersJsonSchema" in declaration)
            assertFalse("toolConfig" in request)
        }
    }

    @Test fun noExtraConfigForSingleToolSourcesOrUnsupportedBuiltIns() {
        assertFalse("toolConfig" in body(functions = emptyList()))
        assertFalse("toolConfig" in body(builtIns = emptySet()))
        assertFalse("toolConfig" in body(builtIns = setOf(BuiltInTools.ImageGeneration)))
        assertTrue("toolConfig" in body(builtIns = setOf(BuiltInTools.UrlContext)))
        val noArgs = declaration(body(functions = listOf(tool.copy(parameters = { null }))))
        assertFalse("parametersJsonSchema" in noArgs)
        assertFalse("parameters" in noArgs)
    }
}
