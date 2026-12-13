package com.eterultimate.eteruee.ui.pages.setting.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.asr.ASRProviderSetting
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.mediagen.model.MediaGenerationModel
import com.eterultimate.eteruee.mediagen.model.MediaKind
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationCustomHeader
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.Tools
import me.rerere.hugeicons.stroke.VideoReplay
import kotlin.uuid.Uuid

@Composable
internal fun ASRSettingsButton(settings: Settings, update: ((Settings) -> Settings) -> Unit) {
    TextButtonWithProviders(
        title = stringResource(R.string.sync_provider_speech),
        entries = settings.asrProviders,
        id = { it.id },
        name = { it.name },
        types = listOf(
            "DeepSeek" to { ASRProviderSetting.DeepSeek() },
            "OpenAI Realtime" to { ASRProviderSetting.OpenAIRealtime() },
            "MiMo" to { ASRProviderSetting.MiMo() },
            "DashScope" to { ASRProviderSetting.DashScope() },
            "Volcengine" to { ASRProviderSetting.Volcengine() },
            "Step" to { ASRProviderSetting.Step() }
        ),
        selected = settings.selectedASRProviderId,
        onSelect = { id -> update { it.copy(selectedASRProviderId = id) } },
        onSave = { entry ->
            update {
                it.copy(
                    asrProviders = it.asrProviders.updateOrAppend(entry) { provider -> provider.id },
                    selectedASRProviderId = it.selectedASRProviderId ?: entry.id
                )
            }
        },
        onDelete = { id ->
            update {
                val remaining = it.asrProviders.filterNot { provider -> provider.id == id }
                it.copy(
                    asrProviders = remaining,
                    selectedASRProviderId = if (it.selectedASRProviderId == id) remaining.firstOrNull()?.id
                    else it.selectedASRProviderId
                )
            }
        },
        editor = { provider, onChange -> ASRProviderConfigure(provider, onValueChange = onChange) }
    )
}

@Composable
internal fun MediaSettingsButton(settings: Settings, update: ((Settings) -> Settings) -> Unit) {
    TextButtonWithProviders(
        title = stringResource(R.string.sync_provider_media),
        entries = settings.mediaGenerationProviders,
        id = { it.id },
        name = { it.name },
        types = listOf(
            "APIMart" to { MediaGenerationProviderSetting.ApiMart() },
            "OpenAI" to { MediaGenerationProviderSetting.OpenAI() },
            "OpenRouter" to { MediaGenerationProviderSetting.OpenRouter() },
            "Aliyun" to { MediaGenerationProviderSetting.Aliyun() },
            "Volcengine" to { MediaGenerationProviderSetting.Volcengine() },
            "MiniMax" to { MediaGenerationProviderSetting.MiniMax() }
        ),
        onSave = { entry ->
            update {
                it.copy(mediaGenerationProviders = it.mediaGenerationProviders.updateOrAppend(entry) { p -> p.id })
            }
        },
        onDelete = { id ->
            update { it.copy(mediaGenerationProviders = it.mediaGenerationProviders.filterNot { p -> p.id == id }) }
        },
        editor = { provider, onChange -> MediaGenerationProviderConfigure(provider, onChange) }
    )
}

private fun <T> List<T>.updateOrAppend(value: T, id: (T) -> Uuid): List<T> =
    if (any { id(it) == id(value) }) map { if (id(it) == id(value)) value else it } else this + value

@Composable
private fun <T : Any> TextButtonWithProviders(
    title: String,
    entries: List<T>,
    id: (T) -> Uuid,
    name: (T) -> String,
    types: List<Pair<String, () -> T>>,
    selected: Uuid? = null,
    onSelect: ((Uuid) -> Unit)? = null,
    onSave: (T) -> Unit,
    onDelete: (Uuid) -> Unit,
    editor: @Composable (T, (T) -> Unit) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(if (onSelect == null) HugeIcons.VideoReplay else HugeIcons.Tools, title)
    }
    if (!open) return

    var edited by remember { mutableStateOf<T?>(null) }
    var deleting by remember { mutableStateOf<T?>(null) }
    ModalBottomSheet(
        onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val draft = edited
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (draft != null) {
                    TextButton(onClick = { edited = null }) { Text(stringResource(R.string.cancel)) }
                    TextButton(
                        enabled = name(draft).isNotBlank(),
                        onClick = {
                            onSave(draft)
                            edited = null
                        }
                    ) { Text(stringResource(R.string.common_save)) }
                } else {
                    Box {
                        var adding by remember { mutableStateOf(false) }
                        TextButton(onClick = { adding = true }) { Text(stringResource(R.string.add)) }
                        DropdownMenu(adding, onDismissRequest = { adding = false }) {
                            types.forEach { (label, create) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    adding = false
                                    edited = create()
                                })
                            }
                        }
                    }
                }
            }
            if (draft != null) {
                editor(draft) { edited = it }
            } else if (entries.isEmpty()) {
                Text(stringResource(R.string.sync_provider_empty), Modifier.padding(vertical = 24.dp))
            } else {
                LazyColumn {
                    items(entries, key = { id(it).toString() }) { entry ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (onSelect != null) {
                                RadioButton(selected == id(entry), onClick = { onSelect(id(entry)) })
                            }
                            Text(name(entry), Modifier.weight(1f))
                            IconButton(onClick = { edited = entry }) {
                                Icon(HugeIcons.PencilEdit01, stringResource(R.string.edit))
                            }
                            IconButton(onClick = { deleting = entry }) {
                                Icon(HugeIcons.Delete01, stringResource(R.string.delete))
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { entry ->
        AlertDialog(
            title = { Text(name(entry)) },
            text = { Text(stringResource(R.string.sync_provider_confirm)) },
            onDismissRequest = { deleting = null },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(id(entry))
                    deleting = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun MediaGenerationProviderConfigure(
    setting: MediaGenerationProviderSetting,
    change: (MediaGenerationProviderSetting) -> Unit
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            setting.name, { change(setting.copyProvider(name = it)) },
            Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.sync_provider_name)) }
        )
        OutlinedTextField(
            setting.apiKey, { change(setting.copyProvider(apiKey = it.trim())) },
            Modifier.fillMaxWidth(), singleLine = true,
            visualTransformation = PasswordVisualTransformation(), label = { Text("API Key") }
        )
        OutlinedTextField(
            setting.baseUrl, { change(setting.copyProvider(baseUrl = it.trim())) },
            Modifier.fillMaxWidth(), singleLine = true, label = { Text("Base URL") }
        )
        if (setting is MediaGenerationProviderSetting.Aliyun &&
            MediaGenerationProviderSetting.Aliyun.WORKSPACE_PLACEHOLDER in setting.baseUrl
        ) {
            OutlinedTextField(
                setting.workspaceId, { change(setting.copy(workspaceId = it.trim())) },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.sync_provider_workspace)) },
            )
        }
        Text(stringResource(R.string.sync_provider_headers), style = MaterialTheme.typography.titleSmall)
        setting.customHeaders.forEachIndexed { i, header ->
            fun replace(next: MediaGenerationCustomHeader?) {
                val headers = setting.customHeaders.toMutableList()
                if (next == null) headers.removeAt(i) else headers[i] = next
                change(setting.copyProvider(customHeaders = headers))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    header.name, { replace(header.copy(name = it.trim())) }, Modifier.weight(1f),
                    singleLine = true, label = { Text(stringResource(R.string.sync_provider_name)) }
                )
                OutlinedTextField(
                    header.value, { replace(header.copy(value = it)) }, Modifier.weight(1f),
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.sync_provider_value)) }
                )
                IconButton(onClick = { replace(null) }) { Icon(HugeIcons.Delete01, stringResource(R.string.delete)) }
            }
        }
        TextButton(onClick = {
            change(setting.copyProvider(customHeaders = setting.customHeaders + MediaGenerationCustomHeader("", "")))
        }) { Text(stringResource(R.string.add)) }
        Text(stringResource(R.string.sync_provider_models), style = MaterialTheme.typography.titleSmall)
        setting.models.forEachIndexed { index, model ->
            val label = if (model.kind == MediaKind.VIDEO) R.string.sync_provider_video else R.string.sync_provider_image
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    model.modelId,
                    { value ->
                        change(setting.copyProvider(models = setting.models.toMutableList().apply {
                            this[index] = model.copy(modelId = value.trim())
                        }))
                    },
                    Modifier.weight(1f), label = { Text(stringResource(label)) }, singleLine = true
                )
                IconButton(onClick = {
                    change(setting.copyProvider(models = setting.models.filterNot { it.id == model.id }))
                }) { Icon(HugeIcons.Delete01, stringResource(R.string.delete)) }
            }
        }
        Row {
            setting.supportedKinds.forEach { kind ->
                TextButton(onClick = {
                    change(setting.copyProvider(models = setting.models + MediaGenerationModel("", kind)))
                }) {
                    val label = if (kind == MediaKind.VIDEO) R.string.sync_provider_video else R.string.sync_provider_image
                    Text("+ " + stringResource(label))
                }
            }
        }
    }
}
