package net.prototux.nothingeven.core.sim.evenai

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import kotlin.test.assertNotNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The real G2 driver on the sim, both lenses up, in virtual time. */
internal class EvenAiRig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver, val clock: MonotonicClock) {
    val port: EvenAiPort get() = assertNotNull(driver.port(EvenAiPort))
    val ai: EvenAiSim get() = glasses.evenAi

    companion object {
        /** Virtual time; generous because the engine paces init and ack-gated frames. */
        val STEP = 60.seconds

        suspend fun TestScope.connected(schema: EvenAiSchema = EvenAiSchema.V241): EvenAiRig {
            val world = SimWorld(backgroundScope, testScheduler.timeSource)
            val glasses = GlassesSim(world)
            glasses.evenAi.speak(schema)
            val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
            val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
            backgroundScope.launch { driver.run() }
            withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
            return EvenAiRig(world, glasses, driver, clock)
        }

        fun pairing(glasses: GlassesSim) = object : PairingStore {
            private val p = Pairing(
                GlassesModel.G2,
                mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
                pairedAt = Instant.fromEpochSeconds(1_700_000_000),
            )

            override suspend fun load(): Pairing = p
            override suspend fun save(pairing: Pairing) = Unit
            override suspend fun clear() = Unit
        }

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
