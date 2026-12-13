package com.eterultimate.eteruee.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal const val LARGE_FIELD_MIN_CHARS = 5_000_000

// Use the same keys as the settings reader. Do not expose unrelated DataStore
// fields or authentication flags in the crash recovery UI.
private val recoverableKeys = listOf(
    SettingsStore.THEME_ID,
    SettingsStore.CUSTOM_THEMES,
    SettingsStore.DISPLAY_SETTING,
    SettingsStore.FAVORITE_MODELS,
    SettingsStore.SELECT_MODEL,
    SettingsStore.TITLE_MODEL,
    SettingsStore.TRANSLATE_MODEL,
    SettingsStore.SUGGESTION_MODEL,
    SettingsStore.IMAGE_GENERATION_MODEL,
    SettingsStore.VIDEO_GENERATION_MODEL,
    SettingsStore.TITLE_PROMPT,
    SettingsStore.TRANSLATION_PROMPT,
    SettingsStore.SUGGESTION_PROMPT,
    SettingsStore.OCR_MODEL,
    SettingsStore.OCR_PROMPT,
    SettingsStore.COMPRESS_MODEL,
    SettingsStore.COMPRESS_PROMPT,
    SettingsStore.PROVIDERS,
    SettingsStore.SELECT_ASSISTANT,
    SettingsStore.ASSISTANTS,
    SettingsStore.ASSISTANT_TAGS,
    SettingsStore.SEARCH_SERVICES,
    SettingsStore.SEARCH_COMMON,
    SettingsStore.MCP_SERVERS,
    SettingsStore.WEBDAV_CONFIG,
    SettingsStore.S3_CONFIG,
    SettingsStore.POSTGRES_GATEWAY_CONFIG,
    SettingsStore.ASR_PROVIDERS,
    SettingsStore.SELECTED_ASR_PROVIDER,
    SettingsStore.MEDIA_GENERATION_PROVIDERS,
    SettingsStore.TTS_PROVIDERS,
    SettingsStore.SELECTED_TTS_PROVIDER,
    SettingsStore.NETWORK_SETTING,
    SettingsStore.MODE_INJECTIONS,
    SettingsStore.LOREBOOKS,
    SettingsStore.QUICK_MESSAGES,
    SettingsStore.BACKUP_REMINDER_CONFIG,
)

internal fun Preferences.largeSettings(minChars: Int): List<Pair<String, Int>> =
    recoverableKeys.mapNotNull { key ->
        this[key]?.length?.takeIf { it >= minChars }?.let { key.name to it }
    }.sortedByDescending { it.second }

internal fun DataStore<Preferences>.largeStoredFieldsFlow() = data
    .map { it.largeSettings(LARGE_FIELD_MIN_CHARS) }
    .distinctUntilChanged()
    .flowOn(Dispatchers.Default)

internal fun MutablePreferences.clearLargeSetting(name: String, minChars: Int) {
    val key = recoverableKeys.firstOrNull { it.name == name } ?: return
    if ((this[key]?.length ?: 0) >= minChars) remove(key)
}

// Recheck the threshold atomically in case the user confirmed a stale dialog.
// Removing the key restores the normal reader's default without rewriting all JSON.
internal suspend fun DataStore<Preferences>.resetStoredField(name: String) {
    edit { it.clearLargeSetting(name, LARGE_FIELD_MIN_CHARS) }
}
