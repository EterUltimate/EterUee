package com.eterultimate.eteruee.ui.pages.chat

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.utils.toLocalString
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDateTime
import kotlin.uuid.Uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationExportTest {
    private val conversation = Conversation(assistantId = Uuid.random(), title = "Test <1>", messageNodes = emptyList())
    private val message = UIMessage(
        role = MessageRole.ASSISTANT,
        createdAt = LocalDateTime(2026, 1, 2, 13, 45, 10),
        parts = listOf(UIMessagePart.Reasoning("first\nsecond"), UIMessagePart.Text("answer & <text>")),
    )

    @Test
    fun markdownIncludesOriginalTimeAndQuotesEachReasoningLine() {
        val markdown = buildMarkdownExport(conversation, listOf(message))
        val time = message.createdAt.toJavaLocalDateTime().toLocalString()
        assertTrue(markdown.contains("**Assistant** · *$time*:"))
        assertTrue(markdown.contains("> first\n> second\n"))
        assertTrue(markdown.contains("answer & <text>"))
    }

    @Test
    fun htmlIsEscapedAndRespectsReasoningChoice() {
        val html = buildChatExportHtml(conversation, listOf(message).forExport(includeReasoning = false))
        assertTrue(html.contains("Test &lt;1&gt;"))
        assertTrue(html.contains("answer &amp; &lt;text&gt;"))
        assertFalse(html.contains("first\nsecond"))
        assertFalse(html.contains("<blockquote>"))
    }

    @Test
    fun omitReasoningAlsoFiltersToolOutputWithoutChangingOriginalMessages() {
        val reasoning = UIMessagePart.Reasoning("private notes")
        val answer = UIMessagePart.Text("result")
        val tool = UIMessagePart.Tool("id", "example", "{}", output = listOf(reasoning, answer))
        val original = listOf(message.copy(parts = listOf(reasoning)), message.copy(parts = listOf(tool)))
        val filtered = original.forExport(includeReasoning = false)
        assertEquals(listOf(answer), (filtered.single().parts.single() as UIMessagePart.Tool).output)
        assertEquals(listOf(reasoning, answer), tool.output)
        assertEquals(original, original.forExport(includeReasoning = true))
    }
}
