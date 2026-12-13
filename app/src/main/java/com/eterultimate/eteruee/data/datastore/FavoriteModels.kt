package com.eterultimate.eteruee.data.datastore

import com.eterultimate.eteruee.ai.provider.ProviderSetting
import com.eterultimate.eteruee.mediagen.provider.MediaGenerationProviderSetting
import kotlin.uuid.Uuid

internal fun normalizeFavoriteModels(
    favorites: List<Uuid>,
    providers: List<ProviderSetting>,
    media: List<MediaGenerationProviderSetting>,
): List<Uuid> {
    if (favorites.isEmpty()) return emptyList()
    val valid = buildSet {
        providers.forEach { provider -> provider.models.forEach { add(it.id) } }
        media.forEach { provider -> provider.models.forEach { add(it.id) } }
    }
    return favorites.distinct().filter { it in valid }
}
