package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Time, timers and the shared timeline of one simulated world.
 *
 * Tests pass `backgroundScope` and `testScheduler.timeSource` so every latency and fault runs in virtual
 * time. All sim state is guarded by one non-reentrant lock: public suspend entry points take it, internal
 * code never does, and nothing suspends while holding it (events are handed over with `tryEmit`).
 */
class SimEnv(
    private val scope: CoroutineScope,
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) {
    private val start = timeSource.markNow()
    private val lock = Mutex()
    private val records = mutableListOf<SimRecord>()

    /** Time since the world was created. */
    fun now(): Duration = start.elapsedNow()

    /** Everything that happened, in order: frames received, replies, drops, faults, scenario steps. */
    suspend fun log(): List<SimRecord> = locked { records.toList() }

    internal fun record(r: SimRecord) {
        records += r
    }

    internal suspend fun <T> locked(block: () -> T): T = lock.withLock { block() }

    /** Runs [block] under the lock after [delay]; the returned job cancels it. */
    internal fun after(delay: Duration, block: () -> Unit): Job = scope.launch {
        delay(delay)
        locked(block)
    }
}
