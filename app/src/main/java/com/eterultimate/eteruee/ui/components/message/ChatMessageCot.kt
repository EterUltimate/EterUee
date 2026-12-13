package com.eterultimate.eteruee.ui.components.message

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEachIndexed
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.ui.modifier.shimmer
import com.eterultimate.eteruee.utils.extractThinkingTitle
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * 思考步骤类型，用于分组 Reasoning 和 Tool
 */
sealed interface ThinkingStep {
    data class ReasoningStep(
        val reasoning: UIMessagePart.Reasoning,
    ) : ThinkingStep

    data class ToolStep(
        val tool: UIMessagePart.Tool,
    ) : ThinkingStep
}

/** Preserve the first approval prompt and all following steps in both collapsed layouts. */
internal fun List<ThinkingStep>.visibleStepsWhenCollapsed(textStyle: Boolean): Int {
    val firstPending = indexOfFirst { it is ThinkingStep.ToolStep && it.tool.isPending }
    val required = if (firstPending < 0) 0 else size - firstPending
    val default = when {
        !textStyle -> minOf(size, 2)
        size == 1 -> 1
        else -> 0
    }
    return maxOf(required, default)
}

/**
 * 文本样式下思考链折叠后的一行摘要。
 *
 * 生成中显示正在进行的步骤，带加载动画：思考时显示思考标题和实时计时（没有标题时为"思考了 N 秒"），
 * 运行工具时显示工具标题；
 * 否则汇总思考时长和工具调用次数，例如"思考了 5.2 秒 · 调用了 3 个工具"。
 */
@Composable
fun ThinkingStepsSummary(
    steps: List<ThinkingStep>,
    loading: Boolean,
    modifier: Modifier = Modifier,
) {
    val activeStep = steps.lastOrNull()?.takeIf { loading && it.isRunning() }
    // 只在阶段变化时（换了思考标题、换了工具、进入汇总）播放切换动画；
    // 同一阶段内的更新（计时、流式参数）直接刷新，不触发动画
    AnimatedContent(
        targetState = activeStep,
        contentKey = { step ->
            when (step) {
                is ThinkingStep.ReasoningStep ->
                    "reasoning:${step.reasoning.createdAt}:${step.reasoning.reasoning.extractThinkingTitle()}"

                is ThinkingStep.ToolStep -> "tool:${step.tool.toolCallId}"
                else -> "finished"
            }
        },
        transitionSpec = {
            (slideInVertically { height -> height } + fadeIn())
                .togetherWith(slideOutVertically { height -> -height } + fadeOut())
                .using(SizeTransform(clip = true))
        },
        modifier = modifier,
    ) { step ->
        when (step) {
            is ThinkingStep.ReasoningStep -> ActiveReasoningSummary(reasoning = step.reasoning)

            is ThinkingStep.ToolStep -> {
                val tool = step.tool
                SummaryText(
                    text = toolStepTitle(tool),
                    loading = true,
                )
            }

            else -> SummaryText(text = finishedSummary(steps), loading = false)
        }
    }
}

@Composable
private fun SummaryText(text: String, loading: Boolean) {
    Text(
        text = text,
        style = summaryTextStyle(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.shimmer(isLoading = loading),
    )
}

/** 正在思考：有思考标题时显示"标题 3.2s"，否则显示"思考了 3.2 秒"，计时实时刷新 */
@Composable
private fun ActiveReasoningSummary(
    reasoning: UIMessagePart.Reasoning,
    modifier: Modifier = Modifier,
) {
    val duration by produceState(Clock.System.now() - reasoning.createdAt, reasoning.createdAt) {
        while (true) {
            value = Clock.System.now() - reasoning.createdAt
            delay(100)
        }
    }
    val title = reasoning.reasoning.extractThinkingTitle()
    val textStyle = summaryTextStyle()
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier.shimmer(isLoading = true),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title ?: stringResource(
                R.string.deep_thinking_seconds,
                duration.toDouble(DurationUnit.SECONDS).toFloat()
            ),
            style = textStyle,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        // 标题可能很长，计时单独放一个 Text，不会被省略号截掉
        if (title != null) {
            Text(
                text = duration.toString(DurationUnit.SECONDS, 1),
                style = textStyle,
                color = color,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun summaryTextStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontFamily = LocalTextStyle.current.fontFamily)

@Composable
private fun finishedSummary(steps: List<ThinkingStep>): String {
    val thinkingDuration = steps.fold(Duration.ZERO) { acc, step ->
        val reasoning = (step as? ThinkingStep.ReasoningStep)?.reasoning ?: return@fold acc
        val finishedAt = reasoning.finishedAt ?: return@fold acc
        acc + (finishedAt - reasoning.createdAt)
    }
    val hasReasoning = steps.any { it is ThinkingStep.ReasoningStep }
    val toolCount = steps.count { it is ThinkingStep.ToolStep }

    val parts = buildList {
        if (hasReasoning) {
            add(
                stringResource(
                    R.string.deep_thinking_seconds,
                    thinkingDuration.toDouble(DurationUnit.SECONDS).toFloat()
                )
            )
        }
        // 文案写成"Tools used: N"这种与单复数无关的形式，不用 plurals
        if (toolCount > 0) {
            add(stringResource(R.string.chain_of_thought_summary_tools, toolCount))
        }
    }
    return parts.joinToString(" · ").ifEmpty {
        stringResource(R.string.chain_of_thought_summary_steps, steps.size)
    }
}

/** 步骤是否还在进行中；等待审批的工具不算，它会单独显示出来 */
private fun ThinkingStep.isRunning(): Boolean = when (this) {
    is ThinkingStep.ReasoningStep -> reasoning.finishedAt == null
    is ThinkingStep.ToolStep -> !tool.isExecuted && !tool.isPending
}

/**
 * 消息部分块类型，用于保持渲染顺序
 */
sealed interface MessagePartBlock {
    data class ThinkingBlock(val steps: List<ThinkingStep>) : MessagePartBlock
    data class ContentBlock(val part: UIMessagePart, val index: Int) : MessagePartBlock
}

/**
 * 将 parts 分组成 ThinkingBlock 和 ContentBlock
 * 连续的 Reasoning 和 Tool 会被分组到一个 ThinkingBlock 中
 */
fun List<UIMessagePart>.groupMessageParts(): List<MessagePartBlock> {
    val result = mutableListOf<MessagePartBlock>()
    var currentThinkingSteps = mutableListOf<ThinkingStep>()

    fun flushThinkingSteps() {
        if (currentThinkingSteps.isNotEmpty()) {
            result.add(MessagePartBlock.ThinkingBlock(currentThinkingSteps.toList()))
            currentThinkingSteps = mutableListOf()
        }
    }

    this.fastForEachIndexed { index, part ->
        when (part) {
            is UIMessagePart.Reasoning -> {
                currentThinkingSteps.add(ThinkingStep.ReasoningStep(part))
            }

            is UIMessagePart.Tool -> {
                currentThinkingSteps.add(ThinkingStep.ToolStep(part))
            }

            is UIMessagePart.Text if part.text.isEmpty() -> Unit

            else -> {
                flushThinkingSteps()
                result.add(MessagePartBlock.ContentBlock(part, index))
            }
        }
    }
    flushThinkingSteps()
    return result
}
