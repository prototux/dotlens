package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.delay
import kotlin.time.Duration

/**
 * A phone-side sleep that Doze can stretch: hand [sleep] to the driver loop that waits for
 * `LinkEngine.nextDeadline()` and inject [FaultInjector.doze] to reproduce late heartbeats (fix 11).
 * Behaviour per the expectbugs report §2 fix 11: a timer due inside a Doze window fires when it ends.
 */
class DozeTimer(private val world: SimWorld) {
    suspend fun sleep(duration: Duration) {
        delay(duration)
        while (true) {
            val wait = world.env.locked { if (world.faults.dozing()) world.faults.dozeUntil - world.env.now() else null }
                ?: return
            delay(wait)
        }
    }
}
