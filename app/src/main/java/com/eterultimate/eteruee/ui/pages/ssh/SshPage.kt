package com.eterultimate.eteruee.ui.pages.ssh

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.ui.components.nav.BackButton
import com.jcraft.jsch.ChannelShell
import com.eterultimate.eteruee.workspace.SshConnection
import com.eterultimate.eteruee.workspace.SshEndpoint
import com.eterultimate.eteruee.workspace.SshHostKeyException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ServerStack01

private data class SshTerminalSession(
    val connection: SshConnection,
    val channel: ChannelShell,
    val input: OutputStream,
    val output: java.io.InputStream,
)

private fun openSshShell(
    target: SshEndpoint,
    jump: SshEndpoint?,
    timeoutSeconds: Int,
): SshTerminalSession {
    val connection = SshConnection.open(target, jump, timeoutSeconds)
    try {
        val channel = connection.session.openChannel("shell") as ChannelShell
        channel.setPty(true)
        channel.setPtyType("xterm")
        // Install both ends before connecting so the login banner cannot be lost.
        val terminal = SshTerminalSession(connection, channel, channel.outputStream, channel.inputStream)
        channel.connect(timeoutSeconds * 1000)
        return terminal
    } catch (e: Exception) {
        connection.close()
        throw e
    }
}

private fun SshTerminalSession.close() {
    runCatching { input.close() }
    runCatching { output.close() }
    runCatching { channel.disconnect() }
    runCatching { connection.close() }
}

private fun SshTerminalSession.sendLine(command: String) = synchronized(this) {
    input.write((command + "\n").toByteArray(Charsets.UTF_8))
    input.flush()
}

private suspend fun readSshShellOutput(
    terminalSession: SshTerminalSession,
    onOutput: (String) -> Unit,
) = withContext(Dispatchers.IO) {
    val buffer = CharArray(4096)
    terminalSession.output.reader(Charsets.UTF_8).use { reader ->
        while (isActive) {
            val count = runInterruptible { reader.read(buffer) }
            if (count < 0) break
            val chunk = String(buffer, 0, count)
            withContext(Dispatchers.Main) { onOutput(chunk) }
        }
    }
}

@Composable
fun SshPage() {
    val scope = rememberCoroutineScope()
    var terminalSession by remember { mutableStateOf<SshTerminalSession?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    var terminalOutput by remember { mutableStateOf("") }

    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var username by remember { mutableStateOf("") }
    var useKeyAuth by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var privateKey by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }

    var useJump by remember { mutableStateOf(false) }
    var jumpHost by remember { mutableStateOf("") }
    var jumpPort by remember { mutableStateOf("22") }
    var jumpUsername by remember { mutableStateOf("") }
    var jumpUseKey by remember { mutableStateOf(false) }
    var jumpPassword by remember { mutableStateOf("") }
    var jumpKey by remember { mutableStateOf("") }
    var jumpPassphrase by remember { mutableStateOf("") }
    var jumpPin by remember { mutableStateOf("") }
    var targetPin by remember { mutableStateOf("") }
    var unverified by remember { mutableStateOf<SshHostKeyException?>(null) }

    var commandInput by remember { mutableStateOf("") }
    var isConnecting by remember { mutableStateOf(false) }

    fun canConnect(): Boolean {
        if (isConnecting || terminalSession != null) return false
        if (host.isBlank() || username.isBlank() || (port.toIntOrNull() ?: 0) !in 1..65535) return false
        if (useJump) {
            if (jumpHost.isBlank() || jumpUsername.isBlank() || (jumpPort.toIntOrNull() ?: 0) !in 1..65535) return false
            if (if (jumpUseKey) jumpKey.isBlank() else jumpPassword.isBlank()) return false
        }
        if (!useKeyAuth && password.isBlank()) return false
        if (useKeyAuth && privateKey.isBlank()) return false
        return true
    }

    fun disconnect() {
        readJob?.cancel()
        readJob = null
        terminalSession?.close()
        terminalSession = null
    }

    fun connect() {
        if (!canConnect()) return
        val portNum = port.toIntOrNull() ?: 22
        isConnecting = true
        terminalOutput = "Connecting to $username@$host:$portNum...\n"

        val target = SshEndpoint(
            host, portNum, username,
            if (useKeyAuth) null else password,
            if (useKeyAuth) privateKey else null,
            passphrase.takeIf { useKeyAuth && it.isNotBlank() },
            targetPin.takeIf { useJump },
        )
        val jump = if (useJump) SshEndpoint(
            jumpHost, jumpPort.toInt(), jumpUsername,
            if (jumpUseKey) null else jumpPassword,
            if (jumpUseKey) jumpKey else null,
            jumpPassphrase.takeIf { jumpUseKey && it.isNotBlank() },
            jumpPin,
        ) else null
        scope.launch(Dispatchers.IO) {
            var pending: SshTerminalSession? = null
            try {
                val opened = openSshShell(target, jump, 30)
                pending = opened
                withContext(Dispatchers.Main) {
                    terminalSession = opened
                    pending = null
                    terminalOutput += "Connected.\n"
                    readJob = scope.launch {
                        try {
                            readSshShellOutput(opened) { chunk ->
                                if (terminalSession === opened) terminalOutput = (terminalOutput + chunk).takeLast(131072)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (terminalSession === opened) terminalOutput += "\n[SSH] ${e.javaClass.simpleName}\n"
                        } finally {
                            if (terminalSession === opened) {
                                terminalSession = null
                                opened.close()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (e is SshHostKeyException) unverified = e
                    else terminalOutput += "Connection failed: ${e.message ?: e.javaClass.simpleName}\n"
                }
            } finally {
                pending?.close()
                withContext(Dispatchers.Main) {
                    isConnecting = false
                }
            }
        }
    }

    fun sendCurrentCommand() {
        val currentSession = terminalSession ?: return
        val line = commandInput
        if (line.isBlank()) return
        commandInput = ""
        scope.launch(Dispatchers.IO) {
            runCatching { currentSession.sendLine(line) }
                .onFailure { error ->
                    withContext(Dispatchers.Main) {
                        if (terminalSession === currentSession) terminalOutput += "\n[send failed] ${error.message ?: error.javaClass.simpleName}\n"
                    }
                }
        }
    }

    DisposableEffect(Unit) {
        onDispose { disconnect() }
    }

    unverified?.let { key ->
        AlertDialog(
            onDismissRequest = { unverified = null },
            title = { Text(stringResource(if (key.changed) R.string.sync_shell_ssh_changed else R.string.sync_shell_ssh_verify)) },
            text = {
                Text(key.host + "\n" + key.actual + "\n\n" + stringResource(R.string.sync_shell_ssh_pin_help))
            },
            confirmButton = {
                if (!key.changed) TextButton(onClick = {
                    if (key.jumpHost) jumpPin = key.actual else targetPin = key.actual
                    unverified = null
                }) { Text(stringResource(R.string.sync_shell_ssh_trust)) }
            },
            dismissButton = {
                TextButton(onClick = { unverified = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ssh_page_title)) },
                navigationIcon = { BackButton() },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ssh_page_connection),
                            style = MaterialTheme.typography.titleMedium,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = { host = it },
                                modifier = Modifier.weight(2f),
                                label = { Text(stringResource(R.string.ssh_page_host)) },
                                singleLine = true,
                                leadingIcon = { Icon(HugeIcons.ServerStack01, null) },
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { port = it.filter { c -> c.isDigit() } },
                                modifier = Modifier.weight(1f),
                                label = { Text(stringResource(R.string.ssh_page_port)) },
                                singleLine = true,
                            )
                        }

                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.ssh_page_username)) },
                            singleLine = true,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = !useKeyAuth,
                                onClick = { useKeyAuth = false },
                                label = { Text(stringResource(R.string.ssh_page_password_auth)) },
                            )
                            FilterChip(
                                selected = useKeyAuth,
                                onClick = { useKeyAuth = true },
                                label = { Text(stringResource(R.string.ssh_page_key_auth)) },
                            )
                        }

                        if (!useKeyAuth) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ssh_page_password)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                            )
                        } else {
                            OutlinedTextField(
                                value = privateKey,
                                onValueChange = { privateKey = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ssh_page_private_key)) },
                                minLines = 4,
                                maxLines = 8,
                            )
                            OutlinedTextField(
                                value = passphrase,
                                onValueChange = { passphrase = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ssh_page_passphrase)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                            )
                        }

                        FilterChip(
                            selected = useJump,
                            onClick = { useJump = !useJump },
                            label = { Text(stringResource(R.string.sync_shell_ssh_jump)) },
                        )
                        if (useJump) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    jumpHost, { jumpHost = it }, Modifier.weight(2f),
                                    label = { Text(stringResource(R.string.ssh_page_host)) }, singleLine = true,
                                )
                                OutlinedTextField(
                                    jumpPort, { jumpPort = it.filter(Char::isDigit) }, Modifier.weight(1f),
                                    label = { Text(stringResource(R.string.ssh_page_port)) }, singleLine = true,
                                )
                            }
                            OutlinedTextField(
                                jumpUsername, { jumpUsername = it }, Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.ssh_page_username)) }, singleLine = true,
                            )
                            FilterChip(
                                selected = jumpUseKey,
                                onClick = { jumpUseKey = !jumpUseKey },
                                label = { Text(stringResource(R.string.sync_shell_ssh_jump_key)) },
                            )
                            if (jumpUseKey) {
                                OutlinedTextField(
                                    jumpKey, { jumpKey = it }, Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.ssh_page_private_key)) },
                                    minLines = 4, maxLines = 8, visualTransformation = PasswordVisualTransformation(),
                                )
                                OutlinedTextField(
                                    jumpPassphrase, { jumpPassphrase = it }, Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.ssh_page_passphrase)) },
                                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                                )
                            } else {
                                OutlinedTextField(
                                    jumpPassword, { jumpPassword = it }, Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.ssh_page_password)) },
                                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                            Text(stringResource(R.string.sync_shell_ssh_pin_help))
                            OutlinedTextField(
                                jumpPin, { jumpPin = it }, Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.sync_shell_ssh_jump_fingerprint)) }, singleLine = true,
                            )
                            OutlinedTextField(
                                targetPin, { targetPin = it }, Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.sync_shell_ssh_target_fingerprint)) }, singleLine = true,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            if (terminalSession == null) {
                                Button(onClick = { connect() }, enabled = canConnect()) {
                                    Text(if (isConnecting) "Connecting" else "Connect")
                                }
                            } else {
                                Button(onClick = { disconnect() }) {
                                    Text("Disconnect")
                                }
                            }
                        }
                    }
                }
            }

            item {
                SshTerminalPane(
                    host = host.ifBlank { "host" },
                    username = username.ifBlank { "user" },
                    output = terminalOutput,
                    commandInput = commandInput,
                    onCommandInputChange = { commandInput = it },
                    isConnected = terminalSession != null,
                    onExecute = { sendCurrentCommand() },
                )
            }
        }
    }
}

@Composable
private fun SshTerminalPane(
    host: String,
    username: String,
    output: String,
    commandInput: String,
    onCommandInputChange: (String) -> Unit,
    isConnected: Boolean,
    onExecute: () -> Unit,
) {
    val terminalColor = Color(0xFF101418)
    val terminalText = Color(0xFFE7ECEF)
    val promptColor = Color(0xFF8BD5A7)
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isConnected) {
        if (isConnected) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp),
        colors = CardDefaults.cardColors(containerColor = terminalColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (output.isBlank()) {
                Text(
                    text = stringResource(R.string.ssh_page_empty_hint),
                    color = terminalText.copy(alpha = 0.64f),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                SelectionContainer {
                    Text(
                        text = output,
                        color = terminalText,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = isConnected) {
                        focusRequester.requestFocus()
                        keyboardController?.show()
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$username@$host$ ",
                    color = promptColor,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                BasicTextField(
                    value = commandInput,
                    onValueChange = onCommandInputChange,
                    enabled = isConnected,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = terminalText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onExecute() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (it.isFocused) {
                                keyboardController?.show()
                            }
                        }
                        .background(Color.Transparent),
                )
                if (!isConnected) {
                    Text(
                        text = " disconnected",
                        color = terminalText.copy(alpha = 0.64f),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}
