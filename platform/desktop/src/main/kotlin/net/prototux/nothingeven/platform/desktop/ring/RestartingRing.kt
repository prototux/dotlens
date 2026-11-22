package net.prototux.nothingeven.platform.desktop.ring

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import net.prototux.nothingeven.core.device.RingDriver
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * [ring], run again after it fails: [RESTART_MIN] doubling up to [RESTART_MAX], back to [RESTART_MIN] after a
 * run that lasted [RESTART_MAX] or longer. On the desktop the ring runs inside the glasses session, where a
 * crash used to leave it offline until the next session (P3 review); Android's `LinkSupervisor` restarts it
 * itself. A return (no ring paired) ends [run]; cancellation passes through.
 */
class RestartingRing(
    private val ring: RingDriver,
    private val log: (String) -> Unit = {},
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : RingDriver by ring {
    override suspend fun run() {
        var pause = RESTART_MIN
        while (true) {
            val started = timeSource.markNow()
            try {
                ring.run()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (started.elapsedNow() >= RESTART_MAX) pause = RESTART_MIN
                log("ring driver failed, restarting in $pause: ${e.message ?: e::class.simpleName}")
                sleep(pause)
                pause = (pause * 2).coerceAtMost(RESTART_MAX)
            }
        }
    }

    companion object {
        /** Ours: as soon as a glitch has passed, without spinning on a persistent bug. */
        val RESTART_MIN: Duration = 5.seconds
        val RESTART_MAX: Duration = 5.minutes
    }
}
