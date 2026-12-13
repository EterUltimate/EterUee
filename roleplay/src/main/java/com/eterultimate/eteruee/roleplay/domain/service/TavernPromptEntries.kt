package com.eterultimate.eteruee.roleplay.domain.service

import com.eterultimate.eteruee.ai.core.InputSchema
import com.eterultimate.eteruee.ai.core.MessageRole
import com.eterultimate.eteruee.ai.core.Tool
import com.eterultimate.eteruee.ai.ui.UIMessage
import com.eterultimate.eteruee.ai.ui.UIMessagePart
import com.eterultimate.eteruee.roleplay.data.model.Character
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.Preset
import kotlinx.serialization.json.*

internal fun JsonObject.text(key: String): String =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal data class PromptPart(val source: String, val message: UIMessage)

internal class TavernPromptEntries(private val chat: ChatMetadata, private val character: Character?) {
    private val macro = Regex("""\{\{(char|user|getvar::[^{}]+)}}""", RegexOption.IGNORE_CASE)

    fun expand(text: String): String {
        if ("{{" !in text) return text
        return macro.replace(text) {
            val name = it.groupValues[1]
            when (name.lowercase()) {
                "char" -> character?.name ?: chat.characterName
                "user" -> chat.userName.ifBlank { "User" }
                else -> chat.variables[name.substringAfter("::")].orEmpty()
            }
        }
    }

    private fun expand(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> buildJsonObject {
            value.forEach { (key, item) ->
                val expanded = expand(key)
                require(put(expanded, expand(item)) == null) { "展开后字段名重复 · $expanded" }
            }
        }
        is JsonArray -> JsonArray(value.map(::expand))
        is JsonPrimitive -> if (value.isString) JsonPrimitive(expand(value.content)) else value
    }

    private fun ordered(preset: Preset, trigger: String): List<JsonObject> {
        val entries = (preset.parameters["prompts"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
        val byId = entries.associateBy { it.text("identifier") }
        val orders = (preset.parameters["prompt_order"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
        val selected = orders.firstOrNull {
            (it["character_id"] as? JsonPrimitive)?.content == chat.characterId.toString()
        } ?: orders.firstOrNull { (it["character_id"] as? JsonPrimitive)?.content == "100001" }
            ?: orders.singleOrNull()
        val order = selected?.get("order") as? JsonArray
        val ordered = order?.mapNotNull { value ->
            val slot = value.jsonObject
            if (slot["enabled"] == JsonPrimitive(false)) null else byId[slot.text("identifier")]
        } ?: entries.filter { it["enabled"] != JsonPrimitive(false) }
        return ordered.filter { item ->
            val triggers = item["injection_trigger"] as? JsonArray
            triggers.isNullOrEmpty() || JsonPrimitive(trigger) in triggers
        }
    }

    data class Entry(
        val name: String,
        val id: String,
        val role: String,
        val content: String,
        val fields: JsonObject,
        val raw: JsonObject
    ) {
        val calls: List<JsonObject> get() = (fields["tool_calls"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
        val position get() = (raw["injection_position"] as? JsonPrimitive)?.intOrNull ?: 0
        val depth get() = (raw["injection_depth"] as? JsonPrimitive)?.intOrNull ?: 4
        val order get() = (raw["injection_order"] as? JsonPrimitive)?.intOrNull ?: 100

        fun asTool(existing: Tool?): Tool {
            val parameters = fields["parameters"] as? JsonObject
            val schema = parameters?.let {
                InputSchema.Obj(
                    properties = it["properties"] as? JsonObject ?: JsonObject(emptyMap()),
                    required = (it["required"] as? JsonArray)?.map { key -> key.jsonPrimitive.content }
                )
            }
            val toolName = fields.text("name")
            // A preset may describe an existing function but can never grant permission to execute one.
            return existing?.copy(description = content, parameters = { schema }) ?: Tool(
                name = toolName, description = content, parameters = { schema }, needsApproval = true,
                execute = { error("预设工具 $toolName 未绑定本地实现") }
            )
        }

        fun message(results: Map<String, Entry>): PromptPart {
            val parts = buildList<UIMessagePart> {
                val reasoning = fields.text("reasoning_content")
                if (reasoning.isNotEmpty()) add(UIMessagePart.Reasoning(reasoning, metadata = fields))
                if (content.isNotEmpty()) add(UIMessagePart.Text(content, fields.takeIf { it.isNotEmpty() }))
                calls.forEach { call ->
                    val id = call.text("id")
                    val fn = call.getValue("function").jsonObject
                    val args = fn["arguments"] ?: JsonObject(emptyMap())
                    val result = results[id]
                    add(UIMessagePart.Tool(
                        toolCallId = id,
                        toolName = fn.text("name"),
                        input = (args as? JsonPrimitive)?.takeIf { it.isString }?.content ?: args.toString(),
                        output = result?.let { listOf(UIMessagePart.Text(it.content, it.fields)) }.orEmpty(),
                        metadata = call
                    ))
                }
            }
            val messageRole = when (role) {
                "assistant" -> MessageRole.ASSISTANT
                "user" -> MessageRole.USER
                "tool" -> MessageRole.TOOL
                else -> MessageRole.SYSTEM
            }
            // Start Reply With and Continue are visible reply text, even when they open with <think>.
            val hiddenPrefill = messageRole == MessageRole.ASSISTANT && id != "bias" && id != "continuePrefill"
            return PromptPart(name, UIMessage(role = messageRole, parts = parts, hiddenPrefill = hiddenPrefill))
        }
    }

    fun prepare(preset: Preset?, trigger: String): List<Entry> {
        if (preset == null) return emptyList()
        return ordered(preset, trigger).map { raw ->
            val id = raw.text("identifier")
            val name = raw.text("name").ifBlank { id }
            val role = raw.text("role").ifBlank { "system" }
            val original = raw.text("content")
            val override = when (id) {
                "main" -> character?.systemPrompt
                "jailbreak" -> character?.postHistoryInstructions
                else -> null
            }?.takeIf { it.isNotBlank() && raw["forbid_overrides"] != JsonPrimitive(true) }
            val content = expand(override?.replace("{{original}}", original) ?: original)
            try {
                val input = raw["fields"]?.takeUnless { it == JsonNull } ?: JsonObject(emptyMap())
                require(input is JsonObject) { "fields 必须为 JSON 对象" }
                val fields = expand(input).jsonObject
                require("role" !in fields && "content" !in fields) { "fields 不可覆盖 role 或 content" }
                val entry = Entry(name, id, role, content, fields, raw)
                when (role) {
                    "tool_definition" -> {
                        require(fields.text("name").isNotBlank()) { "缺少工具 name" }
                        require("description" !in fields) { "工具描述请填写在正文中" }
                    }
                    "tool" -> require(fields.text("tool_call_id").isNotBlank()) { "缺少 tool_call_id" }
                    "assistant" -> if ("tool_calls" in fields) {
                        require(fields["tool_calls"] is JsonArray && entry.calls.all {
                            it.text("id").isNotBlank() && (it["function"] as? JsonObject)?.text("name")?.isNotBlank() == true
                        }) { "tool_calls 中每一项都需要 id 和 function.name" }
                    }
                }
                require(role == "tool_definition" || fields.isEmpty() || entry.position != 2) {
                    "含 fields 的条目不能附着到已有消息"
                }
                entry
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("预设条目「$name」${error.message}", error)
            }
        }
    }
}
