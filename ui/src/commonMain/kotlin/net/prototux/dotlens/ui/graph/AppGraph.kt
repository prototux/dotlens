package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.dotlens.core.device.Capabilities
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.device.Pairing
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.RingStatus
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.UnknownFrame
import net.prototux.dotlens.core.link.Advert
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.Endpoint
import net.prototux.dotlens.ui.plugins.NoPlugins
import net.prototux.dotlens.ui.plugins.PluginsBackend
import kotlin.time.Instant

/**
 * Everything the screens use, wired by each app (Android, desktop) to the real stack or the simulator.
 * State is exposed as [StateFlow]s; actions return a status and never throw.
 */
interface AppGraph {
    val devices: DeviceBackend
    val settings: SettingsStore
    val endpoints: EndpointTester
    val diagnostics: Diagnostics
    val assistant: Assistant
    val providers: ProviderConfig

    /** Apps that can post notifications on this platform (Android: installed apps; desktop: none). */
    val installedApps: StateFlow<List<NotificationApp>>

    /** The simulated wearer's hands, when this build has the simulator; acts only in [BackendMode.Simulator]. */
    val simulator: SimulatorControls? get() = null

    /** The P5 native apps (Conversate, Teleprompt, Navigate, QuickList, Notes, Terminal...). */
    val apps: NativeApps get() = NoNativeApps

    /** What the platform must allow (the first-run flow explains and asks); desktop asks for nothing. */
    val permissions: PermissionGate get() = NoPermissions

    /** D50: background running (Android's companion association and battery exemption); null where nothing is asked. */
    val background: BackgroundAccess? get() = null

    /** The D43 debug bundle; null where this build cannot write one (the Console says so). */
    val debugBundle: DebugBundle? get() = null

    /** Firmware packages, Even's update check (D35) and the simulator rehearsal (P7). */
    val firmware: FirmwareBackend get() = Unwired.Firmware

    /** The compile-time plugins (P8) and the running session's plugin host. */
    val plugins: PluginsBackend get() = NoPlugins
}

enum class BackendMode { Bluetooth, Simulator }

/** The glasses and ring as the app sees them. Switching [mode] restarts the link; nothing else does. */
interface DeviceBackend {
    val mode: StateFlow<BackendMode>

    /** Modes this build offers; the simulator may be absent from a release build. */
    val modes: Set<BackendMode>

    /** Why the current backend cannot run (Bluetooth off, BlueZ missing), or null. */
    val backendError: StateFlow<String?>

    val pairing: StateFlow<Pairing?>
    val glasses: StateFlow<GlassesStatus>

    /** Null while no driver runs. */
    val capabilities: StateFlow<Capabilities?>

    /** Null when no ring is paired. */
    val ring: StateFlow<RingStatus?>

    /** Battery samples and ring health records collected while the app runs. */
    val health: HealthHistory

    /**
     * Hot: what the current driver decodes (forwarded input, wear, assistant triggers, unknown frames), from
     * the moment of collection; nothing is replayed.
     */
    val events: Flow<GlassesEvent>

    /** As last read from the glasses; null when not reported yet or the settings port is missing. */
    val glassesSettings: StateFlow<GlassesSettings?>

    /** Cold: collecting scans, cancelling stops. May fail with an exception when the adapter is unavailable. */
    fun scan(): Flow<Advert>

    suspend fun setMode(mode: BackendMode): Outcome
    suspend fun pairGlasses(model: GlassesModel, left: BdAddr, right: BdAddr): Outcome
    suspend fun forgetGlasses(): Outcome
    suspend fun pairRing(addr: BdAddr): Outcome
    suspend fun forgetRing(): Outcome

    /** Tells the glasses again to accept the paired ring's input (G2: `RING_CONNECT_INFO`). */
    suspend fun registerRing(): Outcome

    suspend fun applySetting(change: SettingChange): PortResult
    suspend fun setAllowedApps(apps: List<NotificationApp>): PortResult

    /** D57 "Forward all apps": switches the glasses' own app filter off (G2: whitelist disabled). */
    suspend fun allowAllApps(): PortResult = PortResult.Unsupported
    suspend fun sendTestNotification(): PortResult

    /** Fetches every enabled dashboard widget from its provider and pushes it now. */
    suspend fun refreshDashboard(): PortResult
}

/** The app's own settings. Pure app state: changing it never touches the link. */
interface SettingsStore {
    val settings: StateFlow<AppSettings>

    suspend fun update(transform: (AppSettings) -> AppSettings): Outcome

    /** Whether this platform has a file chooser for [export] and [import]; the buttons are hidden without one. */
    val canTransfer: Boolean get() = true

    /** Writes the config to a place the platform chooses and says where in [Outcome.Ok.detail]. */
    suspend fun export(): Outcome

    /** Reads a config the platform lets the user pick; the current one stays on failure. */
    suspend fun import(): Outcome
}

fun interface EndpointTester {
    /** One request through the app's HTTP client, so the Even-cloud policy applies to the test too. */
    suspend fun test(endpoint: Endpoint): Outcome
}

data class LogLine(val at: Instant, val text: String)

interface Diagnostics {
    /** Oldest first, capped by the implementation. */
    val log: StateFlow<List<LogLine>>

    /** Link metric counts by metric name (BadTick, Recovery, ...). */
    val metrics: StateFlow<Map<String, Int>>

    /** Oldest first, capped by the implementation. */
    val unknownFrames: StateFlow<List<UnknownFrame>>

    /** The opt-in frame trace for the debug bundle (off by default; frames hold what the glasses show). */
    val frameTraceOn: StateFlow<Boolean> get() = NO_TRACE

    fun setFrameTrace(on: Boolean) = Unit

    fun clear()
}

private val NO_TRACE: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
