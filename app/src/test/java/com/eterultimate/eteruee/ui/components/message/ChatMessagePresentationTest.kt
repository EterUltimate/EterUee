package com.eterultimate.eteruee.ui.components.message

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.TokenUsage
import com.eterultimate.eteruee.ai.ui.ToolApprovalState
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import kotlinx.datetime.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatMessagePresentationTest {
    private val reasoning = ThinkingStep.ReasoningStep(UIMessagePart.Reasoning("..."))
    private val pending = ThinkingStep.ToolStep(
        UIMessagePart.Tool("call", "tool", "{}", approvalState = ToolApprovalState.Pending)
    )

    @Test
    fun approvalRequestsStayVisibleInBothStyles() {
        val steps = listOf(reasoning, pending, reasoning, reasoning)
        assertEquals(3, steps.visibleStepsWhenCollapsed(textStyle = true))
        assertEquals(3, steps.visibleStepsWhenCollapsed(textStyle = false))
    }

    @Test
    fun textStyleShowsSingleStepAndSummarizesMultipleSteps() {
        val steps = listOf(reasoning, reasoning, reasoning)
        assertEquals(1, steps.take(1).visibleStepsWhenCollapsed(textStyle = true))
        assertEquals(0, steps.visibleStepsWhenCollapsed(textStyle = true))
        assertEquals(2, steps.visibleStepsWhenCollapsed(textStyle = false))
    }

    @Test
    fun emptyTextDoesNotInterruptStepsAndOriginalIndexIsPreserved() {
        val answer = UIMessagePart.Text("answer")
        val parts = listOf(reasoning.reasoning, UIMessagePart.Text(""), pending.tool, answer)
        assertEquals(
            listOf(
                MessagePartBlock.ThinkingBlock(listOf(reasoning, pending)),
                MessagePartBlock.ContentBlock(answer, 3),
            ),
            parts.groupMessageParts(),
        )
    }

    @Test
    fun lastRequestDeterminesContextAndAllRequestsDetermineSpeed() {
        val total = TokenUsage(promptTokens = 380, completionTokens = 40, cachedTokens = 150)
        val last = TokenUsage(promptTokens = 190, completionTokens = 10, cachedTokens = 90)
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = emptyList(),
            usage = total,
            lastUsage = last,
            stepCount = 3,
            createdAt = LocalDateTime(2026, 1, 1, 1, 0, 0),
            finishedAt = LocalDateTime(2026, 1, 1, 1, 0, 2),
        )
        val stats = checkNotNull(message.nerdStats())
        assertEquals(total, stats.total)
        assertEquals(last, stats.lastUsage)
        assertEquals(3, stats.steps)
        assertEquals(200, stats.contextTokens)
        assertEquals(20f, stats.tps)
    }

    @Test
    fun oldMessagesWithoutStepMetadataUseTotalAndHideUnavailableTiming() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList())
        assertNull(message.nerdStats())
        val stats = checkNotNull(message.copy(usage = TokenUsage(22, 9)).nerdStats())
        assertEquals(1, stats.steps)
        assertEquals(31, stats.contextTokens)
        assertNull(stats.tps)
    }
}
