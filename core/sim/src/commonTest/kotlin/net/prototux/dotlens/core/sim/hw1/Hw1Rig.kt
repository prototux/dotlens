package net.prototux.nothingeven.core.sim.hw1

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withTimeout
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
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The real G2 driver against the sim as it now models the glasses of hardware test 1 (fw 2.4.0.24): the left
 * lens's replies on the right link, sync_info announcements, the notification gates. Keeps logs and metrics.
 */
internal class Hw1Rig(
    val world: SimWorld,
    val glasses: GlassesSim,
    val driver: G2Driver,
    val logs: List<String>,
    val metrics: List<LinkMetric>,
) {
    fun unmatched(): List<LinkMetric.UnmatchedAck> = metrics.filterIsInstance<LinkMetric.UnmatchedAck>()

    companion object {
        val STEP = 60.seconds

        suspend fun TestScope.connected(config: GlassesSimConfig = GlassesSimConfig()): Hw1Rig {
            val world = SimWorld(backgroundScope, testScheduler.timeSource)
            val glasses = GlassesSim(world, config)
            val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
            val logs = mutableListOf<String>()
            val metrics = mutableListOf<LinkMetric>()
            val driverConfig = G2DriverConfig({ Duration.ZERO }, clock, clock, log = { logs += it }, metrics = { metrics += it })
            val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, driverConfig)
            backgroundScope.launch { driver.run() }
            withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
            return Hw1Rig(world, glasses, driver, logs, metrics)
        }

        private fun pairing(glasses: GlassesSim) = object : PairingStore {
            private val p = Pairing(
                GlassesModel.G2,
                mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
                pairedAt = Instant.fromEpochSeconds(1_700_000_000),
            )

            override suspend fun load(): Pairing = p
            override suspend fun save(pairing: Pairing) = Unit
            override suspend fun clear() = Unit
        }

        private val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
