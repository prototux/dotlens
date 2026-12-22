package net.prototux.dotlens.desktop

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
import net.prototux.dotlens.core.data.FilePairingStore
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.data.config.FileConfigStore
import net.prototux.dotlens.core.data.config.PrivateLinkStore
import net.prototux.dotlens.core.data.db.JvmDatabase
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.device.RingDriver
import net.prototux.dotlens.core.features.firmware.FlashActivity
import net.prototux.dotlens.core.features.firmware.LinkQualityMonitor
import net.prototux.dotlens.core.features.plugins.PluginRegistry
import net.prototux.dotlens.core.link.metrics.LinkMetricRecorder
import net.prototux.dotlens.core.net.NetPolicy
import net.prototux.dotlens.core.net.OkHttpFactory
import net.prototux.dotlens.core.net.systemReverseLookup
import net.prototux.dotlens.core.providers.builtinProviders
import net.prototux.dotlens.core.providers.firmware.FirmwareDownloadGate
import net.prototux.dotlens.core.providers.firmware.JdkFirmwareHashes
import net.prototux.dotlens.core.providers.firmware.JdkHmac
import net.prototux.dotlens.core.providers.nav.ImageIoTileDecoder
import net.prototux.dotlens.core.sim.firmware.SimFirmwareRig
import net.prototux.dotlens.desktop.shell.AppInfo
import net.prototux.dotlens.desktop.shell.ParentWindow
import net.prototux.dotlens.device.g1.G1Driver
import net.prototux.dotlens.device.g1.G1DriverConfig
import net.prototux.dotlens.device.g2.G2Driver
import net.prototux.dotlens.device.g2.G2DriverConfig
import net.prototux.dotlens.device.g2.ring.R1Driver
import net.prototux.dotlens.device.g2.ring.R1DriverConfig
import net.prototux.dotlens.device.g2.ring.RingHealthStore
import net.prototux.dotlens.platform.desktop.AppDirs
import net.prototux.dotlens.platform.desktop.audio.JavaSoundMic
import net.prototux.dotlens.platform.desktop.audio.JavaSoundOut
import net.prototux.dotlens.platform.desktop.audio.Lc3Jni
import net.prototux.dotlens.platform.desktop.firmware.DesktopFirmware
import net.prototux.dotlens.platform.desktop.metrics.LinkMetricsFile
import net.prototux.dotlens.platform.desktop.notes.DirectoryNoteFolder
import net.prototux.dotlens.platform.desktop.power.SleepGuard
import net.prototux.dotlens.platform.desktop.ring.RestartingRing
import net.prototux.dotlens.platform.desktop.secret.desktopSecrets
import net.prototux.dotlens.platform.desktop.ui.files.FileFilter
import net.prototux.dotlens.platform.desktop.ui.files.FilePicker
import net.prototux.dotlens.platform.desktop.ui.files.FilePickerException
import net.prototux.dotlens.platform.desktop.ui.files.desktopFilePicker
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.graph.Assistant
import net.prototux.dotlens.ui.graph.BackendMode
import net.prototux.dotlens.ui.graph.EndpointTester
import net.prototux.dotlens.ui.graph.FirmwareBackend
import net.prototux.dotlens.ui.graph.FolderPick
import net.prototux.dotlens.ui.graph.Loaded
import net.prototux.dotlens.ui.graph.NativeApps
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.ProviderConfig
import net.prototux.dotlens.ui.graph.SimulatorControls
import net.prototux.dotlens.ui.graph.live.AssistantGraph
import net.prototux.dotlens.ui.graph.live.Backend
import net.prototux.dotlens.ui.graph.live.ConfigSettingsStore
import net.prototux.dotlens.ui.graph.live.FirmwareGraph
import net.prototux.dotlens.ui.graph.live.ImportedSecrets
import net.prototux.dotlens.ui.graph.live.LiveAppSecrets
import net.prototux.dotlens.ui.graph.live.LiveBrief
import net.prototux.dotlens.ui.graph.live.LiveDevices
import net.prototux.dotlens.ui.graph.live.LiveNativeApps
import net.prototux.dotlens.ui.graph.live.LiveNotes
import net.prototux.dotlens.ui.graph.live.LiveSessions
import net.prototux.dotlens.ui.graph.live.LiveTeleprompt
import net.prototux.dotlens.ui.graph.live.LogDiagnostics
import net.prototux.dotlens.ui.graph.live.NativeAppsGraph
import net.prototux.dotlens.ui.graph.live.NativePlatform
import net.prototux.dotlens.ui.graph.live.NetEndpointTester
import net.prototux.dotlens.ui.graph.live.ProviderBuilder
import net.prototux.dotlens.ui.graph.live.RehearsalRig
import net.prototux.dotlens.ui.graph.live.SettingsFeatureConfig
import net.prototux.dotlens.ui.graph.live.SettingsProviders
import net.prototux.dotlens.ui.graph.live.debugSecretValues
import net.prototux.dotlens.ui.graph.live.featureSession
import net.prototux.dotlens.ui.graph.live.livePlugins
import net.prototux.dotlens.ui.graph.live.netSettings
import net.prototux.dotlens.ui.model.NotesBackendId
import net.prototux.dotlens.ui.model.QuickListBackendId
import net.prototux.dotlens.ui.plugins.PluginsBackend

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
    /** The window the file choosers are modal to, set by the window once it exists. */
    val parentWindow: ParentWindow,
    override val debugBundle: DebugBundle,
    override val firmware: FirmwareBackend,
    override val plugins: PluginsBackend,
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
        private val FIRMWARE_FILES = FileFilter("Firmware package", listOf("zip", "bin"))

        /** A fresh simulated G2 and R1 for one firmware rehearsal (simulator radio only). */
        private fun SimFirmwareRig.asRehearsal() = RehearsalRig(g2, r1, ringDfu, connect = { connect() }, close = ::close)

        fun create(options: DesktopOptions): DesktopGraph {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val diagnostics = LogDiagnostics(echo = { line: String -> println(line) }.takeIf { options.verbose })
            // D59: the codename's config, data and state directories move to dotlens once, before anything opens them.
            AppDirs().migrateFromCodename(diagnostics::append)
            // A small file read before the window opens; a broken file is reported and kept aside (D25).
            val file = runBlocking(Dispatchers.IO) { FileConfigStore.open(configFile()) }
            file.loadProblem?.let { diagnostics.append("config: ${configFile()} not used: $it") }
            val db = JvmDatabase.open(dataDir().resolve(JvmDatabase.FILE_NAME))
            val parentWindow = ParentWindow()
            // The xdg-desktop-portal chooser when the session has one (a short D-Bus check), else AWT's.
            val picker = desktopFilePicker(parentWindow::frame, diagnostics::append)
            val secrets = desktopSecrets(dataDir(), ::consolePassphrase, diagnostics::append)
            // D55: the private calendar and feed links live in the secret store (moved there from an older file).
            val store = runBlocking(Dispatchers.IO) { PrivateLinkStore.open(file, secrets.store, diagnostics::append) }
            val registry = builtinProviders(secrets = secrets.store)
            // D53: an import that repoints a provider deletes its stored secrets.
            val dropRepointed: suspend (AppConfig, AppConfig) -> String = { before, after ->
                ImportedSecrets.drop(secrets.store, registry, before, after).text()
            }
            val settings = ConfigSettingsStore(store, scope, DesktopConfigTransfer(picker, store, db, dropRepointed, dataDir().resolve("backups")))
            // D35: the firmware gate opens Even's firmware hosts for one confirmed check or download only.
            val firmwareGate = FirmwareDownloadGate()
            val http = OkHttpFactory(NetPolicy({ settings.config.value.netSettings().copy(scopedGrant = firmwareGate.grant.value) }, ::systemReverseLookup))
            val dashboardBuilder = ProviderBuilder(registry, secrets.store, http, diagnostics::append)
            val providers = SettingsProviders(settings.config, dashboardBuilder, diagnostics::append)
            val featureConfig = SettingsFeatureConfig(settings.config)
            val sim = SimulatorBackend(scope, prePaired = options.mode == BackendMode.Simulator)
            val backends = listOf(BluetoothBackend(FilePairingStore(dataDir().resolve("pairing.json"), diagnostics::append)), sim)
            // Link metrics kept capped under the data dir (JSONL, LinkMetricJson); exported in the debug bundle.
            val metrics = LinkMetricRecorder()
            val metricsFile = LinkMetricsFile(dataDir().resolve("metrics"), log = diagnostics::append)
            scope.launch(Dispatchers.IO) { metrics.drainTo(metricsFile::append) }
            val lc3 = Lc3Jni.decoders()
            if (lc3 == null) diagnostics.append("audio: no LC3 decoder in this build; the glasses' microphone is off")
            val linkQuality = LinkQualityMonitor()
            // D47: the sessions' other features pause while a firmware update (or its simulator run) writes firmware.
            val flashing = FlashActivity()
            // P8: built once, so the glasses menu, the sessions and the Plugins screen share the same plugins.
            val plugins = PluginRegistry.builtIn()
            val g2Metrics = metrics.sink("g2")
            val config = G2DriverConfig(
                utcOffset = ::systemOffset,
                log = diagnostics::append,
                metrics = { m -> g2Metrics(m); linkQuality.record(m) },
                lc3 = lc3,
                frameTrace = diagnostics.frameTrace,
            )
            val g1Metrics = metrics.sink("g1")
            val g1Config = G1DriverConfig(
                utcOffset = ::systemOffset,
                log = diagnostics::append,
                metrics = { m -> g1Metrics(m); linkQuality.record(m) },
                lc3 = lc3,
            )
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
                    // By the paired model; a new pairing starts a new session.
                    val driver = when (b.pairing.state.value?.model) {
                        GlassesModel.G1 -> G1Driver(b.central(), b.pairing, diagnostics, g1Config)
                        GlassesModel.G2, null -> G2Driver(b.central(), b.pairing, diagnostics, config)
                    }
                    featureSession(
                        driver, providers, featureConfig, log = diagnostics::append, ring = ringDriver(b, diagnostics::append), evenAi = ai.deps,
                        apps = native, paused = flashing.active, plugins = plugins, utcOffset = ::systemOffset,
                    )
                },
                log = diagnostics::append,
                memory = settings,
            )
            devicesRef = devices
            scope.launch { ai.providerConfig.refresh() }
            // D44: the schema-3 migration's secret copies; a locked store leaves them pending for the next start.
            scope.launch { native.completeMigration() }
            // Decision I22: disconnect before suspend, reconnect after resume; never block sleep.
            scope.launch(Dispatchers.IO) {
                SleepGuard.logind(diagnostics::append).run(beforeSleep = { devices.stop() }, afterResume = { devices.start() })
            }
            val controls = SimControls(sim) { devices.mode.value }
            val notes = LiveNotes(
                backend = native::notesBackend,
                queue = native.unsynced,
                buildProblem = native.notesProblem,
                backends = NotesBackendId.entries.toSet(),
                scope = scope,
                folderPicker = { pickNotesFolder(picker) },
                sessions = devices.session,
            )
            // No connectivity signal on the desktop: the queue retries on its back-off and on "Send again".
            scope.launch { native.unsynced.run() }
            // No Android task apps on the desktop; CalDAV and this device's list are (D30).
            val quickList = native.quickListScreen(setOf(QuickListBackendId.Local, QuickListBackendId.CalDav))
            val sessions = LiveSessions(devices.session, scope)
            val firmwareFiles = DesktopFirmware(dataDir(), diagnostics::append)
            val firmware = FirmwareGraph(
                packages = firmwareFiles.packages,
                inspector = firmwareFiles.inspector,
                http = http,
                gate = firmwareGate,
                secrets = secrets.store,
                hashes = JdkFirmwareHashes,
                hmac = JdkHmac,
                platform = "linux",
                appVersion = AppInfo.version,
                config = settings.config,
                session = devices.session,
                sessions = sessions,
                linkQuality = linkQuality,
                flashing = flashing,
                pickAndStore = { picker.openFiles("Firmware package", FIRMWARE_FILES).firstOrNull()?.let { firmwareFiles.packages.addFile(it) } },
                rig = { m -> SimFirmwareRig(scope, metrics = m, log = diagnostics::append).asRehearsal() },
                ringUpdates = firmwareFiles.ringDfu != null,
                scope = scope,
                log = diagnostics::append,
            )
            val apps = LiveNativeApps(
                LiveAppSecrets(secrets.store),
                LiveTeleprompt(db.scripts, devices.session, scope),
                sessions,
                notes,
                conversate = native.conversateScreen(quickList::add, ai.providerConfig.storedSecrets, scope),
                navigate = native.navigateScreen(devices.session, scope),
                quickList = quickList,
                terminal = native.terminalScreen(),
                brief = LiveBrief(devices.session, scope),
                scope = scope,
            )
            val debugBundle = DebugBundle(
                picker = picker,
                snapshot = { debugSnapshot(devices, diagnostics).copy(secrets = debugSecretValues(secrets.store, settings.config.value, registry)) },
                linkMetrics = { out -> metricsFile.exportTo(out) },
            )
            return DesktopGraph(
                scope, devices, diagnostics, settings, NetEndpointTester(http), controls, ai.assistant, ai.providerConfig, apps,
                parentWindow, debugBundle, firmware.backend, livePlugins(plugins, devices.session, scope),
                backends + dashboardBuilder + ai + native + db + picker,
            )
        }

        /**
         * The R1 driver on [backend]'s radio; it reads `backend.pairing` for the ring address, like [G2Driver] for
         * the lenses, and battery and DIS through `GattLink.read`. Restarted after a crash ([RestartingRing]);
         * health is kept in memory by the UI only ([RingHealthStore.NONE]).
         */
        private fun ringDriver(backend: Backend, log: (String) -> Unit): RingDriver =
            RestartingRing(R1Driver(backend.central(), backend.pairing, RingHealthStore.NONE, R1DriverConfig(log = log)), log)

        private fun debugSnapshot(devices: LiveDevices, diagnostics: LogDiagnostics) = DebugSnapshot(
            appVersion = AppInfo.version,
            mode = devices.mode.value,
            glasses = devices.glasses.value,
            capabilities = devices.capabilities.value,
            ring = devices.ring.value,
            log = diagnostics.log.value,
            metricCounts = diagnostics.metrics.value,
            unknownFrames = diagnostics.unknownFrames.value,
            frameTrace = diagnostics.frameTrace.jsonl(),
        )

        /** The Notes screen's "pick a folder": a directory path is what `DirectoryNoteFolder` opens. */
        private suspend fun pickNotesFolder(picker: FilePicker): Loaded<FolderPick> = try {
            picker.pickFolder("Notes folder")?.let { Loaded.Ok(FolderPick(it.toString(), it.fileName?.toString() ?: it.toString())) }
                ?: Loaded.Failed(Outcome.Failed("No folder picked"))
        } catch (e: FilePickerException) {
            Loaded.Failed(Outcome.Failed("No folder chooser: ${e.message}"))
        }

        /** The secrets file's passphrase when started from a terminal; without one the file stays locked (D9). */
        private fun consolePassphrase(): CharArray? = System.console()?.readPassword("Passphrase for the DotLens secrets file: ")

        private fun systemOffset(at: Instant): Duration =
            ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds
    }
}
