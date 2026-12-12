package com.eterultimate.eteruee.data.ai

import com.eterultimate.eteruee.ai.provider.Model
import com.eterultimate.eteruee.ai.provider.ProviderSetting
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class ConfiguredModelTest {
    private val first = Model("same", "First model")
    private val selected = Model("same", "Selected model", providerOverwrite = ProviderSetting.OpenAI())
    private val models = listOf(first, selected)

    @Test fun configuredUuidWinsOverEarlierSameBackendIdAndDisplayName() {
        assertSame(selected, models.configuredModel(selected.copy(displayName = first.displayName)))
        assertSame(selected.providerOverwrite, models.configuredModel(selected)?.providerOverwrite)
    }

    @Test fun legacyNamesResolveOnlyUnambiguousTargets() {
        assertSame(first, models.configuredModel(Model(displayName = first.displayName)))
        assertSame(selected, models.configuredModel(Model("same", selected.displayName)))
        assertSame(first, listOf(first).configuredModel(Model(first.modelId)))
        assertNull(models.configuredModel(Model("custom")))
        assertThrows(IllegalArgumentException::class.java) { models.configuredModel(Model("same")) }
        assertThrows(IllegalArgumentException::class.java) {
            listOf(first, first.copy(modelId = "other")).configuredModel(Model(displayName = first.displayName))
        }
    }
}
