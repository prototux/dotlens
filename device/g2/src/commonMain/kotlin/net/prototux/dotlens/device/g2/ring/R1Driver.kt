package net.prototux.dotlens.device.g2.ring

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.device.GlassesDriver
import net.prototux.dotlens.core.device.HealthRecord
import net.prototux.dotlens.core.device.PairingStore
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.RingDriver
import net.prototux.dotlens.core.device.RingStatus
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.BleCentral
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnectOpts
import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.GattEvent
import net.prototux.dotlens.core.link.GattLink
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.device.g2.frame.toHex
import net.prototux.dotlens.device.g2.protocol.R1Gatt

class R1DriverConfig(
    /** Battery and Device Information reads; see [GattRead]. */
    val read: GattRead = LINK_GATT_READ,
    val log: (String) -> Unit = {},
    /** Tells a connect window that ran out from a quick failure; tests pass their virtual time. */
    val timeSource: TimeSource = TimeSource.Monotonic,
)

/**
 * [RingDriver] for the Even R1 on its own [GattLink] (`RING.md`): battery and DIS by GATT read, then the
 * command session (pairAuth) and a health sync every [SYNC_PERIOD]. The ring serves one central at a time:
 * a refused connect is reported as [RingDiagnosis.Unreachable], a connection without answers as
 * [RingDiagnosis.NoAnswer] (link [LinkState.Recovering] while pairAuth is retried). A sleeping ring
 * neither advertises nor connects; the driver keeps a connect to the paired address pending (no rescan, fix 14),
 * so it is back shortly after the ring wakes on motion.
 *
 * Health records go to [store] and to [health]; sleep, not decodable yet, to [store] and [sleep].
 */
class R1Driver(
    private val central: BleCentral,
    private val pairing: PairingStore,
    private val store: RingHealthStore,
    private val config: R1DriverConfig = R1DriverConfig(),
) : RingDriver {
    private val statusState = MutableStateFlow(RingStatus())
    override val status: StateFlow<RingStatus> = statusState.asStateFlow()

    private val detailsState = MutableStateFlow(R1Details())
    val details: StateFlow<R1Details> = detailsState.asStateFlow()

    private val healthFlow = MutableSharedFlow<HealthRecord>(extraBufferCapacity = RECORD_BUFFER)

    /** Every decoded bucket of every sync; a sync repeats the day's buckets ([RingHealthStore] keeps one copy). */
    override val health: Flow<HealthRecord> = healthFlow.asSharedFlow()

    private val sleepFlow = MutableSharedFlow<SleepRecord>(extraBufferCapacity = SLEEP_BUFFER)
    val sleep: Flow<SleepRecord> = sleepFlow.asSharedFlow()

    @kotlin.concurrent.Volatile
    private var ring: BdAddr? = null

    /** Returns at once when no ring is paired; otherwise keeps the ring connected until cancelled. */
    override suspend fun run() {
        val addr = pairing.load()?.ring
        if (addr == null) {
            diagnose(RingDiagnosis.NotPaired)
            config.log("R1: no ring paired, not connecting")
            return
        }
        ring = addr
        val link = central.link(addr)
        try {
            coroutineScope {
                val inbox = Channel<GattEvent>(Channel.UNLIMITED)
                // Subscribed before the first connect: events is hot and an early answer would be lost.
                val collector = launch(start = CoroutineStart.UNDISPATCHED) { link.events.collect { inbox.send(it) } }
                keepConnected(link, inbox)
                collector.cancel()
            }
        } finally {
            withContext(NonCancellable) { link.disconnect() }
            statusState.update { if (it.link == LinkState.Error) it else it.copy(link = LinkState.Idle) }
        }
    }

    /** Asks [glasses] to accept this ring's input; they re-send it on every reconnect ([RingRegistrationPort]). */
    override suspend fun registerWith(glasses: GlassesDriver): PortResult {
        val addr = ring ?: pairing.load()?.ring ?: return PortResult.Rejected(null, "no ring paired")
        val port = glasses.port(RingRegistrationPort) ?: return PortResult.Unsupported
        return port.register(addr)
    }

    private suspend fun keepConnected(link: GattLink, inbox: Channel<GattEvent>) {
        var backoff = RECONNECT_MIN
        while (true) {
            while (inbox.tryReceive().isSuccess) {} // left over from the previous connection
            setLink(LinkState.Connecting)
            val started = config.timeSource.markNow()
            val r = link.connect(CONNECT)
            when (r) {
                is ConnectResult.Connected -> serve(link, r.mtu, inbox)
                is ConnectResult.MissingCharacteristics -> {
                    diagnose(RingDiagnosis.NoCommandChannel(r.missing))
                    setLink(LinkState.Error)
                    config.log("R1: ${link.addr} lacks ${r.missing}, not an R1 command channel; stopped")
                    return
                }
                is ConnectResult.Failed -> diagnose(RingDiagnosis.Unreachable(r.detail))
                is ConnectResult.AdapterUnavailable -> diagnose(RingDiagnosis.AdapterUnavailable(r.detail))
            }
            setLink(LinkState.Recovering)
            // A window that ran out means the ring is asleep: listen again at once, or a short wake is missed.
            val quiet = r is ConnectResult.Failed && started.elapsedNow() >= CONNECT_WINDOW
            if (quiet || r is ConnectResult.Connected) backoff = RECONNECT_MIN
            if (!quiet) {
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(RECONNECT_MAX)
            }
        }
    }

    /** One connection: the event loop here, the request script beside it; returns on link loss. */
    private suspend fun serve(link: GattLink, mtu: Int, inbox: ReceiveChannel<GattEvent>) {
        coroutineScope {
            val session = R1Session(link, mtu, config.log, ::onFrame)
            val script = launch { converse(link, session) }
            try {
                for (event in inbox) {
                    when (event) {
                        is GattEvent.Disconnected -> {
                            config.log("R1: link lost: ${event.reason}")
                            break
                        }
                        is GattEvent.Notify -> if (event.ch == R1Gatt.COMMAND_NOTIFY) session.feed(event.bytes)
                        is GattEvent.MtuChanged -> session.mtu = event.mtu
                        else -> {}
                    }
                }
            } finally {
                script.cancel()
            }
        }
    }

    private suspend fun converse(link: GattLink, session: R1Session) {
        setLink(LinkState.Negotiating)
        // Null: the link is gone, and the Disconnected event ends this session.
        link.requestMtu(RING_MTU)?.let { session.mtu = it }
        readDeviceInformation(link)
        readBattery(link)
        setLink(LinkState.Reviving)
        while (!session.open(SESSION_TIMEOUT)) {
            // Waiting, not in setup: on Android, Reviving would hold the wake lock as long as the other app.
            setLink(LinkState.Recovering)
            diagnose(RingDiagnosis.NoAnswer)
            config.log("R1: the ring did not answer pairAuth; retrying in $HELD_RETRY")
            delay(HELD_RETRY)
            readBattery(link)
        }
        diagnose(RingDiagnosis.Online)
        setLink(LinkState.Ready)
        while (true) {
            session.sync()
            delay(SYNC_PERIOD)
            readBattery(link)
        }
    }

    private suspend fun readDeviceInformation(link: GattLink) {
        suspend fun text(ch: CharId): String? =
            config.read(link, ch)?.decodeToString()?.trim('\u0000', ' ')?.takeIf { it.isNotEmpty() }

        val firmware = text(R1StandardGatt.DIS_FIRMWARE)
        val model = text(R1StandardGatt.DIS_MODEL)
        val serial = text(R1StandardGatt.DIS_SERIAL)
        val hardware = text(R1StandardGatt.DIS_HARDWARE)
        val software = text(R1StandardGatt.DIS_SOFTWARE)
        detailsState.update {
            it.copy(
                model = model ?: it.model,
                serial = serial ?: it.serial,
                hardware = hardware ?: it.hardware,
                software = software ?: it.software,
            )
        }
        if (firmware != null) statusState.update { it.copy(firmware = firmware) }
    }

    private suspend fun readBattery(link: GattLink) {
        val level = config.read(link, R1StandardGatt.BATTERY_LEVEL)?.firstOrNull()?.toInt()?.and(0xFF) ?: return
        if (level in 0..100) statusState.update { it.copy(battery = level) } else config.log("R1: battery level $level ignored")
    }

    private suspend fun onFrame(frame: RingFrame) {
        when {
            frame.module == RingFrame.MODULE_HEALTH && frame.sub == RingHealth.HEALTH_SUB_DAILY &&
                frame.status != RingFrame.STATUS_REQUEST -> onHealth(frame.command, frame.data)
            frame.module == RingFrame.MODULE_SYSTEM && frame.command == RingFrame.CMD_SYSTEM -> when (frame.sub) {
                RingFrame.SUB_DEVICE_INFO -> onDeviceInfo(frame.data)
                RingFrame.SUB_DEVICE_STATUS -> onDeviceStatus(frame.data)
                RingFrame.SUB_PAIR_AUTH -> Unit
                else -> config.log("R1: $frame not decoded: ${frame.data.toHex()}")
            }
            else -> config.log("R1: $frame not decoded: ${frame.data.toHex()}")
        }
    }

    private suspend fun onHealth(metric: Int, data: ByteArray) {
        when (val r = RingHealth.decode(metric, data)) {
            is RingHealthResult.Records -> if (r.records.isNotEmpty()) {
                persist { store.saveRecords(r.records) }
                r.records.forEach { healthFlow.emit(it) }
            }
            is RingHealthResult.Sleep -> {
                persist { store.saveSleep(r.record) }
                sleepFlow.emit(r.record)
            }
            is RingHealthResult.Undecodable -> config.log("R1: health metric $metric: ${r.reason}")
        }
    }

    /** Firmware from the deviceInfo answer when DIS gave none: its layout is unknown, v1 took the version string. */
    private fun onDeviceInfo(data: ByteArray) {
        val version = FIRMWARE_STRING.find(data.decodeToString())?.value ?: return
        statusState.update { if (it.firmware == null) it.copy(firmware = version) else it }
    }

    /**
     * deviceStatus: `[percent, state, ...]`, state 1 charging, 2 not, 3 full (openCFW protocol.md §5.1 row 0001;
     * unverified on hardware with this app). The ring has no Battery service (openCFW's GATT inventory), so this
     * is where its battery comes from.
     */
    private fun onDeviceStatus(data: ByteArray) {
        if (data.size < 2) return config.log("R1: deviceStatus of ${data.size} B")
        val level = data[0].toInt() and 0xFF
        val state = data[1].toInt() and 0xFF
        if (level !in 0..100) return config.log("R1: deviceStatus battery $level ignored")
        statusState.update { it.copy(battery = level, charging = if (state in 1..3) state == STATE_CHARGING else it.charging) }
    }

    /** A failing store must not take the ring link down; the next sync re-sends the day anyway. */
    private suspend fun persist(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            config.log("R1: health store failed: $e")
        }
    }

    private fun setLink(state: LinkState) = statusState.update { it.copy(link = state) }

    private fun diagnose(d: RingDiagnosis) = detailsState.update { it.copy(diagnosis = d) }

    companion object {
        /**
         * One background connect per attempt (autoConnect, so Android waits for the ring's adverts cheaply); a
         * window that runs out is followed by the next at once, so a connect is always pending. Only the command
         * channel is subscribed: whether Battery Level notifies is unverified.
         */
        val CONNECT_WINDOW: Duration = 30.seconds

        /**
         * Pause after a lost link or a connect that failed before its window ran out (refused, adapter off),
         * doubling up to [RECONNECT_MAX]. Ours. A quiet window gets no pause: the R1's idle timeout is unknown.
         */
        val RECONNECT_MIN: Duration = 5.seconds
        val RECONNECT_MAX: Duration = 1.minutes

        /** How long pairAuth waits for any answer before the ring counts as held. Ours, unverified on hardware. */
        val SESSION_TIMEOUT: Duration = 3.seconds

        private const val STATE_CHARGING = 1

        /** Retry of pairAuth while the ring does not answer. Ours. */
        val HELD_RETRY: Duration = 30.seconds

        /** Health sync and battery re-read while connected. Ours; the official app's cadence is unknown. */
        val SYNC_PERIOD: Duration = 30.minutes

        /**
         * Requested ATT MTU: the ring sends frames of up to 244 B (`G2_BLE_PROTOCOL.md` §11), which needs 247.
         * Unverified on hardware with this app; a refused request leaves fragments at the MTU in effect.
         */
        const val RING_MTU = 247

        private val CONNECT = ConnectOpts(
            attempts = 1, attemptTimeout = CONNECT_WINDOW, notify = setOf(R1Gatt.COMMAND_NOTIFY), mayBeRandomStatic = true,
        )

        /** v1 `ring.py`: firmware versions look like "2.2.0.0014". */
        private val FIRMWARE_STRING = Regex("""\d+\.\d+\.\d+\.\d+""")

        /** A day of activity is up to 432 records; emit suspends beyond this (nothing is dropped). */
        private const val RECORD_BUFFER = 512
        private const val SLEEP_BUFFER = 8
    }
}
