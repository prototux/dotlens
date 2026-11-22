package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.HeartbeatBeat
import net.prototux.nothingeven.core.link.HeartbeatPlan
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

/**
 * Fire times of a [HeartbeatPlan] (g2cc fix 17). Every beat sits on a fixed grid, `anchor + offset + k * period`,
 * shared by all links, so the L→R stagger survives links becoming ready at different times. A late host
 * (Doze gaps of 13-28 s, fix 11) gets one beat per due beat, then the next grid slot: never a catch-up burst.
 */
internal class HeartbeatSchedule(private val plan: HeartbeatPlan) {
    /** Plan index → next fire time, for armed beats only. */
    private val next = HashMap<Int, Instant>()

    /** Arms [link]'s beats active in [mode] and disarms the others; armed beats keep their slot. */
    fun arm(link: LinkId, mode: LinkMode, anchor: Instant, now: Instant) {
        forBeatsOf(link) { i, beat ->
            if (!beat.activeIn(mode)) {
                next.remove(i)
            } else if (i !in next) {
                next[i] = slot(beat, anchor, now, strictlyAfter = false)
            }
        }
    }

    fun disarm(link: LinkId) {
        forBeatsOf(link) { i, _ -> next.remove(i) }
    }

    fun fire(link: LinkId, anchor: Instant, now: Instant, out: MutableList<LinkOutput>) {
        forBeatsOf(link) { i, beat ->
            val at = next[i]
            if (at != null && at <= now) {
                out += LinkOutput.Heartbeat(link, beat.kind)
                next[i] = slot(beat, anchor, now, strictlyAfter = true)
            }
        }
    }

    fun nextFor(link: LinkId): Instant? =
        plan.beats.indices.filter { plan.beats[it].link == link }.mapNotNull { next[it] }.minOrNull()

    private inline fun forBeatsOf(link: LinkId, action: (Int, HeartbeatBeat) -> Unit) {
        plan.beats.forEachIndexed { i, beat -> if (beat.link == link) action(i, beat) }
    }

    private fun slot(beat: HeartbeatBeat, anchor: Instant, now: Instant, strictlyAfter: Boolean): Instant {
        val base = anchor + beat.offset
        if (now < base) return base
        val elapsed = (now - base).inWholeNanoseconds
        val period = beat.period.inWholeNanoseconds
        val k = if (strictlyAfter) elapsed / period + 1 else (elapsed + period - 1) / period
        return base + (period * k).nanoseconds
    }
}
