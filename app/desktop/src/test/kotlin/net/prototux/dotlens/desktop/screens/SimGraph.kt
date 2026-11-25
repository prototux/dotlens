package net.prototux.nothingeven.desktop.screens

import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.FileConfigStore
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.desktop.SimControls
import net.prototux.nothingeven.desktop.SimulatorBackend
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Assistant
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.EndpointTester
import net.prototux.nothingeven.ui.graph.NativeApps
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.graph.SimulatorControls
import net.prototux.nothingeven.ui.graph.live.AssistantGraph
import net.prototux.nothingeven.ui.graph.live.ConfigSettingsStore
import net.prototux.nothingeven.ui.graph.live.LiveAppSecrets
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LiveNativeApps
import net.prototux.nothingeven.ui.graph.live.LiveNotes
import net.prototux.nothingeven.ui.graph.live.LiveSessions
import net.prototux.nothingeven.ui.graph.live.LiveTeleprompt
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import net.prototux.nothingeven.ui.graph.live.NativeAppsGraph
import net.prototux.nothingeven.ui.graph.live.NativePlatform
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.SettingsProviders
import net.prototux.nothingeven.ui.graph.live.SharedClients
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.ui.graph.live.livePlugins
import net.prototux.nothingeven.ui.plugins.PluginsBackend
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.ui.graph.live.netSettings
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.QuickListBackendId

import net.prototux.nothingeven.core.data.firmware.FileFirmwarePackages
import net.prototux.nothingeven.core.features.firmware.FlashActivity
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.JdkFirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.JdkHmac
import net.prototux.nothingeven.core.sim.firmware.SimFirmwareRig
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage
import net.prototux.nothingeven.ui.graph.FirmwareBackend
import net.prototux.nothingeven.ui.graph.live.FirmwareGraph
import net.prototux.nothingeven.ui.graph.live.RehearsalRig
/**
 * The desktop graph on the pre-paired simulator, with config.toml under [dir], an in-memory database and secrets
 * kept in memory (never the user's keyring or files), for rendering the screens offscreen.
 */
internal class SimGraph private constructor(
    private val scope: CoroutineScope,
    override val devices: LiveDevices,
    override val diagnostics: LogDiagnostics,
    override val settings: ConfigSettingsStore,
    override val assistant: Assistant,
    override val providers: ProviderConfig,
    override val apps: NativeApps,
    override val simulator: SimulatorControls,
    override val firmware: FirmwareBackend,
    override val plugins: PluginsBackend,
    private val closeables: List<AutoCloseable>,
) : AppGraph, AutoCloseable {
    override val endpoints = EndpointTester { Outcome.Unsupported("not in screenshots") }
    override val installedApps: StateFlow<List<NotificationApp>> = MutableStateFlow(emptyList())

    override fun close() {
        runBlocking { withTimeoutOrNull(STOP_TIMEOUT) { devices.stop() } }
        scope.cancel()
        closeables.forEach { runCatching { it.close() } }
    }

    companion object {
        private val STOP_TIMEOUT = 3.seconds

        fun create(dir: Path): SimGraph {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val diagnostics = LogDiagnostics()
            val store = runBlocking { FileConfigStore.open(dir.resolve("config.toml")) }
            val settings = ConfigSettingsStore(store, scope)
            val secrets = MemorySecrets()
            val http = OkHttpFactory(NetPolicy({ settings.config.value.netSettings() }, ::systemReverseLookup))
            val registry = builtinProviders(secrets = secrets)
            val clients = SharedClients(http)
            val providers = SettingsProviders(settings.config, registry, clients, diagnostics::append)
            val db = JvmDatabase.open(null)
            val sim = SimulatorBackend(scope, prePaired = true)
            val driverConfig = G2DriverConfig(utcOffset = { Duration.ZERO }, log = diagnostics::append)
            var devicesRef: LiveDevices? = null
            val plugins = PluginRegistry.builtIn()
            val ai = AssistantGraph(
                config = settings.config, registry = registry, secrets = secrets, http = http, history = db.history,
                scope = scope, audioIn = null, audioOut = null, utcOffset = { Duration.ZERO },
                currentFeature = { devicesRef?.session?.value?.evenAi }, log = diagnostics::append,
            )
            val native = NativeAppsGraph(
                config = settings.config, registry = registry, secrets = secrets, http = http, db = db,
                platform = NativePlatform(), saveConfig = { settings.updateConfig(it) }, utcOffset = { Duration.ZERO },
                log = diagnostics::append,
            )
            val devices = LiveDevices(
                scope = scope,
                backends = mapOf(BackendMode.Simulator to sim),
                initial = BackendMode.Simulator,
                newSession = { b ->
                    featureSession(
                        G2Driver(b.central(), b.pairing, diagnostics, driverConfig), providers, SettingsFeatureConfig(settings.config),
                        log = diagnostics::append, evenAi = ai.deps, apps = native, plugins = plugins,
                    )
                },
                log = diagnostics::append,
                memory = settings,
            )
            devicesRef = devices
            val quickList = native.quickListScreen(setOf(QuickListBackendId.Local, QuickListBackendId.CalDav))
            val sessions = LiveSessions(devices.session, scope)
            val apps = LiveNativeApps(
                LiveAppSecrets(secrets),
                LiveTeleprompt(db.scripts, devices.session, scope),
                sessions,
                LiveNotes(native::notesBackend, native.unsynced, native.notesProblem, NotesBackendId.entries.toSet(), scope),
                conversate = native.conversateScreen(quickList::add, ai.providerConfig.storedSecrets, scope),
                navigate = native.navigateScreen(devices.session, scope),
                quickList = quickList,
                terminal = native.terminalScreen(),
                scope = scope,
            )
            // One simulator image imported, so the firmware screen shows a package, its checks and the rehearsal.
            val packages = FileFirmwarePackages(dir.resolve("firmware"))
            runBlocking { packages.add("g2-2.4.2.10.bin", SimOtaImage.build("G2", "2.4.2.10", ByteArray(4096) { 1 })) }
            val firmware = FirmwareGraph(
                packages = packages, inspector = EvenPackageInspector(), http = http, gate = FirmwareDownloadGate(), secrets = secrets,
                hashes = JdkFirmwareHashes, hmac = JdkHmac, platform = "linux", appVersion = "screenshots", config = settings.config,
                session = devices.session, sessions = sessions, linkQuality = LinkQualityMonitor(), flashing = FlashActivity(), pickAndStore = null,
                rig = { m -> SimFirmwareRig(scope, metrics = m).let { RehearsalRig(it.g2, it.r1, it.ringDfu, { it.connect() }, it::close) } },
                ringUpdates = false, scope = scope, log = diagnostics::append,
            )
            return SimGraph(
                scope, devices, diagnostics, settings, ai.assistant, ai.providerConfig, apps,
                SimControls(sim) { devices.mode.value }, firmware.backend, livePlugins(plugins, devices.session, scope),
                listOf(sim, clients, ai, native, db),
            )
        }
    }
}

private class MemorySecrets : SecretStore {
    private val values = mutableMapOf<String, String>()
    override suspend fun get(key: String): String? = values[key]
    override suspend fun put(key: String, value: String) {
        values[key] = value
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}
