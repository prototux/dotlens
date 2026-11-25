package net.prototux.nothingeven.core.features.notifications

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource

/** Sliding window: at most `burst` sends in any `window`. Monotonic time, so clock changes do not matter. */
internal class BurstLimiter(private val time: TimeSource.WithComparableMarks) {
    private val sent = ArrayDeque<ComparableTimeMark>()

    /** How long until the next send may go; [Duration.ZERO] when it may go now. */
    fun waitTime(burst: Int, window: Duration): Duration {
        while (sent.isNotEmpty() && sent.first().elapsedNow() >= window) sent.removeFirst()
        // A smaller burst after a config change: only the newest `burst` sends count.
        while (sent.size > burst) sent.removeFirst()
        return if (sent.size < burst) Duration.ZERO else window - sent.first().elapsedNow()
    }

    fun record() {
        sent.addLast(time.markNow())
    }
}
