package net.prototux.nothingeven

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.IOException
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.prototux.nothingeven.core.data.FilePairingStore
import net.prototux.nothingeven.core.data.config.FileConfigStore
import net.prototux.nothingeven.core.data.config.PrivateLinkStore
import net.prototux.nothingeven.core.data.db.AndroidDatabase
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.link.metrics.LinkMetricRecorder
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.nav.BitmapTileDecoder
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import net.prototux.nothingeven.core.data.firmware.FileFirmwarePackages
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.JdkFirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.JdkHmac
import net.prototux.nothingeven.core.sim.firmware.SimFirmwareRig
import net.prototux.nothingeven.ui.graph.FirmwareBackend
import net.prototux.nothingeven.ui.graph.live.FirmwareGraph
import net.prototux.nothingeven.ui.graph.live.RehearsalRig
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import net.prototux.nothingeven.platform.android.audio.AndroidAudioOut
import net.prototux.nothingeven.platform.android.audio.AndroidMic
import net.prototux.nothingeven.platform.android.audio.ForegroundMic
import net.prototux.nothingeven.platform.android.audio.Lc3Jni
import net.prototux.nothingeven.platform.android.calendar.CalendarContractSource
import net.prototux.nothingeven.platform.android.companion.AndroidCompanion
import net.prototux.nothingeven.ui.graph.BackgroundAccess
import net.prototux.nothingeven.ui.graph.live.LiveBackgroundAccess
import net.prototux.nothingeven.platform.android.link.LinkedWakePolicy
import net.prototux.nothingeven.platform.android.link.ForegroundType
import net.prototux.nothingeven.platform.android.link.WakePolicy
import net.prototux.nothingeven.platform.android.metrics.DownloadsExport
import net.prototux.nothingeven.platform.android.metrics.LinkMetricsFile
import net.prototux.nothingeven.platform.android.nav.AndroidPositions
import net.prototux.nothingeven.platform.android.nav.ForegroundPositions
import net.prototux.nothingeven.platform.android.nav.CoMapsNavigation
import net.prototux.nothingeven.platform.android.nav.OsmAndNavigation
import net.prototux.nothingeven.platform.android.notify.PhoneNotificationFeed
import net.prototux.nothingeven.platform.android.saf.SafNoteFolder
import net.prototux.nothingeven.platform.android.secret.androidSecretStore
import net.prototux.nothingeven.platform.android.tasks.AndroidTaskProviders
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Assistant
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.NativeApps
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.ProviderConfig
import net.prototux.nothingeven.ui.graph.live.AssistantGraph
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.ConfigSettingsStore
import net.prototux.nothingeven.ui.graph.live.GlassesSession
import net.prototux.nothingeven.ui.graph.live.LiveAppSecrets
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LiveNativeApps
import net.prototux.nothingeven.ui.graph.live.LiveNotes
import net.prototux.nothingeven.ui.graph.live.LiveSessions
import net.prototux.nothingeven.ui.graph.DebugBundle
import net.prototux.nothingeven.ui.graph.PermissionGate
import net.prototux.nothingeven.ui.graph.QueuedPermissionGate
import net.prototux.nothingeven.core.features.firmware.FlashActivity
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.ui.graph.live.livePlugins
import net.prototux.nothingeven.ui.plugins.PluginsBackend
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.platform.android.net.onlineFlow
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
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.WidgetKind

/**
 * The phone's hand-wired graph (PLAN §2): the G2 driver and the P2 features on the phone's Bluetooth or the
 * simulator. The sessions run in [net.prototux.nothingeven.service.LinkService], not here, so the link keeps
 * its wake lock and outlives the Activity. Settings in config.toml (D25), the pairing in files, Even AI history
 * in the database (D7), secrets in the Keystore-backed store (D9).
 */
internal class AndroidGraph(context: Context) : AppGraph {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val diagnostics = LogDiagnostics(echo = { Log.i(TAG, it) })
    private val secrets = androidSecretStore(app)

    // A small file read at start; a broken file is reported and kept aside on the first save (D25). The private
    // calendar and feed links are kept in the secret store and moved there from an older file (D55).
    private val configStore = runBlocking(Dispatchers.IO) {
        PrivateLinkStore.open(FileConfigStore.open(app.filesDir.toPath().resolve("config.toml")), secrets, diagnostics::append)
    }
    override val settings = ConfigSettingsStore(configStore, scope)

    /** D35: opens Even's firmware hosts for one confirmed check or download only. */
    private val firmwareGate = FirmwareDownloadGate()
    private val http = OkHttpFactory(NetPolicy({ settings.config.value.netSettings().copy(scopedGrant = firmwareGate.grant.value) }, ::systemReverseLookup))
    private val phoneCalendar = CalendarContractSource(app)
    private val registry = builtinProviders(phoneCalendar, secrets)
    private val featureProviders = SettingsProviders(settings.config, registry, SharedClients(http), diagnostics::append)
    override val endpoints = NetEndpointTester(http)

    /** Fed by the system's notification listener; the Notifications feature filters it again. */
    val notificationFeed = PhoneNotificationFeed(app.packageName) { pkg -> settings.settings.value.notifications.forwards(pkg) }

    private val bluetooth = AndroidBluetoothBackend(app, FilePairingStore(app.filesDir.toPath().resolve("pairing.json"), diagnostics::append), diagnostics::append)

    private val backends: List<Backend> = listOf(bluetooth, AndroidSimulatorBackend(scope))

    /** D50: the companion dialogs; MainActivity sets its launcher while visible. */
    val companion = AndroidCompanion(app, diagnostics::append)

    /** Associations follow the phone's Bluetooth pairing only, never the simulator's. */
    override val background: BackgroundAccess = LiveBackgroundAccess(bluetooth.pairing.state, AndroidCompanionDevices(companion), scope, diagnostics::append)

    /** Every session's link metrics, kept capped in the app's files until the user exports them. */
    private val metrics = LinkMetricRecorder()
    private val metricsFile = LinkMetricsFile(app.filesDir.toPath().resolve("metrics"), log = diagnostics::append)

    /** The firmware checks' view of the live link (P7). */
    private val linkQuality = LinkQualityMonitor()

    /** D47: the sessions' other features pause while a firmware update (or its simulator run) writes firmware. */
    private val flashing = FlashActivity()

    /** P8: built once, so the glasses menu, the sessions and the Plugins screen share the same plugins. */
    private val pluginRegistry = PluginRegistry.builtIn()
    private val g2Metrics = metrics.sink("g2")
    private val driverConfig = G2DriverConfig(
        utcOffset = ::systemOffset,
        log = diagnostics::append,
        metrics = { m -> g2Metrics(m); linkQuality.record(m) },
        frameTrace = diagnostics.frameTrace,
        lc3 = Lc3Jni.decoders().also { if (it == null) diagnostics.append("audio: no LC3 decoder; the glasses' microphone is off") },
    )

    /** Wake lock only while a link is linked; the Bluetooth stack holds the pending reconnects (decision D26). */
    val wakePolicy: WakePolicy = LinkedWakePolicy(log = diagnostics::append)

    /** For the Even AI phone-mic capture: switches the link service's `microphone` foreground type. */
    val micForeground = ForegroundType()

    /** For Navigate on the phone's GPS: switches the link service's `location` foreground type. */
    val locationForeground = ForegroundType()

    private val database = AndroidDatabase.open(app)

    /** One phone microphone for Even AI and the P5 apps. */
    private val phoneMic = ForegroundMic(AndroidMic(app), micForeground)

    private val ai: AssistantGraph = AssistantGraph(
        config = settings.config,
        registry = registry,
        secrets = secrets,
        http = http,
        history = database.history,
        scope = scope,
        audioIn = phoneMic,
        audioOut = AndroidAudioOut(),
        utcOffset = ::systemOffset,
        currentFeature = { devices.session.value?.evenAi },
        log = diagnostics::append,
    )
    private val positions = AndroidPositions(app, diagnostics::append)

    /** What a trip follows: the GPS, held in the background by the `location` foreground type. */
    private val tripPositions = ForegroundPositions(positions, locationForeground, diagnostics::append)

    /** Navigate's CoMaps hand-off, also fed by the notification listener (through [NothingEvenApplication]). */
    val coMaps = CoMapsNavigation(app, positions::lastKnown, diagnostics::append)

    private val taskProviders = AndroidTaskProviders(app)

    private val native = NativeAppsGraph(
        config = settings.config,
        registry = registry,
        secrets = secrets,
        http = http,
        db = database,
        platform = NativePlatform(
            audioIn = phoneMic,
            tileDecoder = BitmapTileDecoder,
            positions = { source -> tripPositions.takeIf { source == "auto" || source == "phone" } },
            handoff = listOf(OsmAndNavigation(app, diagnostics::append), coMaps),
            androidTasks = taskProviders::backend,
            noteFolder = { value -> SafNoteFolder.open(app, value, diagnostics::append) },
        ),
        saveConfig = { transform -> settings.updateConfig(transform) },
        utcOffset = ::systemOffset,
        log = diagnostics::append,
    )


    override val assistant: Assistant get() = ai.assistant
    override val providers: ProviderConfig get() = ai.providerConfig

    /**
     * The ring driver for a backend: its pairing and central, the ring link a second GattLink on that central.
     * Battery and DIS are `GattLink.read`s; health stays in the UI's memory ([RingHealthStore.NONE]).
     */
    private fun newRing(b: Backend): RingDriver =
        R1Driver(b.central(), b.pairing, RingHealthStore.NONE, R1DriverConfig(log = diagnostics::append))

    override val devices: LiveDevices = LiveDevices(
        scope = scope,
        backends = backends.associateBy(Backend::mode),
        initial = BackendMode.Bluetooth,
        newSession = { b ->
            featureSession(
                G2Driver(b.central(), b.pairing, diagnostics, driverConfig),
                featureProviders,
                SettingsFeatureConfig(settings.config),
                notificationFeed.events,
                diagnostics::append,
                ring = newRing(b),
                evenAi = ai.deps,
                apps = native,
                paused = flashing.active,
                plugins = pluginRegistry,
                utcOffset = ::systemOffset,
            )
        },
        log = diagnostics::append,
        runSessions = false,
        memory = settings,
    )

    val sessions: StateFlow<GlassesSession?> get() = devices.session

    private val appSessions = LiveSessions(devices.session, scope)

    /**
     * Firmware (P7): rehearsals on a fresh simulator only; real flashing is refused in this version. No file import
     * yet (the system picker needs the Activity's result API, like the Notes folder); Even downloads land in the
     * same store.
     */
    private val firmwareGraph = FirmwareGraph(
        packages = FileFirmwarePackages(app.filesDir.toPath().resolve("firmware"), log = diagnostics::append),
        inspector = EvenPackageInspector(),
        http = http,
        gate = firmwareGate,
        secrets = secrets,
        hashes = JdkFirmwareHashes,
        hmac = JdkHmac,
        platform = "android",
        appVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "?",
        config = settings.config,
        session = devices.session,
        sessions = appSessions,
        linkQuality = linkQuality,
        flashing = flashing,
        pickAndStore = null,
        rig = { m -> SimFirmwareRig(scope, metrics = m, log = diagnostics::append).let { RehearsalRig(it.g2, it.r1, it.ringDfu, { it.connect() }, it::close) } },
        ringUpdates = true,
        scope = scope,
        log = diagnostics::append,
    )
    override val firmware: FirmwareBackend get() = firmwareGraph.backend

    override val plugins: PluginsBackend = livePlugins(pluginRegistry, devices.session, scope)

    private val quickList = native.quickListScreen(QuickListBackendId.entries.toSet(), ::taskAppStatus, ::askTaskAccess)

    override val apps: NativeApps = LiveNativeApps(
        LiveAppSecrets(secrets),
        LiveTeleprompt(database.scripts, devices.session, scope),
        appSessions,
        // No SAF folder picker yet (it needs the Activity's result API) and the screen has no folder field, so
        // the Markdown folder is not offered here; a folder already in config.toml still opens (SafNoteFolder).
        LiveNotes(native::notesBackend, native.unsynced, native.notesProblem, NotesBackendId.entries.toSet() - NotesBackendId.MarkdownFolder, scope),
        conversate = native.conversateScreen(quickList::add, ai.providerConfig.storedSecrets, scope),
        navigate = native.navigateScreen(devices.session, scope),
        quickList = quickList,
        terminal = native.terminalScreen(),
        scope = scope,
    )

    /** OpenTasks and Tasks.org as the QuickList screen lists them. */
    private fun taskAppStatus(): List<TaskAppStatus> = listOf(TaskProviderApp.OpenTasks, TaskProviderApp.TasksOrg).map { a ->
        val picked = taskProviders.pick(a.config)
        TaskAppStatus(a, installed = picked != null, permitted = picked?.missingPermissions?.isEmpty() == true)
    }

    /** The task app's read and write permissions, one system prompt each. */
    private suspend fun askTaskAccess(a: TaskProviderApp): Outcome {
        val missing = taskProviders.pick(a.config)?.missingPermissions ?: return Outcome.Failed("${a.label} is not installed")
        for (p in missing) {
            val r = queuedPermissions.request(p)
            if (r !is Outcome.Ok) return r
        }
        return Outcome.Ok("${a.label} can be used")
    }

    /** The first-run flow's permissions; MainActivity shows the prompts (it drives this platform gate directly). */
    val permissionGate = AndroidPermissionGate(app)

    /**
     * Every request goes through the queue: Android drops a second `requestPermissions` while one prompt is up, so
     * two screens asking at once would otherwise lose one answer.
     */
    private val queuedPermissions = QueuedPermissionGate(permissionGate)
    override val permissions: PermissionGate get() = queuedPermissions

    private val launcherApps = MutableStateFlow<List<NotificationApp>>(emptyList())
    override val installedApps: StateFlow<List<NotificationApp>> = launcherApps

    init {
        scope.launch(Dispatchers.IO) { launcherApps.value = loadLauncherApps() }
        scope.launch { metrics.drainTo(metricsFile::append) }
        scope.launch { ai.providerConfig.refresh() }
        // D44: the schema-3 migration's secret copies (the Keystore store is always unlocked).
        scope.launch { native.completeMigration() }
        // D40: the "Not synced" notes go again when the network comes back.
        scope.launch { native.unsynced.run(app.onlineFlow()) }
    }

    /** The export action for the Console screen: a copy of the kept link metrics in Downloads. */
    suspend fun exportLinkMetrics(): Outcome {
        val name = "nothingeven-link-metrics-${EXPORT_STAMP.format(java.time.Instant.now())}.jsonl"
        return try {
            DownloadsExport.save(app, name, LinkMetricsFile.MIME) { metricsFile.exportTo(it) }
            Outcome.Ok("Saved to Downloads as $name")
        } catch (e: IOException) {
            Outcome.Failed("Link metrics export failed: ${e.message}")
        }
    }

    private val debugExport = AndroidDebugExport(
        app, { settings.config.value }, secrets, registry, { devices.session.value }, diagnostics, metricsFile,
        frameTrace = diagnostics.frameTrace::jsonl,
    )

    /** "Export debug bundle" (D43): versions, config without secrets, log, unknown frames, link metrics, into Downloads. */
    suspend fun exportDebugBundle(): Outcome = debugExport.save()

    override val debugBundle: DebugBundle = DebugBundle { exportDebugBundle() }

    /** Apps with a launcher icon, off until allowed (manifest `<queries>` makes them visible on Android 11+). */
    private fun loadLauncherApps(): List<NotificationApp> {
        val pm = app.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { (pkg, _) -> pkg != app.packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
            .map { (pkg, label) -> NotificationApp(pkg, label, enabled = false) }
    }

    companion object {
        private const val TAG = "NothingEven"

        /** Whether the dashboard reads the phone's calendars, so READ_CALENDAR must be asked for. */
        fun usesPhoneCalendar(s: AppSettings): Boolean {
            val w = s.dashboard.widget(WidgetKind.Calendar)
            return w.enabled && WidgetKind.Calendar.provider(w.provider)?.factoryId == PHONE_CALENDAR_ID
        }

        /** `PhoneCalendarFactory.id`. */
        private const val PHONE_CALENDAR_ID = "phone"
        private val EXPORT_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        private fun systemOffset(at: Instant): Duration =
            ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds
    }
}
