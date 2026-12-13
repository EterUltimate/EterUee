package com.eterultimate.eteruee.ai.ui

import com.eterultimate.eteruee.ai.core.TokenUsage
import com.eterultimate.eteruee.ai.core.merge

/** One accumulator per request attempt. Provider chunks are partial snapshots, not increments. */
class RequestUsage(private val previous: UIMessage?) {
    private var current: TokenUsage? = null

    fun applyTo(message: UIMessage, snapshot: TokenUsage?): UIMessage {
        if (snapshot != null) current = current.merge(snapshot)
        val base = previous?.takeIf { it.id == message.id }
        val step = current
        val totals = base?.usage
        return message.copy(
            usage = when {
                step == null -> totals
                totals == null -> step
                else -> TokenUsage(
                    promptTokens = totals.promptTokens + step.promptTokens,
                    completionTokens = totals.completionTokens + step.completionTokens,
                    cachedTokens = totals.cachedTokens + step.cachedTokens,
                    totalTokens = totals.totalTokens + step.totalTokens,
                )
            },
            lastUsage = step,
            stepCount = (base?.stepCount ?: 0) + 1,
        )
    }
}
