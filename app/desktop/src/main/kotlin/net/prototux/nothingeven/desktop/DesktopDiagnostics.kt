package net.prototux.nothingeven.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.ui.graph.Diagnostics
import net.prototux.nothingeven.ui.graph.LogLine
import kotlin.time.Clock

/**
 * Collects the driver log, link metrics and unknown frames for the Console screen. Thread-safe: the
 * driver logs from its own coroutines.
 *
 * Metrics are counted from the driver's `metric <LinkMetric>` log lines, because :core:device has no
 * metrics flow yet (P1 interface request "GlassesDriver.metrics"); replace this when it lands.
 */
internal class DesktopDiagnostics(
    private val clock: Clock = Clock.System,
    private val echo: ((String) -> Unit)? = null,
) : Diagnostics, UnknownLog {
    private val lines = MutableStateFlow<List<LogLine>>(emptyList())
    private val counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val frames = MutableStateFlow<List<UnknownFrame>>(emptyList())

    override val log: StateFlow<List<LogLine>> = lines.asStateFlow()
    override val metrics: StateFlow<Map<String, Int>> = counts.asStateFlow()
    override val unknownFrames: StateFlow<List<UnknownFrame>> = frames.asStateFlow()

    fun append(text: String) {
        echo?.invoke(text)
        lines.update { (it + LogLine(clock.now(), text)).takeLast(MAX_LINES) }
        metricName(text)?.let { name -> counts.update { it + (name to (it[name] ?: 0) + 1) } }
    }

    override suspend fun record(frame: UnknownFrame) {
        frames.update { (it + frame).takeLast(MAX_FRAMES) }
    }

    override fun clear() {
        lines.value = emptyList()
        counts.value = emptyMap()
        frames.value = emptyList()
    }

    companion object {
        const val MAX_LINES = 500
        const val MAX_FRAMES = 200
        private const val METRIC_PREFIX = "metric "

        /** `metric BadTick(link=R, consecutive=2)` -> `BadTick` (the data class name G2HostDelegate logs). */
        fun metricName(line: String): String? {
            if (!line.startsWith(METRIC_PREFIX)) return null
            return line.removePrefix(METRIC_PREFIX).takeWhile { it.isLetterOrDigit() }.ifEmpty { null }
        }
    }
}
