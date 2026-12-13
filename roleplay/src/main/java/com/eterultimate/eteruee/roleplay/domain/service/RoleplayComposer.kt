package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.GenerationSettings
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val geminiHighLimit = Regex("""^gemini-4(?:\.\d+)?-(argon|carbon)(?:[-_].*)?$""", RegexOption.IGNORE_CASE)

internal fun effectiveReasoningLevel(modelId: String, requested: ReasoningLevel): ReasoningLevel {
    if (requested != ReasoningLevel.XHIGH && requested != ReasoningLevel.MAX) return requested
    return if (geminiHighLimit.matches(modelId.substringAfterLast('/'))) ReasoningLevel.HIGH else requested
}

class RoleplayComposer(
    private val characters: CharacterService,
    private val presets: PresetService,
    private val worlds: WorldInfoService,
    private val counter: TokenService
) {
    suspend fun compose(
        chat: ChatMetadata,
        history: List<ChatMessage>,
        model: Model,
        settings: GenerationSettings = chat.generation,
        systemPrompt: String = "",
        tools: List<Tool> = emptyList(),
        regenerating: Boolean = false
    ): RoleplayRequest = withContext(Dispatchers.Default) {
        val character = characters.getCharacterById(chat.characterId)
        val preset = settings.presetId?.let { presets.getPresetById(it) }
        val contextLimit = settings.contextTokens ?: preset?.parameters?.let { params ->
            sequenceOf("openai_max_context", "textgen_max_context", "kobold_max_context", "max_context")
                .firstNotNullOfOrNull { params[it]?.toString()?.toIntOrNull()?.takeIf { n -> n > 0 } }
        }
        val budget = contextLimit?.let { (it - settings.maxTokens.coerceAtLeast(0)).coerceAtLeast(0) }
        val matched = mutableListOf<WorldInfoEntry>()
        val trigger = if (regenerating) "regenerate" else "normal"
        val scanner = WorldInfoScanner(history.map { it.content }, character, trigger)
        for (id in settings.worldIds) {
            ensureActive()
            val book = worlds.getWorldInfoById(id) ?: continue
            matched += scanner.scan(book)
        }
        val world = if (budget == null) matched else {
            var remaining: Int = budget
            matched.sortedBy { it.order }.filter { item ->
                if (item.ignoreBudget) true else {
                    val cost = counter.estimateTokens(item.content)
                    (cost <= remaining).also { if (it) remaining -= cost }
                }
            }
        }
        val assembled = RoleplayRequestBuilder.build(
            chat = chat, character = character, model = model, history = history,
            temperature = settings.temperature, maxTokens = settings.maxTokens, topP = settings.topP,
            preset = preset, world = world, systemPrompt = systemPrompt, tools = tools,
            trigger = trigger
        )
        if (settings.completionMode != CompletionMode.CHAT) {
            require(assembled.request.tools.isEmpty()) { "文本补全不支持工具，请使用普通文本预设" }
        }
        val trimmed = if (budget != null) assembled.fitHistory(history, budget, counter) else assembled
        trimmed.copy(
            request = trimmed.request.copy(reasoningLevel = effectiveReasoningLevel(model.modelId, settings.reasoningLevel)),
            completionMode = settings.completionMode
        )
    }
}
