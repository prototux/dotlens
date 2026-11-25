package net.prototux.nothingeven.device.g2.ports

import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TextPort
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.HubMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * Minimal [TextPort]: one full-screen EvenHub text container. The first [show] launches the page (the link
 * switches to Hub mode), later ones replace its text; [clear] shuts the page down.
 */
class G2TextPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val onMode: (LinkMode) -> Unit,
) : TextPort {
    /** Serializes show/clear. Never held by the probe or revive paths, which the link host calls. */
    private val lock = Mutex()

    /** Text of the page currently up, null when no page is up. */
    private val page = MutableStateFlow<String?>(null)

    override suspend fun show(text: String): PortResult = lock.withLock {
        val launching = page.value == null
        val build: (Int) -> ByteArray =
            if (launching) { id -> launch(id, text) } else { id -> HubMessages.textUpdate(id, ID, NAME, text) }
        val result = transport.send(request(build = build)).toPortResult()
        if (result == PortResult.Ok) {
            page.value = text
            if (launching) onMode(LinkMode.Hub)
        }
        result
    }

    override suspend fun clear(): PortResult = lock.withLock {
        if (page.value == null) return PortResult.Ok
        val result = transport.send(request { HubMessages.shutdown(it) }).toPortResult()
        // A failed shutdown leaves the page state unknown; treat it as gone so the next show relaunches.
        page.value = null
        onMode(LinkMode.Native)
        result
    }

    val pageUp: Boolean get() = page.value != null

    /** The glasses closed or covered the page (system exit, another app in front). */
    fun pageClosed() {
        page.value = null
    }

    /** Hub-mode probe: re-push the live text, acked (fix 12). Null when no page is up. */
    fun probe(): G2Request? {
        val text = page.value ?: return null
        return G2Request(ServiceTable.EVENHUB, Lens.Right, purpose = FramePurpose.Probe) {
            HubMessages.textUpdate(it, ID, NAME, text)
        }
    }

    /** Revive step (Hub mode): lay the page out again on the new connection (fix 15). */
    val reviveLayout: StepAction = revive@{ lens ->
        val text = page.value ?: return@revive StepOutcome.Skipped("no page up")
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("pages are drawn on the right lens")
        when (val r = transport.send(request(FramePurpose.Init) { launch(it, text) }).toPortResult()) {
            PortResult.Ok -> StepOutcome.Passed
            else -> StepOutcome.Failed(r.toString())
        }
    }

    private fun launch(msgId: Int, text: String) = HubMessages.launch(msgId, listOf(HubMessages.fullScreenText(ID, NAME, text)))

    private fun request(purpose: FramePurpose = FramePurpose.Content, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.EVENHUB, Lens.Right, timeout = timeout, purpose = purpose, build = build)

    private companion object {
        const val ID = 1
        const val NAME = "text"
    }
}
