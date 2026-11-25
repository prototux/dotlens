package net.prototux.nothingeven.device.g2.surface

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSize
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.HubMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * One EvenHub page on the G2's right lens (`G2_BLE_PROTOCOL.md` §5-§7), opened by [EvenHubPages.open].
 *
 * One request at a time, each waiting for its ack: the official app never sends before the previous ack (§9).
 * An image becomes a 4-bit BMP sent in chunks of at most 4096 B, each acked before the next; the first chunk that
 * is not delivered ends that image. The page as last asked for is kept, so a revive lays it out again with its
 * newest texts and images (fix 15) and the Hub-mode probe can re-send a text (fix 12). The keepalive that holds
 * the page open is the link layer's (`HUB_KEEPALIVE`, every 5 s while the link is in Hub mode).
 *
 * [input] delivers the page's gestures until the page closes; when the glasses close it (the wearer left the app
 * or another app took the display) it ends with [ForwardedInput.SystemExit] and every later call is refused.
 */
class EvenHubSurface internal constructor(
    private val transport: G2Transport,
    private val timeout: Duration,
    containers: List<Container>,
    /** The launch frame's `widgetId`; a page opened from a menu entry carries that entry's token. */
    val token: Int,
    private val events: Flow<GlassesEvent>,
    private val log: (String) -> Unit,
    private val onClosed: (EvenHubSurface) -> Unit,
) : ContainerSurface {
    private enum class State { Opening, Open, ClosedByApp, ClosedByGlasses }

    /** The page as last asked for: containers (texts at their newest content) and each image's BMP. */
    private class Page(val containers: List<Container>, val images: Map<Int, ByteArray>) {
        fun container(id: Int): Container? = containers.firstOrNull { it.id == id }

        fun withText(id: Int, text: String) =
            Page(containers.map { if (it is Container.Text && it.id == id) it.copy(text = text) else it }, images)

        fun withImage(id: Int, bmp: ByteArray) = Page(containers, images + (id to bmp))
    }

    private val state = MutableStateFlow(State.Opening)

    @Volatile
    private var page = Page(containers, emptyMap())

    /** Serializes the page calls; never held by the probe or revive, which the link host calls. */
    private val lock = Mutex()
    private var session = 0

    val isOpen: Boolean get() = state.value == State.Open

    override val size = SurfaceSize(HubMessages.WIDTH, HubMessages.HEIGHT)

    override val input: Flow<ForwardedInput> = channelFlow {
        val relay = launch {
            events.collect { e -> if (e is ForwardedInput && e != ForwardedInput.SystemExit && isOpen) send(e) }
        }
        val end = state.first { it == State.ClosedByApp || it == State.ClosedByGlasses }
        relay.cancel()
        if (end == State.ClosedByGlasses) send(ForwardedInput.SystemExit)
    }

    /**
     * `createStartUpPageContainer`; the surface is usable once this answers [PortResult.Ok]. The raw create ack is
     * logged (evenhub diagnosis H2: g2-kit saw a repeated create go unacked, and ack statuses do not always mean
     * what their names say), so the next hardware run shows what the firmware answered.
     */
    internal suspend fun launch(): PortResult = lock.withLock {
        val reply = transport.send(request(FramePurpose.Content) { HubPageMessages.launch(it, page.containers, token) })
        log("surface: create page (token $token): ${HubAcks.describe(reply)}")
        val r = reply.toPortResult()
        if (r == PortResult.Ok) state.value = State.Open
        r
    }

    /** A rebuilt page starts with blank images: send them again after a layout. */
    override suspend fun layout(containers: List<Container>): PortResult = lock.withLock {
        refusal()?.let { return it }
        val problems = HubPageRules.problems(containers)
        if (problems.isNotEmpty()) return rejected(problems.joinToString("; "))
        val r = send { HubPageMessages.rebuild(it, containers) }
        if (r.keepsRequest()) page = Page(containers, emptyMap())
        r
    }

    override suspend fun text(id: Int, text: String): PortResult = lock.withLock {
        refusal()?.let { return it }
        val c = page.container(id) as? Container.Text ?: return rejected("this page has no text container $id")
        val r = send { HubMessages.textUpdate(it, id, c.name, text) }
        if (r.keepsRequest()) page = page.withText(id, text)
        r
    }

    override suspend fun image(id: Int, gray4: ByteArray): PortResult = lock.withLock {
        refusal()?.let { return it }
        val c = page.container(id) as? Container.Image ?: return rejected("this page has no image container $id")
        val bmp = HubImages.bmp(c, gray4)
            ?: return rejected("image $id is ${c.rect.width}x${c.rect.height} and needs ${HubImages.packedSize(c)} bytes, got ${gray4.size}")
        val r = push(c, bmp, FramePurpose.Content)
        if (r.keepsRequest()) page = page.withImage(id, bmp)
        r
    }

    /** `shutDownPageContainer` (exit now). Closing a page that is already closed does nothing. */
    override suspend fun close(): PortResult = lock.withLock {
        if (!isOpen) return PortResult.Ok
        val r = send { HubMessages.shutdown(it, HubMessages.EXIT_NOW) }
        state.value = State.ClosedByApp
        onClosed(this)
        r
    }

    /** The glasses closed the page (system exit, another app in front): nothing is sent. */
    internal fun glassesClosed() {
        if (state.value == State.Open || state.value == State.Opening) state.value = State.ClosedByGlasses
    }

    /** Hub-mode probe: the first text container's newest content again, acked (fix 12). */
    internal fun probe(): G2Request? {
        if (!isOpen) return null
        val t = page.containers.firstOrNull { it is Container.Text } as? Container.Text ?: return null
        return G2Request(ServiceTable.EVENHUB, Lens.Right, purpose = FramePurpose.Probe) { HubMessages.textUpdate(it, t.id, t.name, t.text) }
    }

    /** Revive step: the page again on the new connection, then its images (fix 15). */
    internal suspend fun revive(lens: Lens): StepOutcome {
        if (!isOpen) return StepOutcome.Skipped("no page up")
        if (lens != Lens.Right) return StepOutcome.Skipped("pages are drawn on the right lens")
        val p = page
        val r = send(FramePurpose.Init) { HubPageMessages.launch(it, p.containers, token) }
        if (r != PortResult.Ok) return StepOutcome.Failed("page layout: $r")
        for ((id, bmp) in p.images) {
            val c = p.container(id) as? Container.Image ?: continue
            val ri = push(c, bmp, FramePurpose.Init)
            if (ri != PortResult.Ok) return StepOutcome.Failed("image $id: $ri")
        }
        return StepOutcome.Passed
    }

    private suspend fun push(c: Container.Image, bmp: ByteArray, purpose: FramePurpose): PortResult {
        val chunks = HubImages.chunks(bmp)
        val nonce = nextSession()
        chunks.forEachIndexed { i, chunk ->
            val r = send(purpose) { HubPageMessages.imageChunk(it, c, nonce, bmp.size, i, chunk) }
            if (r != PortResult.Ok) {
                log("surface: image ${c.id} chunk ${i + 1} of ${chunks.size} not delivered: $r")
                return r
            }
        }
        return PortResult.Ok
    }

    /** 1..255: the nonce only has to differ from the previous push (§6.5); 0 would be left off the wire. */
    private fun nextSession(): Int {
        session = session % MAX_SESSION + 1
        return session
    }

    private fun refusal(): PortResult? = when (state.value) {
        State.Open -> null
        State.Opening -> rejected("the page is not up yet")
        State.ClosedByApp -> rejected("this page was closed")
        State.ClosedByGlasses -> rejected("the glasses closed this page")
    }

    private suspend fun send(purpose: FramePurpose = FramePurpose.Content, build: (Int) -> ByteArray): PortResult =
        transport.send(request(purpose, build)).toPortResult()

    private fun request(purpose: FramePurpose, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.EVENHUB, Lens.Right, timeout = timeout, purpose = purpose, build = build)

    private fun rejected(why: String) = PortResult.Rejected(null, why)

    /** A dropped link loses the page with the connection; the revive lays out what was asked for, so keep it. */
    private fun PortResult.keepsRequest() = this == PortResult.Ok || this == PortResult.NotConnected

    private companion object {
        const val MAX_SESSION = 255
    }
}
