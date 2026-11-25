package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.delay
import kotlin.time.Duration

/**
 * A script of steps over virtual time, e.g.
 * ```
 * scenario {
 *     at(5.seconds, "wedge") { world.faults.wedgeKeepaliveAcks(glasses) }
 *     after(30.seconds, "unwedge") { world.faults.wedgeKeepaliveAcks(glasses, false) }
 * }.run(world)
 * ```
 * Times are offsets from [Scenario.run]; steps with the same time run in declaration order.
 */
fun scenario(build: ScenarioBuilder.() -> Unit): Scenario = Scenario(ScenarioBuilder().apply(build).steps())

class ScenarioBuilder internal constructor() {
    private val steps = mutableListOf<Scenario.Step>()
    private var cursor = Duration.ZERO

    /** A step at an absolute offset; later [after] calls count from here. */
    fun at(time: Duration, label: String = "step ${steps.size + 1}", action: suspend () -> Unit) {
        require(!time.isNegative()) { "step time must not be negative, was $time" }
        cursor = time
        steps += Scenario.Step(time, label, action)
    }

    /** A step [delay] after the previous one. */
    fun after(delay: Duration, label: String = "step ${steps.size + 1}", action: suspend () -> Unit) =
        at(cursor + delay, label, action)

    internal fun steps(): List<Scenario.Step> = steps.sortedBy { it.time } // stable: ties keep declaration order
}

class Scenario internal constructor(val steps: List<Step>) {
    class Step(val time: Duration, val label: String, val action: suspend () -> Unit)

    /** Runs every step at its time and logs it as a [SimRecord.Note]; returns when the last step is done. */
    suspend fun run(world: SimWorld) {
        val start = world.env.now()
        for (step in steps) {
            val wait = start + step.time - world.env.now()
            if (wait.isPositive()) delay(wait)
            world.env.locked { world.env.record(SimRecord.Note(world.env.now(), null, "scenario: ${step.label}")) }
            step.action()
        }
    }
}
