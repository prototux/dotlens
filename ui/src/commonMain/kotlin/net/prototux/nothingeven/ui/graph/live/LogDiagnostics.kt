package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.ui.graph.Diagnostics
import net.prototux.nothingeven.ui.graph.LogLine
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Collects the driver log, link metrics and unknown frames for the Console screen, and holds the opt-in
 * [frameTrace]. Thread-safe: the driver logs from its own coroutines.
 *
 * Metrics are counted from the driver's `metric <LinkMetric>` log lines, because :core:device has no
 * metrics flow yet (P1 interface request "GlassesDriver.metrics"); replace this when it lands. The frequent ones
 * ([QUIET]: one per ack, per watchdog tick) are counted but only the first of each kind per [SUMMARY_EVERY] is kept
 * as a line, then one summary line: on hardware test 1 they filled 500 lines in four minutes and pushed out the
 * evidence. They stay complete in link-metrics.jsonl.
 */
class LogDiagnostics(
    private val clock: Clock = Clock.System,
    private val echo: ((String) -> Unit)? = null,
) : Diagnostics, UnknownLog {
    private val lines = MutableStateFlow<List<LogLine>>(emptyList())
    private val counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val frames = MutableStateFlow<List<UnknownFrame>>(emptyList())
    private val quiet = MutableStateFlow(QuietWindow())

    override val log: StateFlow<List<LogLine>> = lines.asStateFlow()
    override val metrics: StateFlow<Map<String, Int>> = counts.asStateFlow()
    override val unknownFrames: StateFlow<List<UnknownFrame>> = frames.asStateFlow()

    /** Off by default; the Console's switch turns it on for this run only. */
    val frameTrace = FrameTraceBuffer()

    override val frameTraceOn: StateFlow<Boolean> get() = frameTrace.isOn

    override fun setFrameTrace(on: Boolean) = frameTrace.set(on)

    fun append(text: String) {
        echo?.invoke(text)
        val now = clock.now()
        val name = metricName(text)
        name?.let { n -> counts.update { it + (n to (it[n] ?: 0) + 1) } }
        val step = quiet.updateAndGet { it.next(name, now) }
        step.summary?.let { add(LogLine(now, it)) }
        if (step.keep) add(LogLine(now, text))
    }

    private fun add(line: LogLine) = lines.update { (it + line).takeLast(MAX_LINES) }

    override suspend fun record(frame: UnknownFrame) {
        frames.update { (it + frame).takeLast(MAX_FRAMES) }
    }

    override fun clear() {
        lines.value = emptyList()
        counts.value = emptyMap()
        frames.value = emptyList()
        quiet.value = QuietWindow()
        frameTrace.clear()
    }

    /** Which [QUIET] metric lines were already kept in this window and how many were not; [keep] and [summary] say what to do now. */
    private data class QuietWindow(
        val start: Instant? = null,
        val seen: Set<String> = emptySet(),
        val dropped: Map<String, Int> = emptyMap(),
        val keep: Boolean = true,
        val summary: String? = null,
    ) {
        fun next(metric: String?, now: Instant): QuietWindow {
            val expired = start != null && now - start >= SUMMARY_EVERY
            val summary = if (expired && dropped.isNotEmpty()) summaryOf(dropped, now - start) else null
            val base = if (start == null || expired) QuietWindow(start = now) else copy(summary = null)
            if (metric == null || metric !in QUIET) return base.copy(keep = true, summary = summary)
            return if (metric !in base.seen) {
                base.copy(seen = base.seen + metric, keep = true, summary = summary)
            } else {
                base.copy(dropped = base.dropped + (metric to (base.dropped[metric] ?: 0) + 1), keep = false, summary = summary)
            }
        }

        private fun summaryOf(dropped: Map<String, Int>, span: Duration): String =
            "metrics not logged one by one in the last ${span.inWholeSeconds} s (all are in link-metrics.jsonl): " +
                dropped.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value}" }
    }

    companion object {
        const val MAX_LINES = 5000
        const val MAX_FRAMES = 200
        private const val METRIC_PREFIX = "metric "

        /** Logged once per window, then counted: they come with every ack and every watchdog tick. */
        val QUIET = setOf("AckLatency", "BadTick", "UnmatchedAck")
        val SUMMARY_EVERY: Duration = 60.seconds

        /** `metric BadTick(link=R, consecutive=2)` -> `BadTick` (the data class name G2HostDelegate logs). */
        fun metricName(line: String): String? {
            if (!line.startsWith(METRIC_PREFIX)) return null
            return line.removePrefix(METRIC_PREFIX).takeWhile { it.isLetterOrDigit() }.ifEmpty { null }
        }
    }
}
