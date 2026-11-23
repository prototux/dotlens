package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.home.Connection
import net.prototux.nothingeven.ui.home.HomeModel
import net.prototux.nothingeven.ui.home.LinkSummary
import net.prototux.nothingeven.ui.home.Wear
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.FeatureSettings
import net.prototux.nothingeven.ui.model.NotificationSettings
import kotlin.test.assertIs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeModelTest {
    private val ready = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Ready)

    @Test
    fun nothingPairedShowsNotPaired() = runTest {
        val model = HomeModel(FakeGraph(), backgroundScope)
        runCurrent()
        assertEquals(Connection.NotPaired, model.state.value.glasses)
        assertTrue(model.state.value.lenses.isEmpty())
        assertNull(model.state.value.ring)
    }

    @Test
    fun perLensBatteryFirmwareAndLink() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing(ring = RING)
        graph.devices.glasses.value = GlassesStatus(
            links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Recovering),
            battery = mapOf(Lens.Left to 81, Lens.Right to 79),
            firmware = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.2.208"),
        )
        graph.devices.ring.value = RingStatus(link = LinkState.Ready, battery = 64)
        val model = HomeModel(graph, backgroundScope)
        runCurrent()

        val ui = model.state.value
        assertEquals(Connection.Connecting, ui.glasses)
        assertEquals(listOf(81, 79), ui.lenses.map { it.battery })
        assertEquals("2.2.2.208", ui.lenses.single { it.lens == Lens.Right }.firmware)
        assertEquals(Connection.Connecting, ui.lenses.single { it.lens == Lens.Right }.connection)
        assertEquals(Connection.Connected, ui.ring?.connection)
        assertEquals(64, ui.ring?.battery)
    }

    @Test
    fun silentModeQuickActionSendsTheOppositeValue() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing()
        graph.devices.glasses.value = GlassesStatus(links = ready)
        graph.devices.glassesSettings.value = GlassesSettings(silentMode = false)
        val model = HomeModel(graph, backgroundScope)
        runCurrent()

        assertTrue(model.state.value.connected)
        model.toggleSilentMode()
        runCurrent()
        assertEquals(listOf<SettingChange>(SettingChange.SilentMode(true)), graph.devices.applied)
    }

    @Test
    fun silentModeUnknownSendsNothing() = runTest {
        val graph = FakeGraph()
        val model = HomeModel(graph, backgroundScope)
        runCurrent()
        model.toggleSilentMode()
        runCurrent()
        assertTrue(graph.devices.applied.isEmpty())
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
    }

    @Test
    fun aPortErrorIsShownAsTheNotice() = runTest {
        val graph = FakeGraph()
        graph.devices.result = PortResult.NotConnected
        val model = HomeModel(graph, backgroundScope)
        model.sendTestNotification()
        runCurrent()
        assertEquals(Outcome.Failed("Glasses not connected"), model.state.value.actions.last?.outcome)
    }

    @Test
    fun theTestNotificationExplainsWhenNotificationsAreOff() = runTest {
        // Hardware test 1: nothing showed and nothing said why (I113).
        val graph = FakeGraph()
        graph.settings.settings.value = AppSettings(notifications = NotificationSettings(enabled = false))
        val model = HomeModel(graph, backgroundScope)
        model.sendTestNotification()
        runCurrent()
        val outcome = assertIs<Outcome.Failed>(model.state.value.actions.last?.outcome)
        assertTrue("Apps > Notifications" in outcome.detail, outcome.detail)
        assertTrue("testNotification" !in graph.devices.calls, "nothing is sent")

        graph.settings.settings.value = AppSettings(features = Feature.entries.associateWith { FeatureSettings(enabled = it != Feature.Notifications) })
        model.sendTestNotification()
        runCurrent()
        assertEquals(Outcome.Failed("Notifications are turned off in Settings > Features"), model.state.value.actions.last?.outcome)
    }

    @Test
    fun wearAndTheRingsDetails() = runTest {
        val graph = FakeGraph()
        graph.devices.pairing.value = pairing(ring = RING)
        graph.devices.glasses.value = GlassesStatus(links = ready, wearing = true)
        graph.devices.ring.value = RingStatus(link = LinkState.Ready, battery = 50, wearing = false, hand = Hand.Left)
        graph.devices.glassesSettings.value = GlassesSettings(wearDetection = false)
        val model = HomeModel(graph, backgroundScope)
        runCurrent()

        val ui = model.state.value
        assertEquals(Wear.Worn, ui.wear)
        assertEquals(false, ui.wearDetection)
        assertEquals(false, ui.ring?.wearing)
        assertEquals(Hand.Left, ui.ring?.hand)

        graph.devices.glasses.value = GlassesStatus(links = ready, wearing = false)
        runCurrent()
        assertEquals(Wear.NotWorn, model.state.value.wear)
        assertEquals(Wear.Unknown, Wear.of(null))
    }

    @Test
    fun linkSummaryRules() {
        assertEquals(Connection.Connected, LinkSummary.ofGlasses(true, ready))
        assertEquals(Connection.Connected, LinkSummary.ofGlasses(true, ready + (Lens.Right to LinkState.Probing)))
        assertEquals(Connection.Connecting, LinkSummary.ofGlasses(true, mapOf(Lens.Left to LinkState.Ready)))
        assertEquals(Connection.Error, LinkSummary.ofGlasses(true, ready + (Lens.Left to LinkState.Error)))
        assertEquals(Connection.Disconnected, LinkSummary.ofGlasses(true, emptyMap()))
        assertEquals(Connection.NotPaired, LinkSummary.ofGlasses(false, ready))
    }
}
