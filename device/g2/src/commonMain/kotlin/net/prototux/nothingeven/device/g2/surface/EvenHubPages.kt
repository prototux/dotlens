package net.prototux.nothingeven.device.g2.surface

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.HubMessages
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport

/** What the inbound router needs to know about a phone-drawn page: whether one is up, and that it ended. */
interface HubPageState {
    val pageUp: Boolean

    /** The glasses closed the page or another app took the display. */
    fun pageClosed()

    companion object {
        val NONE: HubPageState = object : HubPageState {
            override val pageUp = false

            override fun pageClosed() = Unit
        }
    }
}

/**
 * The G2's one EvenHub page slot for [EvenHubSurface]s: at most one is open, and opening another closes the old
 * one first. While a page is up the link runs in Hub mode (acked keepalive every 5 s, text re-push as the probe);
 * [reviveLayout] puts the page back after a reconnect.
 */
class EvenHubPages(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val events: Flow<GlassesEvent>,
    private val onMode: (LinkMode) -> Unit,
    /** Clears a page another port put up (the text port) before a surface takes the slot. */
    private val beforeOpen: suspend () -> Unit = {},
    private val log: (String) -> Unit = {},
) : HubPageState {
    private val lock = Mutex()

    @Volatile
    private var current: EvenHubSurface? = null

    override val pageUp: Boolean get() = current?.isOpen == true

    suspend fun open(spec: SurfaceSpec): OpenResult = lock.withLock {
        val problems = HubPageRules.problems(spec.containers)
        if (problems.isNotEmpty()) {
            log("surface: '${spec.appName}' not opened: ${problems.joinToString("; ")}")
            return OpenResult.Failed(PortResult.Rejected(null, problems.joinToString("; ")))
        }
        beforeOpen()
        current?.let {
            log("surface: '${spec.appName}' replaces the page that was up")
            it.close()
        }
        val token = spec.appToken ?: HubMessages.APP_TOKEN
        val surface = EvenHubSurface(transport, timeout, spec.containers, token, events, log, ::closedByApp)
        val r = surface.launch()
        if (r != PortResult.Ok) {
            log("surface: '${spec.appName}' not opened: $r")
            return OpenResult.Failed(r)
        }
        current = surface
        onMode(LinkMode.Hub)
        log("surface: '${spec.appName}' is up (${spec.containers.size} containers, token $token)")
        OpenResult.Opened(surface)
    }

    /** The router saw the page end on the glasses; it switches the link back to Native mode itself. */
    override fun pageClosed() {
        current?.glassesClosed()
        current = null
    }

    /** Hub-mode probe for the surface's page; null when no surface page is up. */
    fun probe(): G2Request? = current?.probe()

    val reviveLayout: StepAction = { lens -> current?.revive(lens) ?: StepOutcome.Skipped("no surface page up") }

    private fun closedByApp(surface: EvenHubSurface) {
        if (current !== surface) return
        current = null
        onMode(LinkMode.Native)
    }
}

/**
 * One revive step out of several that share a resource: the first that does something (passes or fails) wins.
 * The G2 has one Hub page, owned by the text port or by a surface, so one relayout step serves both.
 */
fun firstThatApplies(vararg steps: StepAction): StepAction = { lens ->
    var outcome: StepOutcome = StepOutcome.Skipped("nothing to do")
    for (step in steps) {
        outcome = step(lens)
        if (outcome !is StepOutcome.Skipped) break
    }
    outcome
}
