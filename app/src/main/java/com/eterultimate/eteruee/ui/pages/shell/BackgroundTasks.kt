package com.eterultimate.eteruee.ui.pages.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.service.BackgroundShellManager
import com.eterultimate.eteruee.service.BackgroundShellTask
import com.eterultimate.eteruee.workspace.WorkspaceStorageMounts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackgroundTasksButton() {
    val tasks by BackgroundShellManager.tasks.collectAsState()
    var show by remember { mutableStateOf(false) }
    TextButton(onClick = { show = true }) {
        Text(stringResource(R.string.sync_shell_tasks, tasks.count { it.status == "running" }))
    }
    if (!show) return
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(stringResource(R.string.sync_shell_workspace)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (tasks.isEmpty()) item { Text(stringResource(R.string.sync_shell_empty)) }
                items(tasks, key = { it.id }) { task -> TaskCard(task) }
                item { StorageMounts() }
            }
        },
        confirmButton = {
            TextButton(onClick = { show = false }) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

@Composable
private fun TaskCard(task: BackgroundShellTask) {
    val scope = rememberCoroutineScope()
    val running = task.status == "running"
    var expanded by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }
    LaunchedEffect(task, expanded) {
        if (!expanded) return@LaunchedEffect
        do {
            log = BackgroundShellManager.logTail(task.conversationId, task.id)
            if (running) delay(800)
        } while (running)
    }
    ElevatedCard {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            if (task.description.isNotEmpty()) Text(task.description, style = MaterialTheme.typography.titleSmall)
            SelectionContainer { Text(task.command, fontFamily = FontFamily.Monospace, maxLines = if (expanded) Int.MAX_VALUE else 3) }
            Text(
                stringResource(
                    when (task.status) {
                        "running" -> R.string.sync_shell_running
                        "completed" -> R.string.sync_shell_completed
                        "killed" -> R.string.sync_shell_killed
                        else -> R.string.sync_shell_failed
                    }
                ) + (task.exitCode?.let { " ($it)" }.orEmpty())
            )
            Row {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.sync_shell_hide else R.string.sync_shell_log))
                }
                if (running) TextButton(onClick = {
                    scope.launch { BackgroundShellManager.kill(task.conversationId, task.id) }
                }) { Text(stringResource(R.string.sync_shell_stop)) }
            }
            if (expanded) SelectionContainer {
                Text(log.ifEmpty { "…" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StorageMounts() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(WorkspaceStorageMounts.selected(context)) }
    var input by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.sync_shell_mounts), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.sync_shell_mount_help))
        selected.forEach { path ->
            Row {
                Text(path, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    WorkspaceStorageMounts.remove(context, path)
                    selected = WorkspaceStorageMounts.selected(context)
                }) { Text(stringResource(R.string.sync_shell_remove)) }
            }
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; invalid = false },
            singleLine = true,
            isError = invalid,
            label = { Text("/sdcard/Documents") },
        )
        if (invalid) Text(stringResource(R.string.sync_shell_mount_error), color = MaterialTheme.colorScheme.error)
        TextButton(enabled = input.isNotBlank(), onClick = {
            val path = input
            scope.launch {
                invalid = withContext(Dispatchers.IO) {
                    runCatching { WorkspaceStorageMounts.add(context, path) }.isFailure
                }
                if (!invalid) {
                    input = ""
                    selected = WorkspaceStorageMounts.selected(context)
                }
            }
        }) { Text(stringResource(R.string.sync_shell_add)) }
    }
}
