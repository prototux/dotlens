package net.prototux.nothingeven.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.NotificationsConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The desktop graph's device side end to end on the simulator, in real time (the driver and sim run on
 * their own clocks, as in `ne sim-demo`): pre-paired connect, a port call, a failing Bluetooth backend, and
 * the P2 features feeding the simulated glasses.
 */
class DesktopDevicesSimTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val diagnostics = LogDiagnostics()
    private val sim = SimulatorBackend(scope, prePaired = true)
    private val config = G2DriverConfig(utcOffset = { Duration.ZERO }, log = diagnostics::append)

    private val bluetooth = BluetoothBackend { throw IllegalStateException("no adapter") }
    // Notifications on: the feature pushes the allow list (with the app's own id) that lets the test notification
    // through the glasses' whitelist, which the simulator now enforces like the firmware (I113).
    private val settings = MutableStateFlow(AppConfig(notifications = NotificationsConfig(enabled = true)))

    private val devices = LiveDevices(
        scope = scope,
        backends = mapOf(BackendMode.Simulator to sim, BackendMode.Bluetooth to bluetooth),
        initial = BackendMode.Simulator,
        newSession = { b ->
            featureSession(G2Driver(b.central(), b.pairing, diagnostics, config), ProviderSet.Empty, SettingsFeatureConfig(settings))
        },
        log = diagnostics::append,
    )

    @AfterTest
    fun tearDown() {
        runBlocking { withTimeout(5.seconds) { devices.stop() } }
        scope.cancel()
    }

    private suspend fun awaitReady() = withTimeout(READY_TIMEOUT) {
        devices.glasses.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } }
    }

    @Test
    fun prePairedSimConnectsAndTakesANotification() = runBlocking<Unit> {
        awaitReady()
        assertEquals(sim.ring.addr, devices.pairing.value?.ring)
        assertTrue(devices.ring.value != null, "a paired ring is listed")

        // The feature's allow list (with the app's own id) must be on the glasses first, as on hardware.
        withTimeout(10.seconds) {
            sim.glasses.view.first { v -> v.files.values.any { "\"id\":\"net.prototux.nothingeven\"" in it.text() } }
        }
        assertEquals(PortResult.Ok, devices.sendTestNotification())
        withTimeout(10.seconds) { sim.glasses.view.first { v -> v.notifications.shown.any { "Test notification" in it } } }
    }

    @Test
    fun aMissingAdapterIsReportedAndTheSimComesBack() = runBlocking<Unit> {
        awaitReady()
        val failed = devices.setMode(BackendMode.Bluetooth)
        assertEquals(Outcome.Failed("Bluetooth unavailable: no adapter"), failed)
        assertEquals("Bluetooth unavailable: no adapter", devices.backendError.value)
        withTimeout(5.seconds) { devices.pairing.first { it == null } } // real and sim pairings are separate
        assertEquals(PortResult.NotConnected, devices.sendTestNotification())

        assertEquals(Outcome.Ok(), devices.setMode(BackendMode.Simulator))
        assertEquals(null, devices.backendError.value)
        awaitReady()
    }

    @Test
    fun forgettingTheGlassesKeepsTheRingAndStopsTheLink() = runBlocking<Unit> {
        awaitReady()
        devices.forgetGlasses()
        val p = withTimeout(5.seconds) { devices.pairing.first { it?.lenses?.isEmpty() == true } }
        assertEquals(sim.ring.addr, p?.ring)
        withTimeout(5.seconds) { devices.glasses.first { it.links.isEmpty() } }
    }

    @Test
    fun theFeaturesSetTheMenuAndClearTheDashboardOnConnect() = runBlocking<Unit> {
        awaitReady()
        // Menu feature: the default entries, Silent mode included (SID 266), padded to the firmware's 5..10.
        val menu = withTimeout(10.seconds) { sim.glasses.view.first { it.menu.appIds.isNotEmpty() } }.menu
        assertTrue(266 in menu.appIds, "silent mode is in the menu: ${menu.appIds}")
        assertTrue(menu.appIds.size in 5..10)
        assertTrue(menu.problems.isEmpty(), "the sim's menu rules: ${menu.problems}")
        // Dashboard feature: clear-all on connect (no providers here, so no widget follows).
        withTimeout(10.seconds) { sim.glasses.view.first { it.dashboard.clears > 0 } }
        assertEquals(PortResult.Ok, devices.refreshDashboard())
    }

    private companion object {
        /** SimDemo connects in a few seconds; the margin is for a loaded CI machine. */
        val READY_TIMEOUT = 30.seconds
    }
}
