package net.prototux.nothingeven.device.g2.link

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.ReviveStep

sealed interface StepOutcome {
    data object Passed : StepOutcome

    /** Nothing to do on this lens or nothing cached to re-send; not a failure. */
    data class Skipped(val reason: String) : StepOutcome

    data class Failed(val detail: String) : StepOutcome
}

/** One step on one lens. A plain suspend function type: suspend members in `fun interface`s are avoided. */
typealias StepAction = suspend (lens: Lens) -> StepOutcome

/** Runs a [ReviveStep] list on one lens and aborts at the first failure (g2cc fix 10). */
class StepRunner(private val actions: Map<ReviveStep, StepAction>, private val log: (String) -> Unit) {
    /** The first step that failed, or null when every step passed or was skipped. */
    suspend fun run(lens: Lens, steps: List<ReviveStep>): ReviveStep? {
        for (step in steps) {
            val action = actions[step]
            if (action == null) {
                log("[$lens] step ${step.name}: no action registered")
                return step
            }
            when (val outcome = action(lens)) {
                StepOutcome.Passed -> {}
                is StepOutcome.Skipped -> log("[$lens] step ${step.name} skipped: ${outcome.reason}")
                is StepOutcome.Failed -> {
                    log("[$lens] step ${step.name} failed: ${outcome.detail}")
                    return step
                }
            }
        }
        return null
    }
}
