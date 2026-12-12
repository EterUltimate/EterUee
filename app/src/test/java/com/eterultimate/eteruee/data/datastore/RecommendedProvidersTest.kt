package com.eterultimate.eteruee.data.datastore

import com.eterultimate.eteruee.ai.provider.ProviderSetting
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedProvidersTest {
    @Test
    fun newInstallUsesOnlySystemTtsByDefault() {
        assertEquals(listOf(DEFAULT_SYSTEM_TTS_ID), DEFAULT_TTS_PROVIDERS.map { it.id })
    }

    @Test
    fun duplicateFavoritesPreserveOrderAndIncludeDedicatedMediaModels() {
        val provider = RECOMMENDED_PROVIDERS.single { it.id == SEAN_AI_PROVIDER_ID }
        val media = com.eterultimate.eteruee.mediagen.provider.MediaGenerationProviderSetting.ApiMart()
        val chatId = provider.models.first().id
        val mediaId = media.models.first().id
        val favorites = listOf(mediaId, chatId, mediaId, chatId, kotlin.uuid.Uuid.random())
        assertEquals(listOf(mediaId, chatId), normalizeFavoriteModels(favorites, listOf(provider), listOf(media)))
    }

    @Test
    fun recommendationsHaveUniqueBuiltInCounterpartsAndNoBundledKeys() {
        assertEquals(DEFAULT_PROVIDERS.size, DEFAULT_PROVIDERS.distinctBy { it.id }.size)
        assertEquals(RECOMMENDED_PROVIDERS.size, RECOMMENDED_PROVIDERS.distinctBy { it.id }.size)
        for (provider in RECOMMENDED_PROVIDERS) {
            val builtin = DEFAULT_PROVIDERS.single { it.id == provider.id }
            assertTrue(builtin.enabled)
            assertTrue((builtin as ProviderSetting.OpenAI).apiKey.isEmpty())
            assertTrue((provider as ProviderSetting.OpenAI).apiKey.isEmpty())
            assertEquals(provider.baseUrl, builtin.baseUrl)
        }
        assertFalse(DEFAULT_PROVIDERS.any { it.name.equals("AiHubMix", ignoreCase = true) })
        assertTrue(DEFAULT_PROVIDERS.single { it.id == DEFAULT_ETERUEE_PROVIDER_ID }.enabled)
        assertFalse(DEFAULT_PROVIDERS.single { it.id == DEFAULT_LOCAL_SAPI_PROVIDER_ID }.enabled)
    }

    @Test
    fun duplicateRecommendationsHaveIndependentModelIdsAndRestoreDescriptions() {
        val template = RECOMMENDED_PROVIDERS.single { it.id == SEAN_AI_PROVIDER_ID }
        val first = template.copyForRecommendation()
        val second = template.copyForRecommendation()
        assertNotEquals(template.id, first.id)
        assertNotEquals(first.id, second.id)
        assertTrue(first.models.isNotEmpty())
        assertTrue(first.models.none { model -> (second.models + template.models).any { it.id == model.id } })
        val persisted = Json.encodeToString<ProviderSetting>(first)
        val restored = Json.decodeFromString<ProviderSetting>(persisted)
        assertSame(template, restored.recommendationForDisplay())
        assertFalse(restored.builtIn)
    }
}
