package com.eterultimate.eteruee.roleplay.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.core.ReasoningLevel
import com.eterultimate.eteruee.roleplay.data.model.CompletionMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.eterultimate.eteruee.roleplay.data.model.GenerationSettings
import com.eterultimate.eteruee.roleplay.data.model.Preset
import com.eterultimate.eteruee.roleplay.data.model.WorldInfoSummary
import kotlin.uuid.Uuid
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/**
 * 聊天设置对话框
 */
@Composable
fun ChatSettingsDialog(
    onDismiss: () -> Unit,
    onSave: (ChatSettings) -> Unit,
    initialSettings: ChatSettings = ChatSettings(),
    availableModels: List<Model> = emptyList(),
    presets: List<Preset> = emptyList(),
    worlds: List<WorldInfoSummary> = emptyList(),
    checkConnection: (suspend (ChatSettings) -> Unit)? = null
) {
    var settings by remember { mutableStateOf(initialSettings) }
    var temperature by remember { mutableFloatStateOf(initialSettings.temperature) }
    var maxTokens by remember { mutableIntStateOf(initialSettings.maxTokens) }
    var topP by remember { mutableFloatStateOf(initialSettings.topP) }
    var contextLimit by remember { mutableStateOf(initialSettings.contextTokens?.toString().orEmpty()) }
    val invalidLimit = contextLimit.isNotBlank() && (contextLimit.toIntOrNull() ?: 0) <= maxTokens
    
    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp)
            ) {
                // 标题
                Text(
                    text = "聊天设置",
                    style = MaterialTheme.typography.headlineSmall
                )
                
                Spacer(modifier = Modifier.height(16.dp))
                
                ChoiceMenu(
                    title = "模型",
                    selected = settings.modelId,
                    defaultLabel = "跟随当前助手",
                    choices = availableModels.map { it.id to it.displayName.ifBlank { it.modelId } }
                ) { settings = settings.copy(modelId = it) }
                var typeOpen by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { typeOpen = true }) { Text("接口 · ${settings.completionMode.label}") }
                    DropdownMenu(expanded = typeOpen, onDismissRequest = { typeOpen = false }) {
                        CompletionMode.entries.forEach { mode ->
                            DropdownMenuItem(text = { Text(mode.label) }, onClick = {
                                settings = settings.copy(completionMode = mode)
                                typeOpen = false
                            })
                        }
                    }
                }
                if (settings.completionMode == CompletionMode.CHAT) {
                    var levelOpen by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { levelOpen = true }) { Text("推理强度 · ${settings.reasoningLevel.effort}") }
                        DropdownMenu(expanded = levelOpen, onDismissRequest = { levelOpen = false }) {
                            ReasoningLevel.entries.forEach { level ->
                                DropdownMenuItem(text = { Text(level.effort) }, onClick = {
                                    settings = settings.copy(reasoningLevel = level)
                                    levelOpen = false
                                })
                            }
                        }
                    }
                } else if (checkConnection != null) {
                    Text("使用选中模型的 OpenAI 兼容服务地址。请仅选择自己的文本补全服务器。", style = MaterialTheme.typography.bodySmall)
                    key(settings.completionMode, settings.modelId) {
                        val scope = rememberCoroutineScope()
                        var testing by remember { mutableStateOf(false) }
                        var result by remember { mutableStateOf("") }
                        TextButton(enabled = !testing, onClick = {
                            testing = true
                            scope.launch {
                                result = try {
                                    checkConnection(settings)
                                    "连接成功"
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    "连接失败，请检查提供商、模型和接口"
                                } finally {
                                    testing = false
                                }
                            }
                        }) { Text(if (testing) "检查中…" else "检查连接") }
                        if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodySmall)
                    }
                }
                ChoiceMenu(
                    title = "预设",
                    selected = settings.presetId,
                    defaultLabel = "无预设",
                    choices = presets.map { it.id to it.name }
                ) { id ->
                    settings = settings.copy(presetId = id)
                    presets.find { it.id == id }?.parameters?.let { params ->
                        temperature = params["temperature"]?.toString()?.toFloatOrNull()?.coerceIn(0f, 2f) ?: temperature
                        topP = params["top_p"]?.toString()?.toFloatOrNull()?.coerceIn(0f, 1f) ?: topP
                        maxTokens = (params["openai_max_tokens"] ?: params["max_tokens"])?.toString()
                            ?.toIntOrNull()?.coerceIn(1, 131072) ?: maxTokens
                    }
                }
                OutlinedTextField(
                    value = contextLimit,
                    onValueChange = { if (it.all(Char::isDigit)) contextLimit = it },
                    label = { Text("上下文长度（Token）") },
                    isError = invalidLimit,
                    singleLine = true,
                    supportingText = {
                        Text(if (invalidLimit) "需大于本次回复上限" else "留空跟随预设，按估算值保留最近对话")
                    }
                )
                if (worlds.isNotEmpty()) Text("启用世界书")
                worlds.forEach { world ->
                    val id = Uuid.parse(world.fileId)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id in settings.worldIds, onCheckedChange = { checked ->
                            settings = settings.copy(
                                worldIds = if (checked) settings.worldIds + id else settings.worldIds - id
                            )
                        })
                        Text(world.name)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.notifications,
                        onCheckedChange = { settings = settings.copy(notifications = it) }
                    )
                    Text("生成完成时提示")
                }
                // 温度设置
                Text(
                    text = "温度 (Temperature): ${String.format("%.1f", temperature)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = temperature,
                    onValueChange = { temperature = it },
                    valueRange = 0f..2f,
                    steps = 19,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "控制回复的随机性，值越高越有创意",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                Spacer(modifier = Modifier.height(16.dp))
                
                // Top P 设置
                Text(
                    text = "Top P: ${String.format("%.2f", topP)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = topP,
                    onValueChange = { topP = it },
                    valueRange = 0f..1f,
                    steps = 9,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "核采样参数，控制词汇多样性",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                Spacer(modifier = Modifier.height(16.dp))
                
                // 最大 Token 设置
                Text(
                    text = "最大 Token: $maxTokens",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = maxTokens.toFloat(),
                    onValueChange = { maxTokens = it.toInt() },
                    valueRange = 1f..maxOf(4096f, maxTokens.toFloat()),
                    steps = 39,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "限制单次回复的最大长度",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                Spacer(modifier = Modifier.height(24.dp))
                
                // 按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                    
                    Spacer(modifier = Modifier.width(8.dp))
                    
                    Button(enabled = !invalidLimit, onClick = {
                        onSave(
                            settings.copy(
                                temperature = temperature,
                                maxTokens = maxTokens,
                                contextTokens = contextLimit.toIntOrNull(),
                                topP = topP
                            )
                        )
                    }) {
                        Text("保存")
                    }
                }
            }
        }
    }
}

/**
 * 聊天设置数据类
 */
typealias ChatSettings = GenerationSettings

@Composable
private fun ChoiceMenu(
    title: String,
    selected: Uuid?,
    defaultLabel: String,
    choices: List<Pair<Uuid, String>>,
    update: (Uuid?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text("$title · ${choices.find { it.first == selected }?.second ?: defaultLabel}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(defaultLabel) }, onClick = { update(null); expanded = false })
            choices.forEach { (id, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { update(id); expanded = false })
            }
        }
    }
}
