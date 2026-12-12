package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.WorldInfo
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoEntry
import com.eterultimate.eteruee.roleplay.data.tavern.TavernWorldInfoCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class WorldInfoScannerTest {
    @Test fun sharedScanRespectsEntryDepthTriggersAndWholeWords() = runBlocking {
        val scanner = WorldInfoScanner(listOf("Alice", "ALICED", "new"), Character(description = "tea"))
        val key = WorldInfoEntry(key = "alice", matchWholeWords = JsonPrimitive(true))
        val first = WorldInfo(scanDepth = 2, entries = listOf(
            key, key.copy(triggers = listOf("regenerate")), key.copy(enabled = false),
            key.copy(scanDepthOverride = JsonPrimitive(3), content = "deep"),
            key.copy(key = "tea", matchCharacterDescription = true, content = "card"),
        ))
        assertEquals(listOf("deep", "card"), scanner.scan(first).map { it.content })
        val second = WorldInfo(scanDepth = 3, entries = listOf(key, key.copy(caseSensitive = JsonPrimitive(true))))
        assertEquals(listOf(key), scanner.scan(second))
    }

    @Test fun selectiveModesAndKeysSurviveExport() {
        val book = TavernWorldInfoCodec.decode("""
            {"entries":{"1":{"uid":1,"key":["red","blue"],"keysecondary":["sky","ocean"],
            "selective":true,"selectiveLogic":3,"content":"test"}}}
        """)
        val restored = TavernWorldInfoCodec.decode(TavernWorldInfoCodec.encodeWorldInfo(book)).entries.single()
        assertEquals(listOf("red", "blue"), restored.keys)
        assertEquals(3, restored.selectiveLogic)
        val scanner = WorldInfoScanner(listOf("blue sky"))
        assertTrue(scanner.matches(restored.copy(selectiveLogic = 0)))
        assertTrue(scanner.matches(restored.copy(selectiveLogic = 1)))
        assertFalse(scanner.matches(restored.copy(selectiveLogic = 2)))
        assertFalse(scanner.matches(restored))
    }

    @Test fun worldDepthAndRoleAreAppliedToPrompt() {
        val chat = ChatMetadata(characterId = Uuid.random())
        val assembled = RoleplayRequestBuilder.build(
            chat, null, Model("test"),
            listOf(ChatMessage(role = MessageRole.USER, content = "next")),
            temperature = 0.7f, maxTokens = 100,
            world = listOf(
                WorldInfoEntry(content = "after", tavernPosition = 4, depth = 0),
                WorldInfoEntry(content = "before", tavernPosition = 4, depth = 1, role = 2)
            ),
        )
        assertEquals(listOf(MessageRole.ASSISTANT, MessageRole.USER, MessageRole.SYSTEM), assembled.request.messages.map { it.role })
    }
}
