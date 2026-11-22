package net.prototux.nothingeven.core.link

import kotlin.time.Instant

/**
 * Sans-IO link state machine, generic over devices: a pure function of inputs and time, no threads, no IO.
 * The host (driver) feeds [LinkInput]s with the current time from a [MonotonicClock] and executes the
 * returned [LinkOutput]s in order. Not thread-safe: call from one coroutine.
 */
class LinkEngine(
    val policy: LinkPolicy,
    val heartbeat: HeartbeatPlan,
    val probe: ProbePlan,
) {
    fun handle(input: LinkInput, now: Instant): List<LinkOutput> = TODO("LinkEngine is written in P1")

    /** [LinkState.Idle] for a link the engine was never started with. */
    fun state(link: LinkId): LinkState = TODO("LinkEngine is written in P1")

    /** When the host must send [LinkInput.Tick] at the latest; null when nothing is scheduled. */
    fun nextDeadline(): Instant? = TODO("LinkEngine is written in P1")
}
