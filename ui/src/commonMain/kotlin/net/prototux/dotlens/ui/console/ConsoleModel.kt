package net.prototux.nothingeven.ui.console

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.LogLine
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SimulatorControls
import kotlin.time.Clock
import kotlin.time.Instant

data class UnknownFrameUi(val at: Instant, val channel: String, val command: String, val firmware: String, val size: Int, val hex: String)

/** One decoded event from the glasses, as received. */
data class InputEventUi(val at: Instant, val text: String)

data class ConsoleUi(
    val mode: BackendMode = BackendMode.Bluetooth,
    val links: List<Pair<String, LinkState?>> = emptyList(),
    /** Sorted by name. */
    val metrics: List<Pair<String, Int>> = emptyList(),
    /** Newest first. */
    val unknownFrames: List<UnknownFrameUi> = emptyList(),
    /** Newest first, at most [ConsoleModel.LOG_LINES]. */
    val log: List<LogLine> = emptyList(),
    /** Decoded forwarded input, wear and assistant triggers since the app started; newest first. */
    val input: List<InputEventUi> = emptyList(),
    /** The simulator controls apply: this build has them and the backend is the simulator. */
    val simulator: Boolean = false,
    /** This build can write the D43 debug bundle. */
    val debugBundle: Boolean = false,
    /** The opt-in frame trace is on (this run only). */
    val frameTrace: Boolean = false,
    /** Why the backend cannot run (Bluetooth off, BlueZ missing), or null. */
    val backendError: String? = null,
    val actions: ActionStatus = ActionStatus(),
)

/**
 * Link states, metric counts, unknown frames, the driver log and the decoded input stream, for debugging; in
 * simulator mode also the simulated wearer's controls. Input is collected from construction on, so events
 * that arrive while another screen is shown are listed too.
 */
class ConsoleModel(private val graph: AppGraph, scope: CoroutineScope, private val clock: Clock = Clock.System) {
    private val diagnostics = graph.diagnostics
    private val actions = ActionTracker(scope)
    private val input = MutableStateFlow<List<InputEventUi>>(emptyList())

    private val links = combine(graph.devices.glasses, graph.devices.ring) { g, r -> linkRows(g, r) }

    private val modeAndError = combine(graph.devices.mode, graph.devices.backendError) { m, e -> m to e }

    private val base =
        combine(modeAndError, links, diagnostics.metrics, diagnostics.unknownFrames, diagnostics.log) { (mode, error), l, m, u, log ->
            ConsoleUi(
                mode = mode,
                links = l,
                metrics = m.entries.sortedBy { it.key }.map { it.key to it.value },
                unknownFrames = u.asReversed().map(::frameUi),
                log = log.takeLast(LOG_LINES).asReversed(),
                simulator = graph.simulator != null && mode == BackendMode.Simulator,
                debugBundle = graph.debugBundle != null,
                backendError = error,
            )
        }

    val state: StateFlow<ConsoleUi> =
        combine(base, input, actions.status, diagnostics.frameTraceOn) { ui, events, a, trace ->
            ui.copy(input = events, actions = a, frameTrace = trace)
        }
            .stateIn(scope, SharingStarted.Eagerly, ConsoleUi())

    init {
        scope.launch {
            graph.devices.events.collect { e ->
                val text = describe(e) ?: return@collect
                input.update { (listOf(InputEventUi(clock.now(), text)) + it).take(INPUT_EVENTS) }
            }
        }
    }

    /** Clears the diagnostics and the input list. */
    fun clear() {
        diagnostics.clear()
        input.value = emptyList()
    }

    fun simulateInput(event: ForwardedInput, source: InputSource? = null) =
        simulate("Simulated ${describeInput(event)}") { it.input(event, source) }

    fun simulateWorn(worn: Boolean) = simulate(if (worn) "Simulated put on" else "Simulated take off") { it.setWorn(worn) }

    fun simulateGlassesBattery(level: Int) = simulate("Simulated glasses battery") { it.setGlassesBattery(level) }

    fun simulateRingBattery(level: Int) = simulate("Simulated ring battery") { it.setRingBattery(level) }

    fun simulateRingMotion() = simulate("Simulated ring motion") { it.wakeRing() }

    /** Writes the D43 bundle (link metrics, unknown frames, logs, versions; never a secret) where the platform says. */
    fun exportDebugBundle() {
        val bundle = graph.debugBundle
        if (bundle == null) actions.report(EXPORT, Outcome.Unsupported("this version cannot write a debug bundle")) else actions.run(EXPORT) { bundle.export() }
    }

    /** Off drops what the trace held; it is off again after a restart. */
    fun setFrameTrace(on: Boolean) = diagnostics.setFrameTrace(on)

    fun dismissNotice() = actions.dismiss()

    private fun simulate(name: String, block: suspend (SimulatorControls) -> Outcome) {
        val sim = graph.simulator
        if (sim == null) actions.report(name, Outcome.Unsupported("this version has no simulator")) else actions.run(name) { block(sim) }
    }

    companion object {
        const val EXPORT = "Export debug bundle"
        const val LOG_LINES = 300
        const val INPUT_EVENTS = 100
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

        /** A line for the input list; null for what is not input (unknown frames have their own list). */
        fun describe(e: GlassesEvent): String? = when (e) {
            is ForwardedInput -> describeInput(e)
            is GlassesEvent.Wear -> if (e.on) "Wear: put on" else "Wear: taken off"
            is AiTrigger -> "Assistant trigger: ${e.kind}" + (e.source?.let { " from $it" } ?: "")
            else -> null
        }

        fun describeInput(e: ForwardedInput): String = when (e) {
            ForwardedInput.Click -> "Click"
            ForwardedInput.DoubleClick -> "Double click"
            ForwardedInput.ScrollTop -> "Scroll to top"
            ForwardedInput.ScrollBottom -> "Scroll to bottom"
            ForwardedInput.FgEnter -> "Foreground enter"
            ForwardedInput.FgExit -> "Foreground exit"
            ForwardedInput.SystemExit -> "System exit"
            is ForwardedInput.ListSelect -> "List select: container ${e.container}, item ${e.index}"
            is ForwardedInput.TextEvent -> "Text event: container ${e.container}, ${e.gesture}"
            is ForwardedInput.Other -> "Unmapped input event ${e.code}"
            else -> e.toString()
        }

        /** `0x1F` style for ids up to 0xFF, wider ids as they are (`0x5450`). */
        fun hexByte(v: Int): String = "0x" + v.toString(16).uppercase().padStart(2, '0')

        /** Space-separated bytes; an ellipsis marks a cut after [max] bytes. */
        fun hex(bytes: ByteArray, max: Int): String {
            val shown = bytes.take(max).joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            return if (bytes.size > max) "$shown …" else shown
        }
    }
}
