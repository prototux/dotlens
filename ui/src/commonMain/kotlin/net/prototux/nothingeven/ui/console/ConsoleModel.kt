package net.prototux.nothingeven.ui.console

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.LogLine
import kotlin.time.Instant

data class UnknownFrameUi(val at: Instant, val channel: String, val command: String, val firmware: String, val size: Int, val hex: String)

data class ConsoleUi(
    val mode: BackendMode = BackendMode.Bluetooth,
    val links: List<Pair<String, LinkState?>> = emptyList(),
    /** Sorted by name. */
    val metrics: List<Pair<String, Int>> = emptyList(),
    /** Newest first. */
    val unknownFrames: List<UnknownFrameUi> = emptyList(),
    /** Newest first, at most [ConsoleModel.LOG_LINES]. */
    val log: List<LogLine> = emptyList(),
)

/** Link states, metric counts, unknown frames and the driver log, for debugging. */
class ConsoleModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val diagnostics = graph.diagnostics

    private val links = combine(graph.devices.glasses, graph.devices.ring) { g, r -> linkRows(g, r) }

    val state: StateFlow<ConsoleUi> =
        combine(graph.devices.mode, links, diagnostics.metrics, diagnostics.unknownFrames, diagnostics.log) { mode, l, m, u, log ->
            ConsoleUi(
                mode = mode,
                links = l,
                metrics = m.entries.sortedBy { it.key }.map { it.key to it.value },
                unknownFrames = u.asReversed().map(::frameUi),
                log = log.takeLast(LOG_LINES).asReversed(),
            )
        }.stateIn(scope, SharingStarted.Eagerly, ConsoleUi())

    fun clear() = diagnostics.clear()

    companion object {
        const val LOG_LINES = 300
        const val HEX_PREVIEW_BYTES = 64

        fun linkRows(g: GlassesStatus, ring: RingStatus?): List<Pair<String, LinkState?>> =
            Lens.entries.map { "${it.name} lens" to g.links[it] } + listOfNotNull(ring?.let { "Ring" to it.link })

        fun frameUi(f: UnknownFrame) = UnknownFrameUi(
            at = f.at,
            channel = hexByte(f.channel),
            command = f.command?.let(::hexByte) ?: "-",
            firmware = f.firmware ?: "?",
            size = f.raw.size,
            hex = hex(f.raw, HEX_PREVIEW_BYTES),
        )

        /** `0x1F` style for ids up to 0xFF, wider ids as they are (`0x5450`). */
        fun hexByte(v: Int): String = "0x" + v.toString(16).uppercase().padStart(2, '0')

        /** Space-separated bytes; an ellipsis marks a cut after [max] bytes. */
        fun hex(bytes: ByteArray, max: Int): String {
            val shown = bytes.take(max).joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            return if (bytes.size > max) "$shown …" else shown
        }
    }
}
