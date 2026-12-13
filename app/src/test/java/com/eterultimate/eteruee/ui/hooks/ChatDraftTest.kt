package com.eterultimate.eteruee.ui.hooks

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.data.model.ChatDraft
import com.eterultimate.eteruee.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ChatDraftTest {
    private fun editing(parts: List<UIMessagePart>) = ChatInputState().apply {
        editingMessage = Uuid.random()
        setContents(parts)
    }

    @Test
    fun `editing draft round trips through json`() {
        val image = UIMessagePart.Image("file:///old.png")
        val added = UIMessagePart.Image("file:///new.png")
        val state = editing(listOf(UIMessagePart.Reasoning("thought"), UIMessagePart.Text("answer")))
        state.textContent.setTextAndPlaceCursorAtEnd("edited")

        val json = JsonInstant.encodeToString(state.toDraft())
        val restored = ChatInputState().apply { restoreDraft(JsonInstant.decodeFromString<ChatDraft>(json)) }

        assertEquals(state.editingMessage, restored.editingMessage)
        assertEquals(state.getContents(), restored.getContents())

        val withAttachments = editing(listOf(UIMessagePart.Text("answer"), image))
        withAttachments.messageContent = withAttachments.messageContent + added
        val draft = withAttachments.toDraft()
        val restoredAttachments = ChatInputState().apply { restoreDraft(draft) }

        assertFalse(restoredAttachments.shouldDeleteFileOnRemove(image))
        assertTrue(restoredAttachments.shouldDeleteFileOnRemove(added))
        assertEquals(setOf(added.url), draft.ownedFileUrls())
    }

    @Test
    fun `draft of missing message keeps text and new attachments`() {
        val original = UIMessagePart.Image("file:///old.png")
        val added = UIMessagePart.Image("file:///new.png")
        val draft = ChatDraft(
            text = "edited",
            parts = listOf(original, added),
            editingMessageId = Uuid.random(),
            editingParts = listOf(UIMessagePart.Text("answer"), original),
        )

        assertEquals(ChatDraft(text = "edited", parts = listOf(added)), draft.withoutEditing())
    }

    @Test
    fun `cleared input is an empty draft`() {
        val state = ChatInputState()
        state.setMessageText("hello")
        state.clearInput()

        assertTrue(state.toDraft().isEmpty())
    }

    @Test
    fun quickMessagesAppendOnTheirOwnLines() {
        val input = ChatInputState()
        input.appendText("one")
        input.appendText("two\n")
        input.appendText("three")
        assertEquals("one\ntwo\nthree", input.textContent.text.toString())
    }
}
