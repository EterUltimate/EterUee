package com.eterultimate.eteruee.ui.hooks

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.eterultimate.eteruee.asr.ASRController
import com.eterultimate.eteruee.asr.ASRProviderSetting
import com.eterultimate.eteruee.asr.ASRState
import com.eterultimate.eteruee.asr.providers.DashScopeASRController
import com.eterultimate.eteruee.asr.providers.DeepSeekASRController
import com.eterultimate.eteruee.asr.providers.MiMoASRController
import com.eterultimate.eteruee.asr.providers.OpenAIRealtimeASRController
import com.eterultimate.eteruee.asr.providers.StepASRController
import com.eterultimate.eteruee.asr.providers.VolcengineASRController
import com.eterultimate.eteruee.data.datastore.SettingsStore
import com.eterultimate.eteruee.data.datastore.getSelectedASRProvider
import okhttp3.OkHttpClient
import org.koin.compose.koinInject

@Composable
fun rememberCustomAsrState(): CustomAsrState {
    val context = LocalContext.current
    val settingsStore = koinInject<SettingsStore>()
    val httpClient = koinInject<OkHttpClient>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()

    val provider = settings.getSelectedASRProvider()
    val asrState = remember(context, httpClient, provider) {
        CustomAsrStateImpl(context.applicationContext, httpClient, provider)
    }

    LaunchedEffect(asrState) {
        asrState.state.collect { state ->
            if (!state.isRecording) asrState.releaseFocus()
        }
    }

    DisposableEffect(asrState) {
        onDispose {
            asrState.cleanup()
        }
    }

    return asrState
}

interface CustomAsrState {
    val state: StateFlow<ASRState>
    fun start(onTranscriptChange: (String) -> Unit)
    fun stop()
    fun cleanup()
}

private class CustomAsrStateImpl(
    private val context: Context,
    private val httpClient: OkHttpClient,
    provider: ASRProviderSetting?,
) : CustomAsrState {
    private val controller = provider?.let { createController(it) }
    private var hasFocus = false
    private val idleState = MutableStateFlow(ASRState())

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change < 0 && state.value.isRecording) stop()
        }
        .setAcceptsDelayedFocusGain(false)
        .build()

    override val state: StateFlow<ASRState>
        get() = controller?.state ?: idleState

    override fun start(onTranscriptChange: (String) -> Unit) {
        if (controller == null || state.value.isRecording) return
        hasFocus = audioManager.requestAudioFocus(audioFocusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!hasFocus) return
        try {
            controller.start(onTranscriptChange)
        } finally {
            if (!state.value.isRecording) releaseFocus()
        }
    }

    override fun stop() {
        try {
            controller?.stop()
        } finally {
            releaseFocus()
        }
    }

    fun releaseFocus() {
        if (!hasFocus) return
        hasFocus = false
        audioManager.abandonAudioFocusRequest(audioFocusRequest)
    }

    override fun cleanup() {
        try {
            controller?.dispose()
        } finally {
            releaseFocus()
        }
    }

    private fun createController(provider: ASRProviderSetting): ASRController? {
        return when (provider) {
            is ASRProviderSetting.OpenAIRealtime -> {
                if (provider.apiKey.isBlank()) return null
                OpenAIRealtimeASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.DashScope -> {
                if (provider.apiKey.isBlank()) return null
                DashScopeASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.Volcengine -> {
                if (provider.apiKey.isBlank()) return null
                VolcengineASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.MiMo -> {
                if (provider.apiKey.isBlank()) return null
                MiMoASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.Step -> {
                if (provider.apiKey.isBlank()) return null
                StepASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.DeepSeek -> {
                if (provider.apiKey.isBlank()) return null
                DeepSeekASRController(context, httpClient, provider)
            }
        }
    }
}
