package net.prototux.nothingeven.core.device.surface

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/**
 * Frames per second over the last [window]: frames finished in the window divided by the window, or by the time
 * since the meter started while it has run for less than a window. A stalled surface therefore decays to 0
 * instead of showing its last rate. Not thread-safe: one caller (the [FrameScheduler] loop) owns it.
 */
class FpsMeter(private val timeSource: TimeSource.WithComparableMarks, private val window: Duration = DEFAULT_WINDOW) {
    init {
        require(window.isPositive()) { "window must be positive, was $window" }
    }

    private val started: ComparableTimeMark = timeSource.markNow()
    private val frames = ArrayDeque<ComparableTimeMark>()

    /** Counts one finished frame now. */
    fun frame() {
        val now = timeSource.markNow()
        frames.addLast(now)
        trim(now)
    }

    fun fps(): Double {
        val now = timeSource.markNow()
        trim(now)
        val span = minOf(window, now - started)
        if (!span.isPositive()) return 0.0
        return frames.size / span.toDouble(DurationUnit.SECONDS)
    }

    private fun trim(now: ComparableTimeMark) {
        while (frames.isNotEmpty() && now - frames.first() >= window) frames.removeFirst()
    }

    companion object {
        val DEFAULT_WINDOW: Duration = 5.seconds
    }
}
