package net.prototux.nothingeven.cli.hwcheck

import kotlin.time.Duration
import kotlin.time.TimeSource
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkMetric

/** A link metric and when it arrived, counted from the start of the check. */
data class TimedMetric(val at: Duration, val metric: LinkMetric)

/** One lens state change as the driver logs it (`G2HostDelegate.onState`). */
data class Transition(val at: Duration, val lens: String, val from: String, val to: String, val reason: String?)

/**
 * Collects what the G2 driver reports during a check: metrics, state transitions (parsed from the driver log,
 * which carries the reason) and unknown frames by service and command (counted only: their payloads can hold
 * speech or notification text). The driver calls in from its link actor, so every access is synchronised.
 */
class LinkRecorder(
    private val start: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow(),
    private val echo: (String) -> Unit = {},
) {
    private val metrics = mutableListOf<TimedMetric>()
    private val transitions = mutableListOf<Transition>()
    private val unknown = mutableMapOf<String, Int>()

    fun elapsed(): Duration = start.elapsedNow()

    fun metric(m: LinkMetric) = synchronized(this) { metrics += TimedMetric(elapsed(), m) }

    /** The driver's log line; a state transition is kept, everything else only echoed. */
    fun log(line: String) {
        parseTransition(elapsed(), line)?.let { synchronized(this) { transitions += it } }
        echo(line)
    }

    val unknownLog: UnknownLog = object : UnknownLog {
        override suspend fun record(frame: UnknownFrame) {
            val key = "%02x".format(frame.channel) + (frame.command?.let { " cmd $it" } ?: "")
            synchronized(this@LinkRecorder) { unknown.merge(key, 1, Int::plus) }
        }
    }

    fun metrics(): List<TimedMetric> = synchronized(this) { metrics.toList() }

    fun transitions(): List<Transition> = synchronized(this) { transitions.toList() }

    fun unknownFrames(): Map<String, Int> = synchronized(this) { unknown.toSortedMap() }

    /** Recoveries since [since] (the hold's start), for the status lines. */
    fun recoveriesSince(since: Duration): Int =
        synchronized(this) { metrics.count { it.at >= since && it.metric is LinkMetric.Recovery } }

    companion object {
        /** `[Right] Connecting -> Negotiating: reason` (`G2HostDelegate.onState`). */
        private val TRANSITION = Regex("""^\[(\w+)] (\w+) -> (\w+)(?:: (.*))?$""")

        fun parseTransition(at: Duration, line: String): Transition? =
            TRANSITION.matchEntire(line)?.destructured?.let { (lens, from, to, reason) ->
                Transition(at, lens, from, to, reason.ifEmpty { null })
            }
    }
}
