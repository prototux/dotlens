package net.prototux.nothingeven.device.g2.ports

import g2.dashboard.DashboardDataPackage
import kotlin.time.Clock
import kotlin.time.Duration
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.NewsMessages
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * The FIFO slot handshake of the V3 news flow (`PROTOCOL_NATIVE.md` §2.2 steps 1-4 and 6), ported from evenapp
 * v1 `native/dashboard.py` (`push_news`). The caller holds the dashboard lock.
 */
internal class G2NewsFeed(
    private val transport: G2Transport,
    private val wallClock: Clock,
    private val timeout: Duration,
) {
    /**
     * Fills the slots the glasses ask for with the first [headlines]. [reset] runs the clear-all of step 6 when the
     * glasses report 0 slots; the count is asked once more after it.
     */
    suspend fun push(headlines: List<Headline>, purpose: FramePurpose, reset: suspend () -> PortResult): PortResult {
        if (headlines.isEmpty()) return transport.send(request(purpose) { NewsMessages.empty(it) }).toPortResult()
        var slots = when (val s = askSlots(purpose)) {
            is Slots.Failed -> return s.result
            is Slots.Count -> s.n
        }
        if (slots == 0) {
            val r = reset()
            if (r != PortResult.Ok) return r
            slots = when (val s = askSlots(purpose)) {
                is Slots.Failed -> return s.result
                is Slots.Count -> s.n
            }
            if (slots == 0) return PortResult.Rejected(null, "the glasses offer no news slots")
        }
        // Headline has no publication time yet, so every article carries the push time.
        val reportTimeMs = wallClock.now().toEpochMilliseconds()
        headlines.take(slots).forEachIndexed { i, h ->
            val r = sendArticle(i, slots, h, reportTimeMs, purpose)
            if (r != PortResult.Ok) return r
        }
        return PortResult.Ok
    }

    private sealed interface Slots {
        data class Count(val n: Int) : Slots
        data class Failed(val result: PortResult) : Slots
    }

    private suspend fun askSlots(purpose: FramePurpose): Slots = when (val r = transport.send(request(purpose) { NewsMessages.slotRequest(it) })) {
        is G2Reply.Replied -> ReplyCheck.error(r.inbound)?.let { Slots.Failed(PortResult.Rejected(it.code, it.detail)) }
            ?: Slots.Count(dashboard(r)?.let(NewsMessages::slotCount) ?: NewsMessages.DEFAULT_SLOTS)
        // v1 went on with the default when the count did not come back.
        G2Reply.TimedOut, G2Reply.Written -> Slots.Count(NewsMessages.DEFAULT_SLOTS)
        is G2Reply.Failed -> Slots.Failed(r.result)
    }

    /** §2.2 step 4: a non-zero `newsStatus` means "send it again"; one resend, then the push fails. */
    private suspend fun sendArticle(index: Int, total: Int, h: Headline, reportTimeMs: Long, purpose: FramePurpose): PortResult {
        repeat(ARTICLE_SENDS) {
            val reply = transport.send(
                request(purpose) { NewsMessages.article(it, index, total, h.title, h.source, h.body ?: h.title, reportTimeMs) },
            )
            val result = reply.toPortResult()
            if (result != PortResult.Ok) return result
            // A reply without f12 counts as stored: only an explicit non-zero status asks for a resend.
            if ((reply as? G2Reply.Replied)?.let(::dashboard)?.let(NewsMessages::stored) != false) return PortResult.Ok
        }
        return PortResult.Rejected(null, "news slot $index not stored after $ARTICLE_SENDS sends")
    }

    private fun dashboard(reply: G2Reply.Replied): DashboardDataPackage? =
        (reply.inbound as? Inbound.Decoded)?.body as? DashboardDataPackage

    /** Articles go to the right lens only (§2.2, capture). */
    private fun request(purpose: FramePurpose, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.DASHBOARD, timeout = timeout, purpose = purpose, build = build)

    private companion object {
        /** The first send and one resend. Unverified on hardware: v1 did not resend. */
        const val ARTICLE_SENDS = 2
    }
}
