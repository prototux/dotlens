package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EvenAiConfig
import net.prototux.nothingeven.core.data.config.UiConfig
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.ThemeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ConfigSettingsStoreTest {
    @Test
    fun anEditIsSavedToTheConfigAndShownAtOnce() = runTest {
        val config = MemoryConfigStore(AppConfig(evenAi = EvenAiConfig(backend = "lapin")))
        val store = ConfigSettingsStore(config, backgroundScope)
        assertEquals(Outcome.Ok(), store.update { it.copy(theme = ThemeId.Nothing) })
        assertEquals(ThemeId.Nothing, store.settings.value.theme)
        assertEquals("nothing", config.config.value.ui.theme)
        assertEquals("lapin", config.config.value.evenAi.backend, "keys the screens do not show are kept")
    }

    @Test
    fun aRejectedEditChangesNothingAndSaysWhy() = runTest {
        val config = MemoryConfigStore()
        val store = ConfigSettingsStore(config, backgroundScope)
        val bad = store.update { s -> s.copy(endpoints = s.endpoints + (EndpointKind.Llm to Endpoint(EndpointKind.Llm, "ws://llm.local"))) }
        val failed = assertIs<Outcome.Failed>(bad)
        assertTrue("llm.base_url" in failed.detail, failed.detail)
        assertEquals("", store.settings.value.endpoint(EndpointKind.Llm).url)

        config.failWrites = true
        assertIs<Outcome.Failed>(store.update { it.copy(theme = ThemeId.Even) })
        assertEquals(AppSettings().theme, store.settings.value.theme, "the default theme stays")
        assertEquals(0, config.writes)
    }

    @Test
    fun aChangeMadePastTheStoreReachesTheScreens() = runTest {
        val config = MemoryConfigStore()
        val store = ConfigSettingsStore(config, backgroundScope)
        runCurrent()
        config.update { it.copy(ui = UiConfig(theme = "even")) }
        runCurrent()
        assertEquals(ThemeId.Even, store.settings.value.theme)
    }

    @Test
    fun appliedGlassesSettingsAreRemembered() = runTest {
        val config = MemoryConfigStore()
        val store = ConfigSettingsStore(config, backgroundScope)
        assertEquals(Outcome.Ok(), store.remember(SettingChange.WearDetection(true)))
        assertEquals(true, config.config.value.display.wearDetection)
    }

    @Test
    fun exportAndImportNeedThePlatform() = runTest {
        val store = ConfigSettingsStore(MemoryConfigStore(), backgroundScope)
        assertIs<Outcome.Unsupported>(store.export())
        val withTransfer = ConfigSettingsStore(MemoryConfigStore(), backgroundScope, object : ConfigTransfer {
            override suspend fun export() = Outcome.Ok("/tmp/x.zip")
            override suspend fun import() = Outcome.Failed("cancelled")
        })
        assertEquals(Outcome.Ok("/tmp/x.zip"), withTransfer.export())
        assertEquals(Outcome.Failed("cancelled"), withTransfer.import())
    }
}
