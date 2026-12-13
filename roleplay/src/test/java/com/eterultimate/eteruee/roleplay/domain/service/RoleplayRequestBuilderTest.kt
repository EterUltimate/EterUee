package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.roleplay.data.local.entity.PresetEntity
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.InsertionPosition
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoEntry
import com.eterultimate.eteruee.roleplay.data.tavern.TavernPresetCodec
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RoleplayRequestBuilderTest {
    private val character = Character(name = "Alice", systemPrompt = "prefix {{original}}")
    private val chat = ChatMetadata(characterId = character.id, variables = mapOf("state" to "ok"))
    private fun make(prompts: String): RoleplayRequest {
        val preset = TavernPresetCodec.decode("""{"prompts":[$prompts],"flag":"true","custom":null}""")
        val restored = PresetEntity.toModel(PresetEntity.fromModel(preset))
        assertEquals("true", restored.parameters["flag"])
        assertEquals(JsonNull, restored.parameters["custom"])
        return RoleplayRequestBuilder.build(
            chat = chat, character = character, model = Model("test"),
            history = listOf(ChatMessage(role = MessageRole.USER, content = "hello")),
            temperature = 0.8f, maxTokens = 100, preset = restored,
            world = listOf(WorldInfoEntry(content = "context", position = InsertionPosition.BEFORE_LAST_USER_MESSAGE))
        )
    }

    @Test fun onlyHiddenAssistantEntriesCanSeedNativeReasoning() {
        for (id in listOf("prefill", "bias", "continuePrefill")) {
            val request = make("""
                {"identifier":"chatHistory"},
                {"identifier":"$id","role":"assistant","content":"<think>Reply as {{char}}"}
            """).request
            val tail = request.messages.last()
            assertEquals(id == "prefill", tail.hiddenPrefill)
            assertEquals("<think>Reply as Alice", tail.toText())
            assertTrue(request.messages.dropLast(1).none { it.hiddenPrefill })
        }
        val history = listOf(ChatMessage(role = MessageRole.ASSISTANT, content = "<think>visible"))
        val continued = RoleplayRequestBuilder.build(
            chat, character, Model("kimi-k3"), history, 0.7f, 50, trigger = "continue"
        )
        assertFalse(continued.request.messages.last().hiddenPrefill)
    }

    @Test fun nativeToolEntriesSurvivePersistenceAndUseMatchingCalls() {
        val result = make("""
            {"identifier":"main","role":"system","content":"original","fields":{"custom":"kept"}},
            {"name":"definition","role":"tool_definition","content":"Read {{char}}","fields":{"name":"read_state"}},
            {"name":"call","role":"assistant","fields":{"tool_calls":[
                {"id":"c","function":{"name":"read_state","arguments":{"name":"{{char}}"}}}]}},
            {"name":"response","role":"tool","content":"{{getvar::state}}","fields":{"tool_call_id":"c"}}
        """)
        val request = result.request
        val tool = request.tools.single()
        assertTrue(tool.needsApproval)
        assertEquals("Read Alice", tool.description)
        val text = request.messages.first().parts.single() as UIMessagePart.Text
        assertEquals("prefix original", text.text)
        assertEquals(JsonPrimitive("kept"), text.metadata?.get("custom"))
        val call = request.messages[1].parts.single() as UIMessagePart.Tool
        assertEquals("read_state", call.toolName)
        assertEquals("""{"name":"Alice"}""", call.input)
        assertEquals("ok", (call.output.single() as UIMessagePart.Text).text)
        assertEquals("context", (request.messages[2].parts.single() as UIMessagePart.Text).text)
        assertEquals(MessageRole.USER, request.messages.last().role)
        assertEquals(result.sources.size, request.messages.size)
        assertEquals("definition", result.toolSources["read_state"])
        assertEquals(JsonPrimitive("test"), result.payload()["model"])
    }

    @Test fun contextLimitKeepsInstructionsAndLatestTurnWithSourcesInSync() {
        val history = listOf(
            ChatMessage(role = MessageRole.USER, content = "old"),
            ChatMessage(role = MessageRole.ASSISTANT, content = "very old".repeat(100)),
            ChatMessage(role = MessageRole.USER, content = "current")
        )
        val request = RoleplayRequestBuilder.build(
            chat = chat, character = null, model = Model("test"), history = history,
            temperature = 0.7f, maxTokens = 10, systemPrompt = "stay",
        )
        val reduced = request.fitHistory(history, 40, TokenServiceImpl())
        assertEquals(listOf("stay", "current"), reduced.request.messages.map {
            (it.parts.single() as UIMessagePart.Text).text
        })
        assertEquals(listOf(request.sources.first(), request.sources.last()), reduced.sources)
        assertSame(request, request.fitHistory(history, 10000, TokenServiceImpl()))
    }

    @Test fun invalidFieldOverridesOrAmbiguousExpansionAreRejectedWithEntryName() {
        for (fields in listOf("""{"role":"user"}""", """{"{{char}}":1,"Alice":2}""", """{"tool_calls":[{}]}""")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                make("""{"name":"invalid","role":"assistant","fields":$fields}""")
            }
            assertTrue(error.message.orEmpty().contains("invalid"))
        }
    }
}
