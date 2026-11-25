package net.prototux.nothingeven.cli.hwcheck

import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Step names, in the order the check runs them. */
object Steps {
    const val BLUETOOTH = "bluetooth"
    const val GLASSES = "glasses"
    const val CONNECT = "connect"
    const val ALLOW_LIST = "notification allow-list"
    const val NOTIFICATION = "notification"
    const val CALENDAR = "calendar"
    const val HOLD = "hold"
    const val NOTIFICATION_AFTER = "notification after the hold"

    val ALL = listOf(BLUETOOTH, GLASSES, CONNECT, ALLOW_LIST, NOTIFICATION, CALENDAR, HOLD, NOTIFICATION_AFTER)
}

object Verdict {
    /** PLAN P1 exit: a recovery after going out of range must complete in under 15 s without a rescan. */
    val MAX_RECONNECT: Duration = 15.seconds

    /**
     * Fail when any step failed; Incomplete when none failed but a step was skipped or never reached; else
     * Pass. The reasons name each failed, skipped or missing step in plain words.
     */
    fun of(steps: List<StepResult>): Pair<CheckResult, List<String>> {
        val byName = steps.associateBy { it.name }
        val failed = steps.filter { it.outcome == StepOutcome.Failed }.map { "${it.name}: ${it.detail ?: "failed"}" }
        val skipped = steps.filter { it.outcome == StepOutcome.Skipped }.map { "${it.name}: skipped" }
        val missing = Steps.ALL.filter { it !in byName }.map { "$it: not reached" }
        val result = when {
            failed.isNotEmpty() -> CheckResult.Fail
            skipped.isNotEmpty() || missing.isNotEmpty() -> CheckResult.Incomplete
            else -> CheckResult.Pass
        }
        return result to failed + skipped + missing
    }

    /**
     * The hold step: the link must stay up for [planned] ([held] is shorter only when a lens hit Error), end
     * with every lens Ready, reconnect in under [MAX_RECONNECT], and, unless the wearer planned a walk out of
     * range ([walkTest]), see no recovery at all.
     */
    fun hold(
        at: Duration,
        planned: Duration,
        held: Duration,
        recoveries: Int,
        reconnects: List<Duration>,
        walkTest: Boolean,
        endStates: Map<String, String>,
    ): StepResult {
        val problems = buildList {
            if (held < planned) add("stopped after ${clock(held)} of ${clock(planned)}: a lens went to Error")
            if (!walkTest && recoveries > 0) add("$recoveries unplanned ${if (recoveries == 1) "recovery" else "recoveries"}")
            reconnects.filter { it >= MAX_RECONNECT }.forEach { add("a reconnect took ${secs(it)} (limit ${secs(MAX_RECONNECT)})") }
            val notReady = endStates.filterValues { it != "Ready" }
            if (notReady.isNotEmpty()) add("at the end: " + notReady.entries.joinToString { "${it.key} ${it.value}" })
        }
        val longest = reconnects.maxOrNull()?.let { ", longest reconnect ${secs(it)}" }.orEmpty()
        val facts = "held ${clock(held)}, $recoveries ${if (recoveries == 1) "recovery" else "recoveries"}$longest"
        return if (problems.isEmpty()) StepResult(Steps.HOLD, StepOutcome.Ok, at, facts)
        else StepResult(Steps.HOLD, StepOutcome.Failed, at, problems.joinToString("; ") + " ($facts)")
    }

    /** `mm:ss`. */
    fun clock(d: Duration): String = "%d:%02d".format(d.inWholeMinutes, d.inWholeSeconds % 60)

    /** Locale.ROOT: the report and the terminal read `2.5 s` whatever the desktop's language. */
    private fun secs(d: Duration): String = String.format(Locale.ROOT, "%.1f s", d.inWholeMilliseconds / 1000.0)
}
