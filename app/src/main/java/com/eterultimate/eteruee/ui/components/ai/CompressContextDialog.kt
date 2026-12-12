package com.eterultimate.eteruee.ui.components.ai

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.MinusSign
import com.eterultimate.eteruee.R

@Composable
fun CompressContextDialog(
    onDismiss: () -> Unit,
    onConfirm: (additionalPrompt: String, targetTokens: Int, keepRecentMessages: Int) -> Job
) {
    var additionalPrompt by remember { mutableStateOf("") }
    var selectedTokens by remember { mutableStateOf(2000) }
    var keep by remember { mutableStateOf("0") }
    val recent = keep.toIntOrNull()
    val tokenOptions = listOf(500, 1000, 2000, 4000)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_page_compress_context_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.chat_page_compress_checkpoint_hint))
                // Token size selector
                Text(
                    text = stringResource(R.string.chat_page_compress_target_tokens),
                    style = MaterialTheme.typography.labelMedium
                )
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    tokenOptions.forEachIndexed { index, tokens ->
                        SegmentedButton(
                            selected = selectedTokens == tokens,
                            onClick = { selectedTokens = tokens },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = tokenOptions.size
                            )
                        ) {
                            Text("$tokens")
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = { keep = ((recent ?: 1) - 1).toString() },
                        enabled = (recent ?: 0) > 0,
                    ) { Icon(HugeIcons.MinusSign, contentDescription = "Decrease") }
                    OutlinedTextField(
                        value = keep,
                        onValueChange = { input ->
                            if (input.isEmpty() || input.toIntOrNull()?.let { it >= 0 } == true) keep = input
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.chat_page_compress_keep_recent)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    FilledTonalIconButton(
                        onClick = { keep = ((recent ?: 0) + 1).toString() },
                        enabled = recent != Int.MAX_VALUE,
                    ) { Icon(HugeIcons.Add01, contentDescription = "Increase") }
                }
                // Additional context input
                OutlinedTextField(
                    value = additionalPrompt,
                    onValueChange = { additionalPrompt = it },
                    label = {
                        Text(stringResource(R.string.chat_page_compress_additional_prompt))
                    },
                    placeholder = {
                        Text(stringResource(R.string.chat_page_compress_additional_prompt_hint))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                )

            }
        },
        confirmButton = {
            TextButton(
                enabled = recent != null,
                onClick = {
                    onConfirm(additionalPrompt, selectedTokens, recent ?: 0)
                    onDismiss()
                }
            ) { Text(stringResource(R.string.confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
