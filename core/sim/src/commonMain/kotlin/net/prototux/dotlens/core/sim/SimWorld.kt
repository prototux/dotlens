package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.core.device.firmware.SimulatedRadio
import kotlin.time.TimeSource

/**
 * The simulated radio environment: peripherals ([GlassesSim], [RingSim]), the phones ([central]) and the
 * [faults] that act on them. Pass `backgroundScope` and `testScheduler.timeSource` in tests.
 */
class SimWorld(scope: CoroutineScope, timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    val env = SimEnv(scope, timeSource)
    val faults = FaultInjector(this)
    private val peripherals = mutableMapOf<BdAddr, SimPeripheral>()

    /** A new phone. Two centrals model the official app and ours competing for one device. */
    fun central(): SimBleCentral = SimBleCentral(this)

    internal fun register(p: SimPeripheral) {
        require(peripherals.put(p.addr, p) == null) { "two simulated devices at ${p.addr}" }
    }

    internal fun peripheral(addr: BdAddr): SimPeripheral? = peripherals[addr]

    internal fun adverts(): List<Advert> = peripherals.values.mapNotNull { it.advert() }
}

/** A [SimulatedRadio]: drivers on it flash the simulator only (`flashTargetOf`). */
class SimBleCentral internal constructor(internal val world: SimWorld) : BleCentral, SimulatedRadio {
    /** False models Bluetooth off or a denied permission: connects return `AdapterUnavailable`. */
    var adapterOn: Boolean = true

    /** Polls the world; each address is emitted once per collection (g2cc fix 18 contract). */
    override fun scan(filter: ScanFilter): Flow<Advert> = flow {
        val seen = mutableSetOf<BdAddr>()
        while (true) {
            val found = world.env.locked { world.adverts() }
            for (a in found) if (adapterOn && filter.matches(a) && seen.add(a.addr)) emit(a)
            delay(SimTimings.SCAN_POLL)
        }
    }

    override fun link(addr: BdAddr): SimGattLink = SimGattLink(addr, this)
}
