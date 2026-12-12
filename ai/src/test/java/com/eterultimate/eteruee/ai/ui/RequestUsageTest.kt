package com.eterultimate.eteruee.ai.ui

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.TokenUsage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestUsageTest {
    private val assistant = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())

    @Test
    fun streamingSnapshotsAndRetriesDoNotDoubleCount() {
        val first = RequestUsage(null).applyTo(assistant, TokenUsage(10, 4, 2))
        val attempt = RequestUsage(first)
        val partial = attempt.applyTo(first, TokenUsage(30, 1))
        val complete = attempt.applyTo(partial, TokenUsage(completionTokens = 7))
        assertEquals(TokenUsage(40, 11, 2, 51), complete.usage)
        assertEquals(TokenUsage(30, 7, 0, 37), complete.lastUsage)
        assertEquals(2, complete.stepCount)
        val retry = RequestUsage(first).applyTo(first, TokenUsage(30, 7))
        assertEquals(complete, retry)
        assertNull(RequestUsage(complete).applyTo(complete, null).lastUsage)
    }

    @Test
    fun signaturesOnEmptyDeltasSealPreviousBlock() {
        for (key in listOf("signature", "thoughtSignature")) {
            val signature = buildJsonObject { put(key, "opaque") }
            val parts = listOf(UIMessagePart.Text("one"), UIMessagePart.Text("", signature), UIMessagePart.Text("two"))
            val result = parts.fold(listOf(assistant)) { messages, part ->
                val delta = assistant.copy(parts = listOf(part))
                messages.handleMessageChunk(MessageChunk("id", "model", listOf(UIMessageChoice(0, delta, null, null))))
            }
            assertEquals(listOf(UIMessagePart.Text("one", signature), UIMessagePart.Text("two")), result.last().parts)
        }
    }
}
