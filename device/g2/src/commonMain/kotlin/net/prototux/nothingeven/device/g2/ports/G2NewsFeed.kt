package net.prototux.nothingeven.device.g2.ports

import g2.dashboard.DashboardDataPackage
import kotlin.time.Clock
import kotlin.time.Duration
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.NewsMessages
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * The V3 news flow (`PROTOCOL_NATIVE.md` §2.2 steps 1-4): ask the glasses about their news FIFO (cmd 7, answered by
 * cmd 8 `DeviceResponseNewsInfo{totalNewsCount, repeated newsId}`), then send one `AppSendNewsData` per article
 * (cmd 9, answered by cmd 10). Ported from evenapp v1 `native/dashboard.py` (`push_news`), with one change from
 * hardware test 1 (fw 2.4.0.24): the glasses answered 0 (field absent) every time, also right after a clear-all,
 * so 0 is read as "the FIFO holds no news" (the field names say a count of stored news, not of free slots), not as
 * "no slots": [DEFAULT_SLOTS] articles go out and nothing is cleared (I114). The official app sends cmd 7 once and
 * then streams articles (G2CC PROTOCOL_NOTES "Service 0x01-20"). The caller holds the dashboard lock.
 */
internal class G2NewsFeed(
    private val transport: G2Transport,
    private val wallClock: Clock,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
) {
    /** Sends the first headlines: as many as a positive count asks for, else [NewsMessages.DEFAULT_SLOTS]. */
    suspend fun push(headlines: List<Headline>, purpose: FramePurpose): PortResult {
        if (headlines.isEmpty()) return transport.send(request(purpose) { NewsMessages.empty(it) }).toPortResult()
        val reported = when (val s = askSlots(purpose)) {
            is Slots.Failed -> return s.result
            is Slots.Count -> s.n
        }
        val batch = headlines.take(if (reported != null && reported > 0) reported else NewsMessages.DEFAULT_SLOTS)
        if (reported == null || reported == 0) {
            log("dashboard: the glasses report ${reported ?: "no"} stored news; sending ${batch.size} article(s)")
        }
        // Headline has no publication time yet, so every article carries the push time.
        val reportTimeMs = wallClock.now().toEpochMilliseconds()
        batch.forEachIndexed { i, h ->
            val r = sendArticle(i, batch.size, h, reportTimeMs, purpose)
            if (r != PortResult.Ok) return r
        }
        return PortResult.Ok
    }

    private sealed interface Slots {
        /** Null when the reply carried no count at all (or none came back). */
        data class Count(val n: Int?) : Slots
        data class Failed(val result: PortResult) : Slots
    }

    private suspend fun askSlots(purpose: FramePurpose): Slots = when (val r = transport.send(request(purpose) { NewsMessages.slotRequest(it) })) {
        is G2Reply.Replied -> ReplyCheck.error(r.inbound)?.let { Slots.Failed(PortResult.Rejected(it.code, it.detail)) } ?: run {
            log("dashboard: news info reply ${r.inbound.message.payload.toHex()}")
            Slots.Count(dashboard(r)?.let(NewsMessages::slotCount))
        }
        // v1 went on with the default when the count did not come back.
        G2Reply.TimedOut, G2Reply.Written -> Slots.Count(null)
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
