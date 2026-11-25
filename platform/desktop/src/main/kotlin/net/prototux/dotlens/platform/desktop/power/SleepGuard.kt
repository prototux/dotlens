package net.prototux.nothingeven.platform.desktop.power

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Suspend handling for the desktop link (decision I22): a logind `delay` lock while [run] runs; on
 * PrepareForSleep(true) it runs `beforeSleep` (a clean disconnect) for at most [budget] and then drops the lock
 * so the machine suspends; on PrepareForSleep(false) it takes the lock again and runs `afterResume`
 * (reconnect). It never blocks idle or suspend. The inhibitor calls are blocking D-Bus calls: run it on an
 * IO dispatcher.
 */
class SleepGuard internal constructor(
    private val inhibitor: SleepInhibitor,
    private val prepareForSleep: Flow<Boolean>,
    private val budget: Duration = DISCONNECT_BUDGET,
    private val log: (String) -> Unit = {},
) {
    /** Runs until cancelled, or returns at once (logged) when logind cannot be reached; the lock is always released. */
    suspend fun run(beforeSleep: suspend () -> Unit, afterResume: suspend () -> Unit) {
        try {
            inhibitor.acquire(WHY)
            prepareForSleep.collect { sleeping ->
                if (sleeping) {
                    if (withTimeoutOrNull(budget) { beforeSleep() } == null) log("sleep: disconnect took over $budget")
                    inhibitor.release()
                } else {
                    inhibitor.acquire(WHY)
                    afterResume()
                }
            }
        } catch (e: InhibitException) {
            log("sleep: ${e.message}; suspends are not announced to the link")
        } finally {
            inhibitor.release()
        }
    }

    companion object {
        private const val WHY = "Disconnect the glasses cleanly before sleep"

        /** logind's default InhibitDelayMaxSec is 5 s (logind.conf(5)); ours keeps a margin. Unverified on hardware. */
        val DISCONNECT_BUDGET: Duration = 3.seconds

        fun logind(log: (String) -> Unit = {}): SleepGuard =
            SleepGuard(SleepInhibitor.logind(), logindPrepareForSleep(), log = log)
    }
}
