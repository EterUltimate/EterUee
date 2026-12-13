package com.eterultimate.eteruee.ui.components.ai

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.asr.ASRStatus
import com.eterultimate.eteruee.ui.components.ui.KeepScreenOn
import com.eterultimate.eteruee.ui.hooks.ChatInputState
import com.eterultimate.eteruee.ui.hooks.rememberCustomAsrState
import kotlinx.coroutines.launch

@Composable
internal fun DictationButton(input: ChatInputState) {
    key(input) {
        val context = LocalContext.current
        val asr = rememberCustomAsrState()
        val state by asr.state.collectAsStateWithLifecycle()
        val scope = rememberCoroutineScope()
        fun start() {
            val base = input.textContent.text.toString()
            var previous = base
            asr.start { transcript ->
                scope.launch {
                    // Never replace text edited or sent while waiting for a final transcript.
                    if (input.textContent.text.toString() != previous) return@launch
                    val space = if (base.isBlank() || transcript.isBlank()) "" else " "
                    previous = base + space + transcript
                    input.setMessageText(previous)
                }
            }
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) start()
            else Toast.makeText(context, R.string.permission_microphone_desc, Toast.LENGTH_SHORT).show()
        }
        LaunchedEffect(state.errorMessage) {
            state.errorMessage?.takeIf { it.isNotBlank() }?.let {
                Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            }
        }
        if (state.isRecording) KeepScreenOn()
        if (state.isAvailable || state.isRecording) {
            AsrButton(state) {
                when (state.status) {
                    ASRStatus.Listening -> asr.stop()
                    ASRStatus.Connecting, ASRStatus.Stopping -> Unit
                    ASRStatus.Idle, ASRStatus.Error -> {
                        val mic = Manifest.permission.RECORD_AUDIO
                        if (ContextCompat.checkSelfPermission(context, mic) == PackageManager.PERMISSION_GRANTED) start()
                        else permission.launch(mic)
                    }
                }
            }
        }
    }
}
