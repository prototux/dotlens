package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.settings.SettingsModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsModelTest {
    @Test
    fun switchingThemeNeverTouchesTheDevices() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        ThemeId.entries.forEach { model.setTheme(it) }
        model.setDarkMode(DarkMode.Dark)
        model.setTheme(ThemeId.Nothing)
        runCurrent()

        assertEquals(ThemeId.Nothing, model.state.value.settings.theme)
        assertEquals(DarkMode.Dark, model.state.value.settings.darkMode)
        assertTrue(graph.devices.calls.isEmpty(), "no link or port call: ${graph.devices.calls}")
    }

    @Test
    fun evenCloudStaysOffUntilConfirmed() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.settings.evenCloud)

        model.requestEvenCloud(true)
        runCurrent()
        assertTrue(model.state.value.confirmingEvenCloud)
        assertFalse(graph.settings.settings.value.evenCloud, "nothing saved before confirmation")

        model.cancelEvenCloud()
        runCurrent()
        assertFalse(model.state.value.confirmingEvenCloud)
        assertFalse(graph.settings.settings.value.evenCloud)

        model.requestEvenCloud(true)
        model.confirmEvenCloud()
        runCurrent()
        assertTrue(graph.settings.settings.value.evenCloud)

        model.requestEvenCloud(false)
        runCurrent()
        assertFalse(graph.settings.settings.value.evenCloud, "off needs no confirmation")
        assertFalse(model.state.value.confirmingEvenCloud)
    }

    @Test
    fun aFeatureCannotOptIntoEvenCloudWhileTheMasterSwitchIsOff() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        model.setFeatureEvenCloud(Feature.EvenAi, true)
        runCurrent()
        assertFalse(graph.settings.settings.value.feature(Feature.EvenAi).evenCloud)

        model.requestEvenCloud(true)
        model.confirmEvenCloud()
        model.setFeatureEvenCloud(Feature.EvenAi, true)
        model.setFeatureEvenCloud(Feature.Notes, true)
        runCurrent()
        val s = graph.settings.settings.value
        assertTrue(s.mayUseEvenCloud(Feature.EvenAi))
        assertFalse(s.feature(Feature.Notes).evenCloud, "Even cloud cannot serve Notes")
    }

    @Test
    fun featuresCanBeTurnedOff() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        model.setFeatureEnabled(Feature.Conversate, false)
        runCurrent()
        assertFalse(model.state.value.settings.feature(Feature.Conversate).enabled)
        assertTrue(model.state.value.settings.feature(Feature.Translate).enabled)
    }

    @Test
    fun exportAndImportReportThePlatformResult() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        model.exportConfig()
        runCurrent()
        assertEquals(Outcome.Ok("saved to /tmp/x"), model.state.value.actions.last?.outcome)
        model.importConfig()
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Unsupported)
    }
}
