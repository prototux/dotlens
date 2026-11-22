package net.prototux.nothingeven.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.FilePairingStore
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.platform.desktop.power.SleepGuard
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.EndpointTester
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import net.prototux.nothingeven.ui.graph.live.MemorySettingsStore
import net.prototux.nothingeven.ui.graph.live.NetEndpointTester
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.SettingsProviders
import net.prototux.nothingeven.ui.graph.live.SharedClients
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.ui.graph.live.netSettings
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The desktop's hand-wired graph (PLAN §2: constructor injection, no DI framework): the G2 driver and the P2
 * features on BlueZ or the simulator, the pairing saved under [dataDir], settings in memory (decision I24).
 */
internal class DesktopGraph private constructor(
    private val scope: CoroutineScope,
    override val devices: LiveDevices,
    override val diagnostics: LogDiagnostics,
    override val settings: MemorySettingsStore,
    override val endpoints: EndpointTester,
    private val closeables: List<AutoCloseable>,
) : AppGraph, AutoCloseable {
    /** The desktop has no app list to offer; apps are added by id on the Notifications screen. */
    override val installedApps: StateFlow<List<NotificationApp>> = MutableStateFlow(emptyList())

    /** Disconnects cleanly (bounded), then stops every coroutine and closes the radios and HTTP clients. */
    override fun close() {
        runBlocking { withTimeoutOrNull(CLOSE_TIMEOUT) { devices.stop() } }
        scope.cancel()
        closeables.forEach { runCatching { it.close() } }
    }

    companion object {
        private val CLOSE_TIMEOUT = 3.seconds

        fun create(options: DesktopOptions): DesktopGraph {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val diagnostics = LogDiagnostics(echo = { line: String -> println(line) }.takeIf { options.verbose })
            val settings = MemorySettingsStore()
            val http = OkHttpFactory(NetPolicy({ settings.settings.value.netSettings() }, ::systemReverseLookup))
            val providerClients = SharedClients(http)
            val providers = SettingsProviders(settings.settings, builtinProviders(), providerClients, diagnostics::append)
            val featureConfig = SettingsFeatureConfig(settings.settings)
            val backends = listOf(
                BluetoothBackend(FilePairingStore(dataDir().resolve("pairing.json"), diagnostics::append)),
                SimulatorBackend(scope, prePaired = options.mode == BackendMode.Simulator),
            )
            val config = G2DriverConfig(utcOffset = ::systemOffset, log = diagnostics::append)
            val devices = LiveDevices(
                scope = scope,
                backends = backends.associateBy(Backend::mode),
                initial = options.mode,
                newSession = { b ->
                    featureSession(G2Driver(b.central(), b.pairing, diagnostics, config), providers, featureConfig, log = diagnostics::append)
                },
                log = diagnostics::append,
            )
            // Decision I22: disconnect before suspend, reconnect after resume; never block sleep.
            scope.launch(Dispatchers.IO) {
                SleepGuard.logind(diagnostics::append).run(beforeSleep = { devices.stop() }, afterResume = { devices.start() })
            }
            return DesktopGraph(scope, devices, diagnostics, settings, NetEndpointTester(http), backends + providerClients)
        }

        private fun systemOffset(at: Instant): Duration =
            ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds
    }
}
