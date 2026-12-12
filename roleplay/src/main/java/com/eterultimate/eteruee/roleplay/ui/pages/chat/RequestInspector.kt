package com.eterultimate.eteruee.roleplay.ui.pages.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eterultimate.eteruee.roleplay.domain.service.RoleplayRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private fun JsonElement.flattenFields(path: String, out: MutableMap<String, String>) {
    when (this) {
        is JsonArray -> forEachIndexed { index, value -> value.flattenFields("$path[$index]", out) }
        is JsonObject -> forEach { (name, value) ->
            value.flattenFields(if (path.isEmpty()) name else "$path.$name", out)
        }
        is JsonPrimitive -> out[path] = content
    }
}

private fun RoleplayRequest.fields(): Map<String, String> =
    linkedMapOf<String, String>().also { payload().flattenFields("", it) }

private data class InspectorLine(val label: String, val content: String)

private fun lines(mode: Int, current: RoleplayRequest, last: RoleplayRequest?): List<InspectorLine> = buildList {
    fun row(label: String, content: String) {
        // Keep the visible layout bounded even for very long prompts.
        if (content.isEmpty()) add(InspectorLine(label, ""))
        else content.chunked(2048).forEachIndexed { i, part -> add(InspectorLine(if (i == 0) label else "", part)) }
    }
    if (mode == 0) {
        row("模型", current.request.model.modelId)
        current.request.messages.forEachIndexed { i, message ->
            row("${current.sources[i]} · ${message.role}", message.parts.joinToString("\n") {
                when (it) {
                    is com.eterultimate.eteruee.ai.ui.UIMessagePart.Text -> it.text
                    is com.eterultimate.eteruee.ai.ui.UIMessagePart.Reasoning -> it.reasoning
                    is com.eterultimate.eteruee.ai.ui.UIMessagePart.Tool -> "${it.toolName}(${it.input})"
                    else -> ""
                }
            })
        }
        current.request.tools.forEach { row("工具 · ${current.toolSources[it.name]}", it.name) }
    } else if (mode == 1) {
        current.fields().forEach { (key, value) -> row(key, value) }
    } else {
        val previous = last?.fields().orEmpty()
        val next = current.fields()
        (previous.keys + next.keys).forEach { key ->
            if (previous[key] != next[key]) {
                previous[key]?.let { row("− $key", it) }
                next[key]?.let { row("+ $key", it) }
            }
        }
        if (isEmpty()) row("比较结果", "与上次请求相同")
    }
}

@Composable
internal fun RequestInspector(
    current: RoleplayRequest?,
    last: RoleplayRequest?,
    error: String?,
    dismiss: () -> Unit
) {
    var mode by remember { mutableIntStateOf(0) }
    val rows by produceState<List<InspectorLine>?>(null, mode, current, last) {
        value = null
        if (current != null) value = withContext(Dispatchers.Default) { lines(mode, current, last) }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                Row {
                    Text("请求预览", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = dismiss) { Text("关闭") }
                }
                Text("展示发给 AI SDK 的内容。预览不会联网或写入对话。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("来源", "字段", "与上次比较").forEachIndexed { i, label ->
                        FilterChip(
                            selected = mode == i, onClick = { mode = i },
                            enabled = i != 2 || last != null, label = { Text(label) }
                        )
                    }
                }
                when {
                    error != null -> Text(error, color = MaterialTheme.colorScheme.error)
                    rows == null -> CircularProgressIndicator()
                    else -> LazyColumn {
                        items(rows.orEmpty()) { line ->
                            if (line.label.isNotBlank()) {
                                Text(
                                    line.label, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge
                                )
                            }
                            SelectionContainer {
                                Text(line.content, style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = if (mode == 0) null else FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}
