package net.prototux.nothingeven.desktop

import java.nio.file.Path
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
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
import net.prototux.nothingeven.core.data.config.FileConfigStore
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.link.metrics.LinkMetricRecorder
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.nav.ImageIoTileDecoder
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import net.prototux.nothingeven.platform.desktop.audio.JavaSoundMic
import net.prototux.nothingeven.platform.desktop.audio.JavaSoundOut
import net.prototux.nothingeven.platform.desktop.audio.Lc3Jni
import net.prototux.nothingeven.platform.desktop.metrics.LinkMetricsFile
import net.prototux.nothingeven.platform.desktop.notes.DirectoryNoteFolder
import net.prototux.nothingeven.platform.desktop.power.SleepGuard
import net.prototux.nothingeven.platform.desktop.ring.RestartingRing
import net.prototux.nothingeven.platform.desktop.secret.desktopSecrets
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Assistant
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.EndpointTester
import net.prototux.nothingeven.ui.graph.NativeApps
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.graph.SimulatorControls
import net.prototux.nothingeven.ui.graph.live.AssistantGraph
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.ConfigSettingsStore
import net.prototux.nothingeven.ui.graph.live.LiveAppSecrets
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LiveNativeApps
import net.prototux.nothingeven.ui.graph.live.LiveTeleprompt
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import net.prototux.nothingeven.ui.graph.live.NativeAppsGraph
import net.prototux.nothingeven.ui.graph.live.NativePlatform
import net.prototux.nothingeven.ui.graph.live.NetEndpointTester
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.SettingsProviders
import net.prototux.nothingeven.ui.graph.live.SharedClients
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.ui.graph.live.netSettings

/**
 * The desktop's hand-wired graph (PLAN §2: constructor injection, no DI framework): the G2 driver and the
 * features on BlueZ or the simulator, the pairing and the database under [dataDir], settings in config.toml
 * (D25), secrets in the Secret Service or the passphrase file (D9).
 */
internal class DesktopGraph private constructor(
    private val scope: CoroutineScope,
    override val devices: LiveDevices,
    override val diagnostics: LogDiagnostics,
    override val settings: ConfigSettingsStore,
    override val endpoints: EndpointTester,
    override val simulator: SimulatorControls,
    override val assistant: Assistant,
    override val providers: ProviderConfig,
    override val apps: NativeApps,
    private val closeables: List<AutoCloseable>,
) : AppGraph, AutoCloseable {
    /** The desktop has no app list to offer; apps are added by id on the Notifications screen. */
    override val installedApps: StateFlow<List<NotificationApp>> = MutableStateFlow(emptyList())

    /** Disconnects cleanly (bounded), then stops every coroutine and closes the radios, HTTP clients and database. */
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
            // A small file read before the window opens; a broken file is reported and kept aside (D25).
            val store = runBlocking(Dispatchers.IO) { FileConfigStore.open(configFile()) }
            store.loadProblem?.let { diagnostics.append("config: ${configFile()} not used: $it") }
            val settings = ConfigSettingsStore(store, scope)
            val secrets = desktopSecrets(dataDir(), ::consolePassphrase, diagnostics::append)
            val db = JvmDatabase.open(dataDir().resolve(JvmDatabase.FILE_NAME))
            val http = OkHttpFactory(NetPolicy({ settings.config.value.netSettings() }, ::systemReverseLookup))
            val registry = builtinProviders(secrets = secrets.store)
            val providerClients = SharedClients(http)
            val providers = SettingsProviders(settings.config, registry, providerClients, diagnostics::append)
            val featureConfig = SettingsFeatureConfig(settings.config)
            val sim = SimulatorBackend(scope, prePaired = options.mode == BackendMode.Simulator)
            val backends = listOf(BluetoothBackend(FilePairingStore(dataDir().resolve("pairing.json"), diagnostics::append)), sim)
            // Link metrics kept capped under the data dir (JSONL, LinkMetricJson); the export action is not in the UI yet.
            val metrics = LinkMetricRecorder()
            val metricsFile = LinkMetricsFile(dataDir().resolve("metrics"), log = diagnostics::append)
            scope.launch(Dispatchers.IO) { metrics.drainTo(metricsFile::append) }
            val lc3 = Lc3Jni.decoders()
            if (lc3 == null) diagnostics.append("audio: no LC3 decoder in this build; the glasses' microphone is off")
            val config = G2DriverConfig(utcOffset = ::systemOffset, log = diagnostics::append, metrics = metrics.sink("g2"), lc3 = lc3)
            var devicesRef: LiveDevices? = null
            val mic = JavaSoundMic()
            val ai = AssistantGraph(
                config = settings.config,
                registry = registry,
                secrets = secrets.store,
                http = http,
                history = db.history,
                scope = scope,
                audioIn = mic,
                audioOut = JavaSoundOut(),
                utcOffset = ::systemOffset,
                currentFeature = { devicesRef?.session?.value?.evenAi },
                log = diagnostics::append,
            )
            // No gpsd on the desktop yet (sockets live in :core:net only): Navigate uses a fixed or simulated position.
            val native = NativeAppsGraph(
                config = settings.config,
                registry = registry,
                secrets = secrets.store,
                http = http,
                db = db,
                platform = NativePlatform(audioIn = mic, tileDecoder = ImageIoTileDecoder, noteFolder = { DirectoryNoteFolder(Path.of(it)) }),
                saveConfig = { transform -> settings.updateConfig(transform) },
                utcOffset = ::systemOffset,
                log = diagnostics::append,
            )
            val devices = LiveDevices(
                scope = scope,
                backends = backends.associateBy(Backend::mode),
                initial = options.mode,
                newSession = { b ->
                    val driver = G2Driver(b.central(), b.pairing, diagnostics, config)
                    featureSession(
                        driver, providers, featureConfig, log = diagnostics::append, ring = ringDriver(b, diagnostics::append), evenAi = ai.deps,
                        apps = native,
                    )
                },
                log = diagnostics::append,
                memory = settings,
            )
            devicesRef = devices
            scope.launch { ai.providerConfig.refresh() }
            // Decision I22: disconnect before suspend, reconnect after resume; never block sleep.
            scope.launch(Dispatchers.IO) {
                SleepGuard.logind(diagnostics::append).run(beforeSleep = { devices.stop() }, afterResume = { devices.start() })
            }
            val controls = SimControls(sim) { devices.mode.value }
            val apps = LiveNativeApps(LiveAppSecrets(secrets.store), LiveTeleprompt(db.scripts, devices.session, scope), scope)
            return DesktopGraph(
                scope, devices, diagnostics, settings, NetEndpointTester(http), controls, ai.assistant, ai.providerConfig, apps,
                backends + providerClients + ai + native + db,
            )
        }

        /**
         * The R1 driver on [backend]'s radio; it reads `backend.pairing` for the ring address, like [G2Driver] for
         * the lenses, and battery and DIS through `GattLink.read`. Restarted after a crash ([RestartingRing]);
         * health is kept in memory by the UI only ([RingHealthStore.NONE]).
         */
        private fun ringDriver(backend: Backend, log: (String) -> Unit): RingDriver =
            RestartingRing(R1Driver(backend.central(), backend.pairing, RingHealthStore.NONE, R1DriverConfig(log = log)), log)

        /** The secrets file's passphrase when started from a terminal; without one the file stays locked (D9). */
        private fun consolePassphrase(): CharArray? = System.console()?.readPassword("Passphrase for the NothingEven secrets file: ")

        private fun systemOffset(at: Instant): Duration =
            ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds
    }
}
