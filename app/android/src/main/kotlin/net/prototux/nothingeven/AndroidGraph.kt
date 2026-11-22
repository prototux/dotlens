package net.prototux.nothingeven

import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.data.FilePairingStore
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.link.metrics.LinkMetricRecorder
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.OkHttpFactory
import net.prototux.nothingeven.core.net.systemReverseLookup
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.sim.ring.simGattRead
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.ring.NO_GATT_READ
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import net.prototux.nothingeven.platform.android.link.BoundedWakePolicy
import net.prototux.nothingeven.platform.android.link.WakePolicy
import net.prototux.nothingeven.platform.android.metrics.DownloadsExport
import net.prototux.nothingeven.platform.android.metrics.LinkMetricsFile
import net.prototux.nothingeven.platform.android.notify.PhoneNotificationFeed
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.GlassesSession
import net.prototux.nothingeven.ui.graph.live.LiveDevices
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import net.prototux.nothingeven.ui.graph.live.MemorySettingsStore
import net.prototux.nothingeven.ui.graph.live.NetEndpointTester
import net.prototux.nothingeven.ui.graph.live.SettingsFeatureConfig
import net.prototux.nothingeven.ui.graph.live.SettingsProviders
import net.prototux.nothingeven.ui.graph.live.SharedClients
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.ui.graph.live.netSettings
import java.io.IOException
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The phone's hand-wired graph (PLAN §2): the G2 driver and the P2 features on the phone's Bluetooth or the
 * simulator. The sessions run in [net.prototux.nothingeven.service.LinkService], not here, so the link keeps
 * its wake lock and outlives the Activity. Settings are in memory (decision I24), the pairing in files.
 */
internal class AndroidGraph(context: Context) : AppGraph {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val diagnostics = LogDiagnostics(echo = { Log.i(TAG, it) })
    override val settings = MemorySettingsStore()

    private val http = OkHttpFactory(NetPolicy({ settings.settings.value.netSettings() }, ::systemReverseLookup))
    private val providers = SettingsProviders(settings.settings, builtinProviders(), SharedClients(http), diagnostics::append)
    override val endpoints = NetEndpointTester(http)

    /** Fed by the system's notification listener; the Notifications feature filters it again. */
    val notificationFeed = PhoneNotificationFeed(app.packageName) { pkg ->
        val n = settings.settings.value.notifications
        n.enabled && n.apps.any { it.appId == pkg && it.enabled }
    }

    private val backends: List<Backend> = listOf(
        AndroidBluetoothBackend(app, FilePairingStore(app.filesDir.toPath().resolve("pairing.json"), diagnostics::append), diagnostics::append),
        AndroidSimulatorBackend(scope),
    )

    /** Every session's link metrics, kept capped in the app's files until the user exports them. */
    private val metrics = LinkMetricRecorder()
    private val metricsFile = LinkMetricsFile(app.filesDir.toPath().resolve("metrics"), log = diagnostics::append)
    private val driverConfig = G2DriverConfig(utcOffset = ::systemOffset, log = diagnostics::append, metrics = metrics.sink("g2"))

    /** The reconnect strategy while the phone sleeps (decision I32, pending the architect): swap it here only. */
    val wakePolicy: WakePolicy = BoundedWakePolicy(log = diagnostics::append)

    /**
     * The ring driver for a backend: its pairing and central, the ring link a second GattLink on that central.
     * Battery and DIS need GATT reads, which only the sim's link has until `GattLink` gets a read (P1 interface
     * request); health stays in the UI's memory ([RingHealthStore.NONE], D7 pending).
     */
    private fun newRing(b: Backend): RingDriver {
        val read = if (b.mode == BackendMode.Simulator) simGattRead else NO_GATT_READ
        return R1Driver(b.central(), b.pairing, RingHealthStore.NONE, R1DriverConfig(read = read, log = diagnostics::append))
    }

    override val devices = LiveDevices(
        scope = scope,
        backends = backends.associateBy(Backend::mode),
        initial = BackendMode.Bluetooth,
        newSession = { b ->
            featureSession(
                G2Driver(b.central(), b.pairing, diagnostics, driverConfig),
                providers,
                SettingsFeatureConfig(settings.settings),
                notificationFeed.events,
                diagnostics::append,
                ring = newRing(b),
            )
        },
        log = diagnostics::append,
        runSessions = false,
    )

    val sessions: StateFlow<GlassesSession?> get() = devices.session

    private val launcherApps = MutableStateFlow<List<NotificationApp>>(emptyList())
    override val installedApps: StateFlow<List<NotificationApp>> = launcherApps

    init {
        scope.launch(Dispatchers.IO) { launcherApps.value = loadLauncherApps() }
        scope.launch { metrics.drainTo(metricsFile::append) }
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

    private companion object {
        const val TAG = "NothingEven"
        val EXPORT_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        fun systemOffset(at: Instant): Duration =
            ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds
    }
}
