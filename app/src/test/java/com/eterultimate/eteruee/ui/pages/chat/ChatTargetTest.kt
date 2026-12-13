package com.eterultimate.eteruee.ui.pages.chat

import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.getCurrentAssistant
import com.eterultimate.eteruee.data.datastore.getCurrentChatModel
import com.eterultimate.eteruee.data.model.Assistant
import com.eterultimate.eteruee.data.model.Conversation
import com.eterultimate.eteruee.ui.hooks.ChatInputState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ChatTargetTest {
    private val leftModel = Model("left", "Left")
    private val rightModel = Model("right", "Right")
    private val left = Assistant(chatModelId = leftModel.id, enableWebSearch = true)
    private val right = Assistant(chatModelId = rightModel.id)
    private val settings = Settings(
        chatModelId = rightModel.id,
        assistantId = right.id,
        assistants = listOf(right, left),
        providers = listOf(ProviderSetting.OpenAI(models = listOf(leftModel, rightModel))),
    )
    private val target = ChatTarget(left.id, leftModel.id)

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun globalSelectionAndStreamChunksDoNotChangeChatSettingsButMovingDoes() = runTest {
        val global = MutableStateFlow(settings)
        val session = MutableStateFlow(Conversation(assistantId = left.id, title = "", messageNodes = emptyList()))
        val values = mutableListOf<Settings>()
        val collection = launch { global.forConversation(session).toList(values) }
        runCurrent()
        assertEquals(leftModel, values.single().getCurrentChatModel())
        assertTrue(values.single().getCurrentAssistant().enableWebSearch)
        global.value = settings.copy(assistantId = left.id)
        runCurrent()
        session.value = session.value.copy(title = "New title")
        runCurrent()
        assertEquals(1, values.size)
        session.value = session.value.copy(assistantId = right.id)
        runCurrent()
        assertEquals(listOf(left.id, right.id), values.map { it.assistantId })
        assertEquals(rightModel, values.last().getCurrentChatModel())
        assertFalse(values.last().getCurrentAssistant().enableWebSearch)
        assertEquals(left.id, global.value.assistantId)
        collection.cancelAndJoin()
    }

    @Test
    fun bothSendModesAndEditsRequireLoadedConversationAndMatchingAssistant() {
        for (needsModel in listOf(true, false)) {
            assertFalse(target.accepts(ChatLoadState.Loading, left.id, settings, needsModel))
            assertFalse(target.accepts(ChatLoadState.Failed, left.id, settings, needsModel))
            assertFalse(target.accepts(ChatLoadState.Ready, left.id, settings.copy(init = true), needsModel))
            assertFalse(target.accepts(ChatLoadState.Ready, right.id, settings, needsModel))
            val missing = settings.copy(assistants = listOf(right))
            assertFalse(target.accepts(ChatLoadState.Ready, left.id, missing, needsModel))
            assertTrue(target.accepts(ChatLoadState.Ready, left.id, settings, needsModel))
        }
    }

    @Test
    fun staleOrRemovedModelBlocksGenerationAndGlobalModelIsOnlyUsedIfUnset() {
        val changed = settings.copy(assistants = listOf(right, left.copy(chatModelId = null)))
        assertFalse(target.accepts(ChatLoadState.Ready, left.id, changed, true))
        assertTrue(ChatTarget(left.id, rightModel.id).accepts(ChatLoadState.Ready, left.id, changed, true))
        val missing = settings.copy(providers = emptyList())
        assertFalse(target.accepts(ChatLoadState.Ready, left.id, missing, true))
        assertTrue(target.accepts(ChatLoadState.Ready, left.id, missing, false))
    }

    @Test
    fun saveAcknowledgementOnlyClearsTheExactSubmittedDraft() {
        val input = ChatInputState()
        input.setMessageText("first")
        val sent = input.toDraft()
        input.setMessageText("second")
        assertFalse(input.clearIfUnchanged(sent))
        assertEquals("second", input.toDraft().text)
        input.restoreDraft(sent)
        input.messageContent = listOf(UIMessagePart.Image("file:///new.png"))
        assertFalse(input.clearIfUnchanged(sent))
        input.restoreDraft(sent)
        input.editingMessage = Uuid.random()
        assertFalse(input.clearIfUnchanged(sent))
        assertTrue(input.clearIfUnchanged(input.toDraft()))
        assertTrue(input.toDraft().isEmpty())
    }
}
