package com.eterultimate.eteruee.ui.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.RectangleShape
import com.eterultimate.eteruee.data.datastore.settingsStore as recoveryStore
import com.eterultimate.eteruee.data.datastore.largeStoredFieldsFlow
import com.eterultimate.eteruee.data.datastore.resetStoredField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.eterultimate.eteruee.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.eterultimate.eteruee.data.datastore.Settings
import com.eterultimate.eteruee.data.datastore.SettingsStore
import com.eterultimate.eteruee.data.datastore.getCurrentAssistant
import com.eterultimate.eteruee.data.sync.BackupManager
import com.eterultimate.eteruee.ui.pages.backup.components.BackupDialog
import com.eterultimate.eteruee.ui.components.ui.CardGroup
import com.eterultimate.eteruee.ui.hooks.writeStringPreference
import com.eterultimate.eteruee.ui.theme.EterUeeTheme
import com.eterultimate.eteruee.RouteActivity
import com.eterultimate.eteruee.utils.CrashHandler
import org.koin.android.ext.android.inject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.uuid.Uuid

private const val TAG = "SafeModeActivity"

class SafeModeActivity : ComponentActivity() {
    private val settingsStore by inject<SettingsStore>()
    private val backupManager by inject<BackupManager>()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stackTrace = CrashHandler.getStackTrace(this)
        CrashHandler.clearCrashed(this)
        enableEdgeToEdge()
        setContent {
            EterUeeTheme {
                val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
                var showAssistantPicker by remember { mutableStateOf(false) }
                val largeFields by remember { applicationContext.recoveryStore.largeStoredFieldsFlow() }
                    .collectAsStateWithLifecycle(emptyList())
                var pendingClearKey by remember { mutableStateOf<String?>(null) }
                var clearing by remember { mutableStateOf(false) }
                var exporting by remember { mutableStateOf(false) }
                var importing by remember { mutableStateOf(false) }
                var showImportConfirm by remember { mutableStateOf(false) }
                var restoreStaged by remember { mutableStateOf(false) }
                val busy = exporting || importing || clearing || restoreStaged
                val scope = rememberCoroutineScope()
                val context = LocalContext.current
                // 崩溃后进不去主界面时的兜底：导出和备份页一样的完整备份包，之后能在备份页正常导入
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    exporting = true
                    scope.launch {
                        try {
                            val archive = backupManager.createBackup(includeDatabase = true, includeFiles = true)
                            try {
                                withContext(Dispatchers.IO) {
                                    val output = contentResolver.openOutputStream(uri)
                                        ?: error("Cannot open the selected file")
                                    output.use { archive.inputStream().use { input -> input.copyTo(it) } }
                                }
                            } finally {
                                archive.delete()
                            }
                            Toast.makeText(
                                context,
                                getString(R.string.backup_page_backup_success),
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to export backup", e)
                            Toast.makeText(context, getString(R.string.safe_mode_export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
                        } finally {
                            exporting = false
                        }
                    }
                }

                // 和备份页的本地导入一样：先校验并暂存，下次启动时在 Room 打开库之前替换，当前的库坏了也能恢复
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    importing = true
                    scope.launch {
                        try {
                            val archive = withContext(Dispatchers.IO) {
                                File.createTempFile("safe_mode_restore_", ".zip", cacheDir).also { file ->
                                    try {
                                        val input = contentResolver.openInputStream(uri)
                                            ?: error("Cannot open the selected file")
                                        input.use { file.outputStream().use { output -> it.copyTo(output) } }
                                    } catch (e: Throwable) {
                                        file.delete()
                                        throw e
                                    }
                                }
                            }
                            try {
                                backupManager.stageRestore(archive, includeDatabase = true, includeFiles = true)
                            } finally {
                                archive.delete()
                            }
                            restoreStaged = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to import backup", e)
                            Toast.makeText(context, getString(R.string.backup_page_restore_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
                        } finally {
                            importing = false
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(title = { Text(stringResource(R.string.safe_mode_title)) })
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.safe_mode_recovery_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = stringResource(
                                R.string.safe_mode_current_assistant,
                                settings.getCurrentAssistant().name.ifEmpty { stringResource(R.string.safe_mode_default_assistant) }),
                            style = MaterialTheme.typography.bodyLarge,
                        )

                        Button(
                            onClick = {
                                startActivity(Intent(this@SafeModeActivity, RouteActivity::class.java))
                                finish()
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_enter_app))
                        }

                        OutlinedButton(
                            onClick = { showAssistantPicker = true },
                            enabled = !busy && !settings.init,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_switch_assistant))
                        }

                        OutlinedButton(
                            onClick = {
                                val timestamp = LocalDateTime.now()
                                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                exportLauncher.launch("eteruee_backup_$timestamp.zip")
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    if (exporting) R.string.backup_page_exporting else R.string.backup_page_export_desc
                                )
                            )
                        }

                        OutlinedButton(
                            onClick = { showImportConfirm = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    if (importing) R.string.backup_page_importing else R.string.backup_page_import_desc
                                )
                            )
                        }

                        if (largeFields.isNotEmpty()) {
                            CardGroup(
                                modifier = Modifier.fillMaxWidth(),
                                title = { Text(stringResource(R.string.safe_mode_large_settings)) },
                            ) {
                                largeFields.forEach { (key, chars) ->
                                    item(
                                        headlineContent = { Text(storedFieldLabel(key)) },
                                        supportingContent = {
                                            Text(stringResource(R.string.safe_mode_field_size, chars))
                                        },
                                        trailingContent = {
                                            FilledTonalButton(
                                                onClick = { pendingClearKey = key },
                                                enabled = !busy,
                                            ) {
                                                Text(stringResource(R.string.safe_mode_clear))
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (stackTrace != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.safe_mode_crash_report),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("crash", stackTrace))
                                    }
                                ) {
                                    Text(stringResource(R.string.safe_mode_copy))
                                }
                            }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                val vScroll = rememberScrollState()
                                val hScroll = rememberScrollState()
                                Text(
                                    text = stackTrace,
                                    modifier = Modifier
                                        .padding(12.dp)
                                        .verticalScroll(vScroll)
                                        .horizontalScroll(hScroll),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                if (showImportConfirm) {
                    AlertDialog(
                        onDismissRequest = { showImportConfirm = false },
                        title = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                        text = { Text(stringResource(R.string.backup_page_import_overwrite_confirm)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showImportConfirm = false
                                    importLauncher.launch(arrayOf("application/zip"))
                                }
                            ) {
                                Text(stringResource(R.string.confirm))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showImportConfirm = false }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                if (restoreStaged) {
                    BackupDialog()
                }

                pendingClearKey?.let { key ->
                    AlertDialog(
                        onDismissRequest = { pendingClearKey = null },
                        title = { Text(stringResource(R.string.safe_mode_confirm_clear, storedFieldLabel(key))) },
                        text = {
                            Text(
                                stringResource(R.string.safe_mode_reset_warning)
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    pendingClearKey = null
                                    clearing = true
                                    scope.launch {
                                        try {
                                            applicationContext.recoveryStore.resetStoredField(key)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            Toast.makeText(context, e.localizedMessage, Toast.LENGTH_LONG).show()
                                        } finally {
                                            clearing = false
                                        }
                                    }
                                }
                            ) {
                                Text(stringResource(R.string.safe_mode_clear), color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingClearKey = null }) { Text(stringResource(R.string.cancel)) }
                        },
                    )
                }

                if (showAssistantPicker) {
                    AssistantPickerSheet(
                        settings = settings,
                        onAssistantSelected = { assistantId ->
                            scope.launch { settingsStore.updateAssistant(assistantId) }
                            context.writeStringPreference("lastConversationId", null)
                            showAssistantPicker = false
                        },
                        onDismiss = { showAssistantPicker = false }
                    )
                }
            }
        }
    }
}

// 认得的 key 显示成界面上的名字，其余直接显示 key
@Composable
private fun storedFieldLabel(key: String): String = when (key) {
    SettingsStore.LOREBOOKS.name -> stringResource(R.string.prompt_page_lorebook_tab)
    SettingsStore.ASSISTANTS.name -> stringResource(R.string.safe_mode_assistants)
    else -> key
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantPickerSheet(
    settings: Settings,
    onAssistantSelected: (Uuid) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var selectedTagIds by remember { mutableStateOf(emptySet<Uuid>()) }
    val filteredAssistants = remember(settings.assistants, selectedTagIds) {
        if (selectedTagIds.isEmpty()) settings.assistants
        else settings.assistants.filter { it.tags.any { id -> id in selectedTagIds } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.safe_mode_assistants),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            if (settings.assistantTags.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(settings.assistantTags, key = { it.id }) { tag ->
                        FilterChip(
                            onClick = {
                                selectedTagIds = if (tag.id in selectedTagIds) {
                                    selectedTagIds - tag.id
                                } else {
                                    selectedTagIds + tag.id
                                }
                            },
                            label = { Text(tag.name) },
                            selected = tag.id in selectedTagIds,
                            shape = RoundedCornerShape(0.dp),
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filteredAssistants, key = { it.id }) { assistant ->
                    val checked = assistant.id == settings.assistantId
                    Card(
                        onClick = {
                            scope.launch {
                                sheetState.hide()
                                onAssistantSelected(assistant.id)
                            }
                        },
                        modifier = Modifier.animateItem(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface,
                            contentColor = if (checked) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Text(
                            text = assistant.name.ifEmpty { stringResource(R.string.safe_mode_default_assistant) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}
