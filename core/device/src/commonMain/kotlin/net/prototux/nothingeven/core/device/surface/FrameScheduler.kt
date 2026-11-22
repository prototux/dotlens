package net.prototux.nothingeven.core.device.surface

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.PortResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What [FrameScheduler] measured; [fps] decays to 0 while nothing is drawn. */
data class FrameStats(
    val fps: Double = 0.0,
    /** Frames whose every update the glasses acked. */
    val frames: Long = 0,
    /** Updates replaced by a newer one before they were sent. */
    val coalesced: Long = 0,
    /** Frames with at least one update refused or not delivered. */
    val failed: Long = 0,
    /** First send to last ack of the latest complete frame. */
    val lastFrame: Duration? = null,
    val lastError: PortResult? = null,
)

/**
 * Coalesces drawing into frames for a [ContainerSurface]. [layout], [text] and [image] only record the newest
 * content per container and return at once; [run] pushes whatever changed since the last frame (layout first,
 * then texts, then images), one surface call at a time, each waiting for the glasses' ack. An update that arrives
 * while a frame is on its way replaces the older one, so a fast drawer never builds a queue: the glasses show the
 * latest state at the rate the link allows, and [stats] says what that rate is.
 *
 * Delivery rules: while the link is down ([PortResult.NotConnected], [PortResult.Cancelled]) the unsent updates
 * are kept and tried again after [retryDelay] (newer ones win); an update the glasses refuse is dropped, logged
 * and reported in [FrameStats.lastError], and the rest of the frame still goes out.
 */
class FrameScheduler(
    private val surface: ContainerSurface,
    private val timeSource: TimeSource.WithComparableMarks,
    /** Frames start at most this often, leaving air time for keepalives and other apps. */
    private val minFrameInterval: Duration = MIN_FRAME_INTERVAL,
    private val retryDelay: Duration = RETRY_DELAY,
    private val log: (String) -> Unit = {},
) {
    private sealed interface Content {
        data class Text(val text: String) : Content

        class Image(val gray4: ByteArray) : Content
    }

    private data class Pending(val layout: List<Container>? = null, val content: Map<Int, Content> = emptyMap()) {
        val isEmpty: Boolean get() = layout == null && content.isEmpty()
    }

    private val pending = MutableStateFlow(Pending())
    private val meter = FpsMeter(timeSource)
    private val statsState = MutableStateFlow(FrameStats())
    val stats: StateFlow<FrameStats> = statsState.asStateFlow()

    /**
     * A new page layout for the next frame. Texts queued before it are dropped (the layout's own text wins);
     * queued images for image containers it keeps are sent after it, since a rebuilt page starts blank.
     */
    fun layout(containers: List<Container>) = pending.update { p ->
        val images = containers.filterIsInstance<Container.Image>().map { it.id }.toSet()
        p.copy(layout = containers, content = p.content.filter { (id, c) -> c is Content.Image && id in images })
    }

    fun text(id: Int, text: String) = put(id, Content.Text(text))

    /** [gray4] as [ContainerSurface.image] takes it (a [Gray4Canvas.packed]); copied, so the caller may reuse it. */
    fun image(id: Int, gray4: ByteArray) = put(id, Content.Image(gray4.copyOf()))

    /** Pushes frames until cancelled. */
    suspend fun run(): Nothing {
        while (true) {
            if (withTimeoutOrNull(IDLE_REFRESH) { pending.first { !it.isEmpty } } == null) {
                statsState.update { it.copy(fps = meter.fps()) }
                continue
            }
            val start = timeSource.markNow()
            val frame = pending.getAndUpdate { Pending() }
            val outcome = push(frame)
            if (outcome.errors.isEmpty() && outcome.unsent == null) {
                meter.frame()
                statsState.update { it.copy(fps = meter.fps(), frames = it.frames + 1, lastFrame = start.elapsedNow()) }
            } else {
                val error = outcome.errors.lastOrNull()
                statsState.update { it.copy(fps = meter.fps(), failed = it.failed + 1, lastError = error ?: it.lastError) }
            }
            outcome.unsent?.let {
                requeue(it)
                delay(retryDelay)
            }
            val rest = minFrameInterval - start.elapsedNow()
            if (rest.isPositive()) delay(rest)
        }
    }

    private class Outcome(val errors: List<PortResult>, val unsent: Pending?)

    private suspend fun push(frame: Pending): Outcome {
        val errors = mutableListOf<PortResult>()
        frame.layout?.let { layout ->
            when (val r = surface.layout(layout)) {
                PortResult.Ok -> {}
                PortResult.NotConnected, PortResult.Cancelled -> return Outcome(errors + r, frame)
                else -> {
                    // Content for a layout the glasses refused would land on the old page: drop the whole frame.
                    log("frame: layout refused: $r")
                    return Outcome(listOf(r), null)
                }
            }
        }
        val order = frame.content.entries.sortedBy { if (it.value is Content.Text) 0 else 1 }
        order.forEachIndexed { i, (id, content) ->
            val r = when (content) {
                is Content.Text -> surface.text(id, content.text)
                is Content.Image -> surface.image(id, content.gray4)
            }
            when (r) {
                PortResult.Ok -> {}
                PortResult.NotConnected, PortResult.Cancelled ->
                    return Outcome(errors + r, Pending(content = order.drop(i).associate { it.key to it.value }))
                else -> {
                    log("frame: container $id refused: $r")
                    errors += r
                }
            }
        }
        return Outcome(errors, null)
    }

    /** Puts back what a dropped link kept from going out; anything drawn since is newer and wins. */
    private fun requeue(unsent: Pending) = pending.update { newer ->
        if (newer.layout != null) newer else Pending(unsent.layout, unsent.content + newer.content)
    }

    private fun put(id: Int, content: Content) {
        var replaced = false
        pending.update { p ->
            replaced = id in p.content
            p.copy(content = p.content + (id to content))
        }
        if (replaced) statsState.update { it.copy(coalesced = it.coalesced + 1) }
    }

    companion object {
        /** At most 10 frames a second; the official app's own image pushes are 190-300 ms apart (`G2_BLE_PROTOCOL.md` §9). */
        val MIN_FRAME_INTERVAL: Duration = 100.milliseconds
        val RETRY_DELAY: Duration = 1.seconds

        /** How often [FrameStats.fps] is refreshed while nothing is drawn. */
        val IDLE_REFRESH: Duration = 1.seconds
    }
}
