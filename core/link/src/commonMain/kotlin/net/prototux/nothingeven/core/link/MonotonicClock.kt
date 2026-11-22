package net.prototux.nothingeven.core.link

import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * A [Clock] that never jumps: wall time read once at creation, then advanced by a monotonic source.
 * The engine's watchdog and rate limits must not see NTP or user clock changes; tests pass a TestTimeSource.
 */
class MonotonicClock(
    private val origin: Instant = Clock.System.now(),
    source: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : Clock {
    private val start = source.markNow()

    override fun now(): Instant = origin + start.elapsedNow()
}
