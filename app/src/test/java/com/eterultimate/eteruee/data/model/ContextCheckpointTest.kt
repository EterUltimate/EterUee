package com.eterultimate.eteruee.data.model

import com.eterultimate.eteruee.ai.core.TokenUsage
import com.eterultimate.eteruee.ai.ui.UIMessage
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class ContextCheckpointTest {
    private val first = UIMessage.user("original").toMessageNode().copy(isFavorite = true)
    private val last = UIMessage.assistant("answer").copy(
        usage = TokenUsage(980, 20),
        lastUsage = TokenUsage(70, 10),
        stepCount = 3,
    ).toMessageNode()
    private val chat = Conversation.ofId(Uuid.random(), messages = listOf(first, last))

    @Test fun retainBranchesAndRestoreHistoryWhenSummaryRemoved() {
        val fork = first.copy(messages = first.messages + UIMessage.user("alternate"))
        val source = chat.copy(messageNodes = listOf(fork, last))
        val result = source.insertContextCheckpoint(fork.id, "summary")!!
        assertSame(fork, result.messageNodes.first())
        assertSame(last, result.messageNodes.last())
        assertEquals(listOf("summary", "answer"), result.currentMessages.activeContext().map { it.toText() })
        val restored = result.messageNodes.filterNot { it.currentMessage.isContextCheckpoint }
        assertEquals(source.messageNodes, restored)
        assertEquals(source.currentMessages, restored.map { it.currentMessage }.activeContext())
        assertNull(source.insertContextCheckpoint(Uuid.random(), "stale"))
    }

    @Test fun latestSummaryWinsAndDoesNotShowUpAsPreview() {
        val once = chat.insertContextCheckpoint(first.id, "earlier")!!
        val twice = once.insertContextCheckpoint(last.id, "latest")!!
        assertEquals("latest", twice.currentMessages.activeContext().single().toText())
        assertEquals("answer", twice.computePreview())
        assertFalse(twice.canAutoCompress(100, 0.8f))
        val withHint = twice.currentMessages.activeContext().withContinuationHint()
        assertTrue(withHint.single().toText().length > "latest".length)
        val newTurn = twice.currentMessages + UIMessage.user("next")
        assertSame(newTurn, newTurn.withContinuationHint())
    }

    @Test fun thresholdUsesOnlyTheMostRecentRequest() {
        assertTrue(chat.canAutoCompress(100, 0.8f))
        assertFalse(chat.canAutoCompress(100, 0.9f))
        assertFalse(chat.canAutoCompress(0, 0.9f))
        assertNull(last.currentMessage.copy(lastUsage = null).contextTokens())
    }
}
