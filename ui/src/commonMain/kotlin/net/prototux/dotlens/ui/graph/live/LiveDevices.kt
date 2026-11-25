package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.updateAndGet
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BondResult
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.DeviceBackend
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.toOutcome
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * [DeviceBackend] over a real driver, on Bluetooth or the simulator; shared by the desktop and Android
 * graphs. A [GlassesSession] is one driver run (plus its features) on the current backend's radio; it is
 * replaced when the mode or the pairing changes (the driver reads the pairing once per run). Settings and
 * theme never replace it.
 *
 * With [runSessions] the sessions run in [scope] (desktop). Without, the owner runs [session] itself
 * (Android: the foreground service, so the link has its wake lock and outlives the Activity).
 *
 * Battery levels and the ring's health records go to [health] for as long as this backend lives, across
 * sessions.
 *
 * With [memory], a glasses setting the user applies is also kept in the config, so the features apply it again
 * on every connect (decision D25); the shortcut matrix then goes through the input feature only (I34).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveDevices(
    private val scope: CoroutineScope,
    private val backends: Map<BackendMode, Backend>,
    initial: BackendMode,
    private val newSession: (Backend) -> GlassesSession,
    private val log: (String) -> Unit,
    private val runSessions: Boolean = true,
    private val clock: Clock = Clock.System,
    override val health: MemoryHealthHistory = MemoryHealthHistory(clock),
    private val memory: GlassesSettingsMemory? = null,
) : DeviceBackend {

    private val modeState = MutableStateFlow(initial)
    private val errorState = MutableStateFlow<String?>(null)
    private val sessionState = MutableStateFlow<GlassesSession?>(null)
    private val restarts = Mutex()
    private val notificationIds = MutableStateFlow(0L)

    /** The session's job when [runSessions]; changed only under [restarts]. */
    private var job: Job? = null

    /** The current session, null while the backend cannot run. */
    val session: StateFlow<GlassesSession?> = sessionState.asStateFlow()

    override val mode: StateFlow<BackendMode> = modeState.asStateFlow()
    override val modes: Set<BackendMode> = backends.keys
    override val backendError: StateFlow<String?> = errorState.asStateFlow()

    override val pairing: StateFlow<Pairing?> =
        modeState.flatMapLatest { backend(it).pairing.state }.stateIn(scope, SharingStarted.Eagerly, null)

    override val glasses: StateFlow<GlassesStatus> =
        session.flatMapLatest { it?.driver?.status ?: flowOf(GlassesStatus()) }.stateIn(scope, SharingStarted.Eagerly, GlassesStatus())

    override val capabilities: StateFlow<Capabilities?> =
        session.flatMapLatest { it?.driver?.caps ?: flowOf(null) }.stateIn(scope, SharingStarted.Eagerly, null)

    override val glassesSettings: StateFlow<GlassesSettings?> =
        session.flatMapLatest { it?.driver?.port(SettingsPort)?.settings ?: flowOf(null) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** A paired ring without a running ring driver (none in this build, or the backend is down) shows as idle. */
    override val ring: StateFlow<RingStatus?> =
        combine(pairing, session.flatMapLatest { it?.ring?.status ?: flowOf(null) }) { p, live ->
            p?.ring?.let { live ?: RingStatus() }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    override val events: SharedFlow<GlassesEvent> =
        session.flatMapLatest { it?.driver?.events ?: emptyFlow() }.shareIn(scope, SharingStarted.Eagerly)

    init {
        scope.launch {
            backends.values.forEach { b ->
                try {
                    b.pairing.restore()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("${b.mode}: saved pairing unreadable: ${e.message}")
                }
            }
            restart()
        }
        recordHistory()
    }

    override fun scan(): Flow<Advert> = flow {
        // A scan runs next to a live session; only discovery is added, nothing is disconnected.
        emitAll(current().central().scan(ScanFilter()))
    }

    override suspend fun setMode(mode: BackendMode): Outcome {
        if (mode !in backends) return Outcome.Unsupported("$mode is not available in this build")
        modeState.value = mode
        return restart()
    }

    override suspend fun pairGlasses(left: BdAddr, right: BdAddr): Outcome {
        val store = current().pairing
        val ring = store.load()?.ring
        store.save(Pairing(GlassesModel.G2, mapOf(Lens.Left to left, Lens.Right to right), ring, clock.now()))
        return restart()
    }

    override suspend fun forgetGlasses(): Outcome = editPairing { it.copy(lenses = emptyMap()) }

    /**
     * D49: the ring is bonded with the phone's Bluetooth first (Android shows its pairing prompt; the desktop and
     * the simulator keep no bonds), and saved, which starts the ring driver, only once that bond exists.
     */
    override suspend fun pairRing(addr: BdAddr): Outcome {
        val backend = current()
        val central = try {
            backend.central()
        } catch (e: Exception) {
            return Outcome.Failed(e.message ?: "Bluetooth unavailable")
        }
        when (val b = central.bond(addr)) {
            BondResult.Bonded -> log("ring: $addr bonded with this phone")
            BondResult.NotNeeded -> Unit
            is BondResult.Failed -> return Outcome.Failed("$RING_NOT_PAIRED ${b.detail}.")
        }
        val store = backend.pairing
        store.save((store.load() ?: Pairing(GlassesModel.G2, emptyMap(), null, clock.now())).copy(ring = addr))
        return restart()
    }

    override suspend fun forgetRing(): Outcome = editPairing { it.copy(ring = null) }

    override suspend fun registerRing(): Outcome {
        if (pairing.value?.ring == null) return Outcome.Failed("No ring paired")
        val s = session.value ?: return Outcome.Failed("Glasses not connected")
        val ring = s.ring ?: return Outcome.Unsupported("No ring driver in this build yet")
        return ring.registerWith(s.driver).toOutcome()
    }

    override suspend fun applySetting(change: SettingChange): PortResult {
        val memory = memory ?: return applyNow(change)
        if (change is SettingChange.Shortcuts) return applyThroughInput(change, memory)
        val result = applyNow(change)
        if (result == PortResult.Ok) {
            val saved = memory.remember(change)
            if (saved !is Outcome.Ok) log("settings: ${change::class.simpleName} applied but not kept: $saved")
        }
        return result
    }

    private suspend fun applyNow(change: SettingChange): PortResult =
        session.value?.driver?.port(SettingsPort)?.apply(change) ?: PortResult.NotConnected

    /**
     * Saves the matrix, which the input feature sends now and on every later connect, and waits for the feature's
     * result. Saved while disconnected, it is sent on the next connect (the result is still NotConnected).
     */
    private suspend fun applyThroughInput(change: SettingChange.Shortcuts, memory: GlassesSettingsMemory): PortResult {
        val saved = memory.remember(change)
        if (saved !is Outcome.Ok) return PortResult.Rejected(null, "shortcuts not saved: $saved")
        val s = session.value ?: return PortResult.NotConnected
        val input = s.input ?: return applyNow(change)
        return withTimeoutOrNull(INPUT_CONFIRM) {
            input.status.first { it.sent == change.shortcuts && it.result != null }.result
        } ?: PortResult.Rejected(null, "saved; the input feature did not send it within $INPUT_CONFIRM")
    }

    override suspend fun setAllowedApps(apps: List<NotificationApp>): PortResult =
        session.value?.driver?.port(NotificationPort)?.setAllowed(apps) ?: PortResult.NotConnected

    override suspend fun allowAllApps(): PortResult =
        session.value?.driver?.port(NotificationPort)?.allowAllApps() ?: PortResult.NotConnected

    override suspend fun sendTestNotification(): PortResult {
        val port = session.value?.driver?.port(NotificationPort) ?: return PortResult.NotConnected
        return port.notify(
            GlassesNotification(
                id = notificationIds.updateAndGet { it + 1 },
                appId = NotificationPort.OWN_APP_ID,
                appName = APP_NAME,
                title = "Test notification",
                body = "Sent from NothingEven.",
                postedAt = clock.now(),
            ),
        )
    }

    /** Asks the dashboard feature for a fetch and push now; the result shows on the next dashboard status. */
    override suspend fun refreshDashboard(): PortResult {
        val s = session.value ?: return PortResult.NotConnected
        val dashboard = s.dashboard ?: return PortResult.Unsupported
        dashboard.refreshNow()
        return PortResult.Ok
    }

    /** Stops the running session and waits for the driver to let go of the radio (a clean disconnect). */
    suspend fun stop() = restarts.withLock {
        endSession()
    }

    /** Starts the current backend again after [stop] (resume after sleep). */
    suspend fun start(): Outcome = restart()

    private fun recordHistory() {
        scope.launch {
            glasses.collect { g -> g.battery.forEach { (lens, level) -> health.recordBattery(lens.batteryDevice(), level) } }
        }
        scope.launch {
            ring.map { it?.battery }.distinctUntilChanged().collect { level -> level?.let { health.recordBattery(BatteryDevice.Ring, it) } }
        }
        scope.launch {
            session.flatMapLatest { it?.ring?.health ?: emptyFlow() }.collect { health.record(it) }
        }
    }

    private fun Lens.batteryDevice() = if (this == Lens.Left) BatteryDevice.LeftLens else BatteryDevice.RightLens

    private fun backend(mode: BackendMode): Backend = backends.getValue(mode)

    private fun current(): Backend = backend(modeState.value)

    /** Removes what [change] drops; the pairing goes once neither lenses nor ring are left. */
    private suspend fun editPairing(change: (Pairing) -> Pairing): Outcome {
        val store = current().pairing
        val old = store.load() ?: return Outcome.Ok("Nothing was paired")
        val new = change(old)
        if (new.lenses.isEmpty() && new.ring == null) store.clear() else store.save(new)
        return restart()
    }

    private suspend fun restart(): Outcome = restarts.withLock {
        endSession()
        val backend = current()
        val next = try {
            backend.central()
            newSession(backend)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = e.message ?: e::class.simpleName ?: "backend failed"
            errorState.value = why
            log("${backend.mode}: $why")
            return@withLock Outcome.Failed(why)
        }
        errorState.value = null
        job = if (runSessions) scope.launch { runSession(next, backend.mode) } else null
        sessionState.value = next
        Outcome.Ok()
    }

    private suspend fun endSession() {
        job?.cancelAndJoin()
        job = null
        sessionState.value = null
    }

    private suspend fun runSession(session: GlassesSession, mode: BackendMode) {
        try {
            session.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The driver reports link trouble through its states; an exception here is a bug or a dead adapter.
            val why = "$mode: driver stopped: ${e.message ?: e::class.simpleName}"
            errorState.value = why
            log(why)
        }
    }

    private companion object {
        const val APP_NAME = "NothingEven"
        const val RING_NOT_PAIRED = "The ring was not paired with this phone; tap \"Use as ring\" again and accept Android's pairing request."

        /** Generous for one settings write and its ack; a timeout still leaves the matrix saved for the next connect. */
        val INPUT_CONFIRM = 10.seconds
    }
}
