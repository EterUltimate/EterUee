package com.eterultimate.eteruee.roleplay.ui.pages.preset

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eterultimate.eteruee.roleplay.data.model.ChatMetadata
import com.eterultimate.eteruee.roleplay.data.model.Preset
import com.eterultimate.eteruee.roleplay.domain.service.TavernPromptEntries
import com.eterultimate.eteruee.roleplay.domain.service.text
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid

private enum class EntryKind(val label: String, val role: String, val template: String = "{}") {
    SYSTEM("系统", "system"),
    USER("用户", "user"),
    ASSISTANT("助手", "assistant"),
    CALL("工具调用", "assistant", """{"tool_calls":[{"id":"call_1","type":"function","function":{"name":"read_state","arguments":{}}}]}"""),
    RESPONSE("工具响应", "tool", """{"tool_call_id":"call_1"}"""),
    DEFINITION("工具定义", "tool_definition", """{"name":"read_state","parameters":{"type":"object","properties":{}}}""")
}

@Composable
internal fun PromptEditor(preset: Preset, update: (JsonArray) -> Unit) {
    val prompts = (preset.parameters["prompts"] as? JsonArray).orEmpty()
    var editing by remember { mutableIntStateOf(-1) }
    prompts.forEachIndexed { index, value ->
        val entry = value as? JsonObject ?: return@forEachIndexed
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { editing = index }, modifier = Modifier.weight(1f)) {
                Text(entry.text("name").ifBlank { entry.text("identifier") }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(entry.text("role"), style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { update(JsonArray(prompts.toMutableList().apply { removeAt(index) })) }) {
                Text("移除")
            }
        }
    }
    TextButton(onClick = { editing = prompts.size }) { Text("添加条目") }
    if (editing < 0) return
    val original = prompts.getOrNull(editing) as? JsonObject ?: JsonObject(emptyMap())
    val id = remember(editing) { original.text("identifier").ifBlank { Uuid.random().toString() } }
    var name by remember(editing) { mutableStateOf(original.text("name")) }
    var content by remember(editing) { mutableStateOf(original.text("content")) }
    var fields by remember(editing) { mutableStateOf(original["fields"]?.takeUnless { it == JsonNull }?.toString() ?: "{}") }
    var kind by remember(editing) {
        val role = original.text("role")
        val calls = (original["fields"] as? JsonObject)?.get("tool_calls") as? JsonArray
        mutableStateOf(if (role == "assistant" && !calls.isNullOrEmpty()) EntryKind.CALL
            else EntryKind.entries.firstOrNull { it.role == role } ?: EntryKind.SYSTEM)
    }
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<EntryKind?>(null) }
    val result = remember(kind, fields, name, content) {
        runCatching {
            val data = original.toMutableMap()
            data["identifier"] = JsonPrimitive(id)
            data["role"] = JsonPrimitive(kind.role)
            data["name"] = JsonPrimitive(name)
            data["content"] = JsonPrimitive(content)
            val parsed = Json.parseToJsonElement(fields.ifBlank { "{}" }).jsonObject
            if (kind == EntryKind.CALL) require(!(parsed["tool_calls"] as? JsonArray).isNullOrEmpty()) {
                "工具调用需要 tool_calls"
            }
            if (parsed.isEmpty()) data.remove("fields") else data["fields"] = parsed
            val entry = JsonObject(data)
            val active = JsonObject(entry - "injection_trigger" - "enabled")
            TavernPromptEntries(ChatMetadata(characterId = Uuid.NIL), null).prepare(
                Preset(parameters = mapOf("prompts" to JsonArray(listOf(active)))), "normal"
            )
            entry
        }
    }
    AlertDialog(
        onDismissRequest = { editing = -1 },
        title = { Text("提示词条目") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") })
                Box {
                    TextButton(onClick = { expanded = true }) { Text("类型 · ${kind.label}") }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        EntryKind.entries.forEach { choice ->
                            DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                                expanded = false
                                if (choice != kind) {
                                    if (fields.isBlank() || fields.trim() == "{}") {
                                        kind = choice
                                        fields = choice.template
                                    } else confirm = choice
                                }
                            })
                        }
                    }
                }
                OutlinedTextField(
                    value = content, onValueChange = { content = it }, minLines = 3, maxLines = 8,
                    label = { Text(if (kind == EntryKind.DEFINITION) "工具描述" else "正文") }
                )
                if (kind == EntryKind.RESPONSE) {
                    prompts.forEach { value ->
                        val calls = ((value as? JsonObject)?.get("fields") as? JsonObject)?.get("tool_calls") as? JsonArray
                        calls.orEmpty().forEach { call ->
                            val callId = (call as? JsonObject)?.text("id").orEmpty()
                            if (callId.isNotBlank()) TextButton(onClick = {
                                val prior = runCatching { Json.parseToJsonElement(fields).jsonObject }.getOrNull().orEmpty()
                                fields = JsonObject(prior + ("tool_call_id" to JsonPrimitive(callId))).toString()
                            }) { Text("关联调用 · $callId") }
                        }
                    }
                }
                OutlinedTextField(
                    value = fields, onValueChange = { fields = it }, minLines = 3, maxLines = 10,
                    label = { Text("字段 JSON") }, isError = result.isFailure
                )
                result.exceptionOrNull()?.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = result.isSuccess, onClick = {
                val entry = result.getOrThrow()
                update(JsonArray(prompts.toMutableList().apply {
                    if (editing == size) add(entry) else set(editing, entry)
                }))
                editing = -1
            }) { Text("应用") }
        },
        dismissButton = { TextButton(onClick = { editing = -1 }) { Text("取消") } }
    )
    confirm?.let { choice ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("替换现有字段？") },
            text = { Text("切换为${choice.label}将重置字段 JSON，正文会保留。") },
            confirmButton = {
                TextButton(onClick = { kind = choice; fields = choice.template; confirm = null }) { Text("替换") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } }
        )
    }
}
