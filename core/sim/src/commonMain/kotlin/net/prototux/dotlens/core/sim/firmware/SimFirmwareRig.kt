package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.GlassesSimConfig
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Throw-away simulated G2 glasses and R1 ring with the real drivers on the simulator's radio, for one firmware
 * rehearsal: the app's "Try it on the simulator" and `ne sim-firmware`. Nothing here can reach a real device:
 * the drivers use [SimWorld.central] only, a `SimulatedRadio`, so the glasses' OTA port targets the simulator
 * (`flashTargetOf`), and the ring's engine is [RingDfuSim]. Each rig starts from fresh devices on the versions of
 * [glassesConfig]; [close] stops it.
 */
class SimFirmwareRig(
    parent: CoroutineScope,
    glassesConfig: GlassesSimConfig = GlassesSimConfig(),
    /** Feeds the firmware feature's link-quality check (`LinkQualityMonitor.record`). */
    metrics: (LinkMetric) -> Unit = {},
    private val log: (String) -> Unit = {},
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : AutoCloseable {
    private val scope = CoroutineScope(parent.coroutineContext + Job(parent.coroutineContext[Job]))

    val world = SimWorld(scope, timeSource)
    val glasses = GlassesSim(world, glassesConfig)
    val ring = RingSim(world)
    val ringDfu = RingDfuSim(ring)

    private val pairing = FixedPairing(Pairing(GlassesModel.G2, mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr), ring.addr, Clock.System.now()))
    private val clock = MonotonicClock(Clock.System.now(), timeSource)

    val g2 = G2Driver(world.central(), pairing, QuietUnknownLog, G2DriverConfig({ Duration.ZERO }, clock, metrics = metrics, log = log))
    val r1 = R1Driver(world.central(), pairing, RingHealthStore.NONE, R1DriverConfig(log = log, timeSource = timeSource))

    private var started = false

    /** Starts both drivers and waits until both lenses and the ring are ready; false when they are not within [timeout]. */
    suspend fun connect(timeout: Duration = CONNECT_TIMEOUT): Boolean {
        if (!started) {
            started = true
            scope.launch { g2.run() }
            scope.launch { r1.run() }
        }
        return withTimeoutOrNull(timeout) {
            g2.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } && s.battery.isNotEmpty() }
            r1.status.first { it.link == LinkState.Ready && it.battery != null }
        } != null
    }

    override fun close() {
        scope.cancel()
    }

    private class FixedPairing(private val p: Pairing) : PairingStore {
        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private object QuietUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) = Unit
    }

    companion object {
        /** Both drivers' first connect on the simulator, with margin. */
        val CONNECT_TIMEOUT: Duration = 30.seconds
    }
}
