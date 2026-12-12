package com.eterultimate.eteruee.data.ai

import com.eterultimate.eteruee.ai.provider.Model

/**
 * A configured UUID is authoritative. Legacy requests may carry a backend ID
 * or display name only. Never resolve a tie by provider list order.
 */
internal fun List<Model>.configuredModel(request: Model): Model? {
    firstOrNull { it.id == request.id }?.let { return it }
    if (request.modelId.isNotBlank()) {
        val matches = filter { it.modelId == request.modelId }
        if (matches.isNotEmpty()) {
            return matches.singleOrNull()
                ?: matches.singleOrNull { request.displayName.isNotBlank() && it.displayName == request.displayName }
                ?: throw IllegalArgumentException("Model ID is ambiguous. Select a provider and model.")
        }
    }
    if (request.displayName.isBlank()) return null
    val matches = filter { it.displayName == request.displayName }
    require(matches.size <= 1) { "Model name is ambiguous. Select a provider and model." }
    return matches.singleOrNull()
}
