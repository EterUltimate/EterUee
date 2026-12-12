package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.sdk.StreamTextRequest
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import com.eterultimate.eteruee.roleplay.data.model.ChatMessage
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.InsertionPosition
import com.eterultimate.eteruee.roleplay.data.model.Preset
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoEntry
import kotlinx.serialization.json.*

/** The same provider-independent request goes to the dry run and the live SDK. */
data class RoleplayRequest(
    val request: StreamTextRequest,
    val sources: List<String>,
    val toolSources: Map<String, String>,
    val completionMode: CompletionMode = CompletionMode.CHAT
) {
    /** Only include generation data. Provider credentials, headers and model custom bodies are excluded. */
    fun payload(): JsonObject = buildJsonObject {
        put("model", request.model.modelId)
        put("completion_mode", completionMode.name)
        if (completionMode == CompletionMode.CHAT) put("reasoning", request.reasoningLevel.effort)
        else put("text_completion", completionMode.body(request))
        request.temperature?.let { put("temperature", it) }
        request.maxTokens?.let { put("max_tokens", it) }
        request.topP?.let { put("top_p", it) }
        putJsonArray("messages") {
            request.messages.forEach { message ->
                addJsonObject {
                    put("role", message.role.name.lowercase())
                    putJsonArray("parts") {
                        message.parts.forEach { part ->
                            addJsonObject {
                                when (part) {
                                    is UIMessagePart.Text -> put("text", part.text)
                                    is UIMessagePart.Reasoning -> put("reasoning", part.reasoning)
                                    is UIMessagePart.Tool -> {
                                        put("name", part.toolName)
                                        put("id", part.toolCallId)
                                        put("arguments", part.input)
                                        put("result", part.output.filterIsInstance<UIMessagePart.Text>().joinToString { it.text })
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
        putJsonArray("tools") {
            request.tools.forEach { tool ->
                addJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    tool.parameters()?.let { put("parameters", Json.encodeToJsonElement(it)) }
                }
            }
        }
    }
}

/** Keep card and prompt instructions, then retain the newest contiguous turns that fit. */
internal fun RoleplayRequest.fitHistory(history: List<ChatMessage>, budget: Int, counter: TokenService): RoleplayRequest {
    if (history.size < 2) return this
    val historyIds = history.mapTo(mutableSetOf()) { it.id }
    var remaining = budget.toLong()
    val costs = request.messages.map { message ->
        3L + message.parts.sumOf { part ->
            when (part) {
                is UIMessagePart.Text -> counter.estimateTokens(part.text)
                is UIMessagePart.Reasoning -> counter.estimateTokens(part.reasoning)
                is UIMessagePart.Tool -> counter.estimateTokens(part.input) +
                    part.output.filterIsInstance<UIMessagePart.Text>().sumOf { counter.estimateTokens(it.text) }
                else -> 0
            }
        }
    }
    request.messages.forEachIndexed { i, message ->
        if (message.id !in historyIds) remaining -= costs[i]
    }
    val keep = BooleanArray(request.messages.size) { true }
    var exhausted = false
    for (i in request.messages.indices.reversed()) {
        val id = request.messages[i].id
        if (id !in historyIds) continue
        if (id != history.last().id && (exhausted || costs[i] > remaining)) {
            keep[i] = false
            exhausted = true
        } else remaining -= costs[i]
    }
    if (!exhausted) return this
    return copy(
        request = request.copy(messages = request.messages.filterIndexed { index, _ -> keep[index] }),
        sources = sources.filterIndexed { index, _ -> keep[index] }
    )
}

object RoleplayRequestBuilder {
    fun build(
        chat: ChatMetadata,
        character: Character?,
        model: Model,
        history: List<ChatMessage>,
        temperature: Float,
        maxTokens: Int,
        topP: Float? = null,
        preset: Preset? = null,
        world: List<WorldInfoEntry> = emptyList(),
        systemPrompt: String = "",
        tools: List<Tool> = emptyList(),
        trigger: String = "normal"
    ): RoleplayRequest {
        val prompts = TavernPromptEntries(chat, character)
        val entries = prompts.prepare(preset, trigger)
        val ids = entries.map { it.id }.toSet()
        val definitions = tools.associateBy { it.name }.toMutableMap()
        val toolSources = tools.associate { it.name to "本地工具" }.toMutableMap()
        val results = entries.filter { it.role == "tool" }.associateBy { it.fields.text("tool_call_id") }
        val calls = entries.flatMap { it.calls }.map { it.text("id") }.toSet()
        val prefix = mutableListOf<PromptPart>()
        val suffix = mutableListOf<PromptPart>()
        val chatParts = history.mapIndexed { index, message ->
            val reasoning = (message.extra["reasoning"] as? JsonPrimitive)?.contentOrNull
            val parts = buildList<UIMessagePart> {
                if (!reasoning.isNullOrBlank() && message.role == MessageRole.ASSISTANT) {
                    add(UIMessagePart.Reasoning(reasoning))
                }
                add(UIMessagePart.Text(message.content))
            }
            PromptPart("聊天记录 ${index + 1}", UIMessage(id = message.id, role = message.role, parts = parts))
        }.toMutableList()
        val greeting = character?.firstMessage.orEmpty()
        if (greeting.isNotBlank() && history.none { it.role == MessageRole.ASSISTANT }) {
            chatParts.add(0, PromptPart("开场白", UIMessage.assistant(prompts.expand(greeting))))
        }
        fun system(source: String, value: String?, target: MutableList<PromptPart> = prefix) {
            if (!value.isNullOrBlank()) target.add(PromptPart(source, UIMessage.system(prompts.expand(value))))
        }
        system("系统提示", systemPrompt)
        if ("main" !in ids) system("角色系统提示", character?.systemPrompt)
        val card = mapOf(
            "charDescription" to ("角色描述" to character?.description),
            "charPersonality" to ("角色性格" to character?.personality),
            "scenario" to ("场景" to character?.scenario),
            "dialogueExamples" to ("示例对话" to character?.messageExamples)
        )
        card.filterKeys { it !in ids }.values.forEach { (source, value) -> system(source, value) }
        if ("jailbreak" !in ids) system("历史后指令", character?.postHistoryInstructions, suffix)

        data class Injection(val depth: Int, val order: Int, val part: PromptPart)
        val injected = mutableListOf<Injection>()
        var destination = prefix
        entries.forEach { entry ->
            when {
                entry.role == "tool_definition" -> {
                    val name = entry.fields.text("name")
                    definitions[name] = entry.asTool(definitions[name])
                    toolSources[name] = entry.name
                }
                entry.role == "tool" && entry.fields.text("tool_call_id") in calls -> Unit
                entry.id == "chatHistory" -> destination = suffix
                entry.id in card && entry.content.isBlank() -> {
                    val (name, value) = card.getValue(entry.id)
                    system(name, value, destination)
                }
                entry.content.isNotEmpty() || entry.fields.isNotEmpty() -> when (entry.position) {
                    1 -> injected.add(Injection(entry.depth, entry.order, entry.message(results)))
                    2 -> attach(chatParts, entry)
                    else -> destination.add(entry.message(results))
                }
            }
        }
        val beforeUser = mutableListOf<PromptPart>()
        world.sortedBy { it.order }.forEach { item ->
            val source = "世界书 · ${item.comment.ifBlank { item.key }}"
            if (item.tavernPosition == 4) {
                val role = when (item.role) {
                    1 -> MessageRole.USER
                    2 -> MessageRole.ASSISTANT
                    else -> MessageRole.SYSTEM
                }
                val message = UIMessage(role = role, parts = listOf(UIMessagePart.Text(prompts.expand(item.content))))
                injected += Injection(item.depth, item.order, PromptPart(source, message))
                return@forEach
            }
            val target = when (item.position) {
                InsertionPosition.AFTER_SYSTEM_PROMPT -> prefix
                InsertionPosition.BEFORE_LAST_USER_MESSAGE -> beforeUser
                InsertionPosition.AT_END -> suffix
            }
            system(source, item.content, target)
        }
        val historySize = chatParts.size
        injected.sortedWith(compareBy<Injection> { it.depth }.thenByDescending { it.order })
            .groupBy { it.depth.coerceIn(0, historySize) }.forEach { (depth, parts) ->
                chatParts.addAll(historySize - depth, parts.map { it.part })
            }
        val lastUser = chatParts.indexOfLast { it.message.role == MessageRole.USER }
        chatParts.addAll(if (lastUser < 0) chatParts.size else lastUser, beforeUser)
        val parts = prefix + chatParts + suffix
        return RoleplayRequest(
            StreamTextRequest(
                model = model,
                messages = parts.map { it.message },
                temperature = temperature,
                maxTokens = maxTokens,
                topP = topP,
                tools = definitions.values.toList()
            ),
            parts.map { it.source },
            toolSources
        )
    }

    private fun attach(parts: MutableList<PromptPart>, entry: TavernPromptEntries.Entry) {
        val role = entry.raw.text("attach_role").ifBlank { "user" }
        val index = (entry.raw["attach_index"] as? JsonPrimitive)?.intOrNull ?: 0
        val target = parts.indices.reversed().filter { parts[it].message.role.name.equals(role, true) }
            .getOrNull(index) ?: return
        val old = parts[target]
        val text = UIMessagePart.Text(entry.content)
        val content = if (entry.raw.text("attach_side") == "start") listOf(text) + old.message.parts
            else old.message.parts + text
        parts[target] = PromptPart("${old.source} · ${entry.name}", old.message.copy(parts = content))
    }
}
