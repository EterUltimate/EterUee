package com.eterultimate.eteruee.data.datastore

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LargeSettingsTest {
    @Test
    fun onlyKnownLargeSettingsCanBeReset() {
        val unrelated = stringPreferencesKey("extension")
        val preferences = mutablePreferencesOf(
            unrelated to "untouched",
            SettingsStore.LOREBOOKS to "1234",
            SettingsStore.ASSISTANTS to "123456",
            SettingsStore.DISPLAY_SETTING to "123",
        )
        assertEquals(
            listOf(SettingsStore.ASSISTANTS.name to 6, SettingsStore.LOREBOOKS.name to 4),
            preferences.largeSettings(4),
        )
        preferences.clearLargeSetting(unrelated.name, 4)
        preferences.clearLargeSetting(SettingsStore.LOREBOOKS.name, 4)
        preferences[SettingsStore.ASSISTANTS] = "new"
        preferences.clearLargeSetting(SettingsStore.ASSISTANTS.name, 4)
        assertNull(preferences[SettingsStore.LOREBOOKS])
        assertEquals("untouched", preferences[unrelated])
        assertEquals("new", preferences[SettingsStore.ASSISTANTS])
        assertEquals("123", preferences[SettingsStore.DISPLAY_SETTING])
    }
}
