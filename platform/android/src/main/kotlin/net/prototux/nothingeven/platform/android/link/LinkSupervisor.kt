package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.GlassesDriver
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Runs the glasses driver for the foreground service: keeps the CPU awake while the link needs its timers
 * ([wakeNeed], fix 11), reports a [LinkSummary] on every change, and restarts the driver after an
 * unexpected failure. The driver's own loop (G2Host) sleeps until `LinkEngine.nextDeadline()`.
 */
class LinkSupervisor(
    private val driver: GlassesDriver,
    private val wakeLock: CpuWakeLock,
    private val onSummary: (LinkSummary) -> Unit,
    private val log: (String) -> Unit = {},
    private val restartDelay: Duration = RESTART_DELAY,
    private val reconnectAwake: Duration = RECONNECT_AWAKE,
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    /** What runs the link: the driver alone, or the driver with the features that feed it. */
    private val body: suspend () -> Unit = { driver.run() },
) {
    /**
     * Returns when the driver has nothing to connect to (reported as [LinkPhase.NotPaired]); runs until
     * cancelled otherwise. The wake lock is released on every exit.
     */
    suspend fun run() {
        try {
            coroutineScope {
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) { watch() }
                runDriver()
                watcher.cancel()
            }
            onSummary(LinkSummary(LinkPhase.NotPaired))
        } finally {
            wakeLock.release()
        }
    }

    private suspend fun runDriver() {
        while (true) {
            try {
                body()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("glasses driver failed, restarting in $restartDelay: $e")
                onSummary(LinkSummary(LinkPhase.Failed, e.message ?: e::class.simpleName))
                sleep(restartDelay)
            }
        }
    }

    private suspend fun watch(): Unit = coroutineScope {
        var last: LinkSummary? = null
        // The budget of the current all-down stretch; it stays spent until a lens comes up or the link stops.
        var budget: Job? = null
        driver.status.map { it.links }.distinctUntilChanged().collect { links ->
            val need = wakeNeed(links)
            if (need != WakeNeed.Bounded) {
                budget?.cancel()
                budget = null
            }
            when (need) {
                WakeNeed.Held -> wakeLock.acquire()
                WakeNeed.None -> wakeLock.release()
                WakeNeed.Bounded -> if (budget == null) {
                    wakeLock.acquire()
                    budget = launch {
                        sleep(reconnectAwake)
                        log("no lens up for $reconnectAwake: wake lock released until one is")
                        wakeLock.release()
                    }
                }
            }
            val summary = LinkSummary.of(links)
            if (summary != last) onSummary(summary)
            last = summary
        }
    }

    companion object {
        /** Ours: long enough not to spin on a persistent bug, short enough to be invisible after a glitch. */
        val RESTART_DELAY: Duration = 10.seconds

        /**
         * Ours, unverified on hardware: about four reconnect cycles (10 s rate limit + 20 s attempt), enough for
         * a short dropout. After it, retries run when the phone wakes for another reason (decision I32).
         */
        val RECONNECT_AWAKE: Duration = 2.minutes
    }
}
