package net.prototux.nothingeven.ui.onboarding

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.graph.PermissionItem
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.pairing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FirstRunModelTest {
    private val bluetooth = PermissionItem("android.permission.BLUETOOTH_CONNECT", "Nearby devices", "To talk to the glasses", granted = false, required = true)

    @Test
    fun aFreshInstallStartsTheFlowAndAPairedUpgradeDoesNot() = runTest {
        val fresh = FirstRunModel(FakeGraph(), backgroundScope)
        val upgraded = FakeGraph().apply { devices.pairing.value = pairing() }
        val paired = FirstRunModel(upgraded, backgroundScope)
        runCurrent()
        assertTrue(fresh.state.value.active)
        assertEquals(FirstRunStep.Theme, fresh.state.value.step)
        assertFalse(paired.state.value.active)
    }

    @Test
    fun anInstallFromBeforeTheFlowIsTreatedAsDoneAndMarkedSo() = runTest {
        val configured = FakeGraph()
        configured.settings.settings.value = AppSettings(
            providers = AppSettings().providers.withValues(ProviderRef("llm", "openai"), mapOf("base_url" to SettingValue.Text("http://llm.lan/v1"))),
        )
        val model = FirstRunModel(configured, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.active, "configured, nothing paired: still an upgrade")
        assertTrue(configured.settings.settings.value.firstRunDone, "saved, so a later start does not flash the flow")

        val themed = FakeGraph()
        themed.settings.settings.value = AppSettings(theme = ThemeId.Even)
        val fresh = FirstRunModel(themed, backgroundScope)
        runCurrent()
        assertTrue(fresh.state.value.active, "the look alone is not a configured install")
        assertFalse(themed.settings.settings.value.firstRunDone)
    }

    @Test
    fun backOnTheFirstStepSaysThereIsNowhereToGo() = runTest {
        val model = FirstRunModel(FakeGraph(), backgroundScope)
        runCurrent()
        assertFalse(model.back())
        model.next()
        runCurrent()
        assertTrue(model.back())
        runCurrent()
        assertEquals(FirstRunStep.Theme, model.state.value.step)
    }

    @Test
    fun withoutPermissionsToAskThatStepIsLeftOut() = runTest {
        val graph = FakeGraph()
        val model = FirstRunModel(graph, backgroundScope)
        runCurrent()
        assertFalse(FirstRunStep.Permissions in model.state.value.steps)
        model.next()
        runCurrent()
        assertEquals(FirstRunStep.Glasses, model.state.value.step)

        graph.permissions.items.value = listOf(bluetooth)
        runCurrent()
        // FakeGraph has no background access (desktop-like), so no D50 step.
        assertEquals(FirstRunStep.entries - FirstRunStep.Background, model.state.value.steps)
    }

    @Test
    fun stepsGoForwardAndBackAndPairingMidFlowDoesNotCloseIt() = runTest {
        val graph = FakeGraph()
        graph.permissions.items.value = listOf(bluetooth)
        val model = FirstRunModel(graph, backgroundScope)
        runCurrent()
        model.next()
        runCurrent()
        assertEquals(FirstRunStep.Permissions, model.state.value.step)
        assertEquals(1, graph.permissions.refreshes, "the grants are read again on entering the step")
        model.next()
        runCurrent()
        graph.devices.pairing.value = pairing()
        runCurrent()
        assertTrue(model.state.value.active, "pairing the glasses in the flow must not end it")
        assertTrue(model.state.value.glassesPaired)
        model.back()
        runCurrent()
        assertEquals(FirstRunStep.Permissions, model.state.value.step)
    }

    @Test
    fun finishingOnTheLastStepSavesItAndClosesEvenIfTheStoreDropsTheFlag() = runTest {
        val graph = FakeGraph()
        val model = FirstRunModel(graph, backgroundScope)
        runCurrent()
        repeat(model.state.value.steps.size) {
            model.next()
            runCurrent()
        }
        assertFalse(model.state.value.active)
        assertTrue(graph.settings.settings.value.firstRunDone)

        graph.settings.settings.value = graph.settings.settings.value.copy(firstRunDone = false)
        runCurrent()
        assertFalse(model.state.value.active, "closed for this run whatever the store kept")
    }

    @Test
    fun skipEndsAtOnceAndRestartOpensItAgainFromTheTheme() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing()
        val model = FirstRunModel(graph, backgroundScope)
        runCurrent()
        model.restart()
        runCurrent()
        assertTrue(model.state.value.active, "Settings can start it even with glasses paired")
        assertEquals(FirstRunStep.Theme, model.state.value.step)
        model.finish()
        runCurrent()
        assertFalse(model.state.value.active)
    }

    @Test
    fun pickingAThemeOnlyEditsTheSettings() = runTest {
        val graph = FakeGraph()
        val model = FirstRunModel(graph, backgroundScope)
        model.setTheme(ThemeId.Even)
        runCurrent()
        assertEquals(ThemeId.Even, model.state.value.theme)
        assertTrue(graph.devices.calls.isEmpty(), "no link call: ${graph.devices.calls}")
    }

    @Test
    fun aPermissionIsAskedThroughThePlatformGate() = runTest {
        val graph = FakeGraph()
        graph.permissions.items.value = listOf(bluetooth)
        val model = FirstRunModel(graph, backgroundScope)
        runCurrent()
        assertEquals(listOf(bluetooth), model.state.value.missingRequired)
        model.request(bluetooth)
        runCurrent()
        assertEquals(listOf(bluetooth.id), graph.permissions.requested)
        assertTrue(model.state.value.missingRequired.isEmpty())
    }

    @Test
    fun aPermissionTheSystemNoLongerAsksForOpensItsSettingsPage() = runTest {
        val graph = FakeGraph()
        val blocked = bluetooth.copy(blocked = true)
        graph.permissions.items.value = listOf(blocked)
        val model = FirstRunModel(graph, backgroundScope)
        model.openSettings(blocked)
        runCurrent()
        assertEquals(listOf(blocked.id), graph.permissions.settingsOpened)
        assertTrue(graph.permissions.requested.isEmpty(), "no prompt the system would drop anyway")
    }
}
