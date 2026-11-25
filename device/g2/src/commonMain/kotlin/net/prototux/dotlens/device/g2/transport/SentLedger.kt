package net.prototux.nothingeven.device.g2.transport

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.Lens

/**
 * What a reply that matches no waiting request is, given the requests sent recently. The first hardware run
 * (fw 2.4.0.24) counted every one of these as an UnmatchedAck (I111):
 * - [OtherLens]: a request to one lens answered on the other (the left lens's time sync and auth come back on
 *   the right link, with the same msgId);
 * - [WriteOnly]: a reply to a request we sent without waiting (the `80-00` sync heartbeat is answered on both
 *   lenses, the dashboard clear-all and our cmd 3 answers are answered too);
 * - [Duplicate]: a second reply to a request already answered;
 * - [Late]: the reply to a request that had already timed out.
 */
internal enum class EchoKind { OtherLens, WriteOnly, Duplicate, Late }

/**
 * The (service, msgId) pairs sent in the last [window], so [classify] can tell those replies from unsolicited
 * frames that carry the glasses' own counter in f2 (§10, §11), which stay UnmatchedAck. msgIds wrap at 255, so
 * the window is kept short; on a collision the newest request wins.
 */
internal class SentLedger(private val window: Duration = WINDOW, private val capacity: Int = CAPACITY) {
    private class Entry(val lens: Lens, val writeOnly: Boolean, val at: Instant) {
        var answered = false
        var expired = false
    }

    private val entries = LinkedHashMap<Long, Entry>()

    fun sent(sid: Int, msgId: Int, lens: Lens, writeOnly: Boolean, now: Instant) {
        val k = key(sid, msgId)
        entries.remove(k)
        entries[k] = Entry(lens, writeOnly, now)
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    fun answered(sid: Int, msgId: Int) {
        entries[key(sid, msgId)]?.answered = true
    }

    fun expired(sid: Int, msgId: Int) {
        entries[key(sid, msgId)]?.expired = true
    }

    /** Null when nothing we sent recently explains a reply with [msgId] on [sid] arriving from [lens]. */
    fun classify(sid: Int, msgId: Int, lens: Lens, now: Instant): EchoKind? {
        val e = entries[key(sid, msgId)]?.takeIf { now - it.at <= window } ?: return null
        return when {
            e.lens != lens -> EchoKind.OtherLens
            e.writeOnly -> EchoKind.WriteOnly
            e.expired -> EchoKind.Late
            e.answered -> EchoKind.Duplicate
            // Sent to this lens, still waiting, and yet not matched: impossible while the match table is right.
            else -> null
        }
    }

    private fun key(sid: Int, msgId: Int): Long = (sid.toLong() shl 32) or (msgId.toLong() and 0xFFFFFFFFL)

    companion object {
        /** Hardware replies came within 1.4 s (auth) and late ones within seconds; 10 s is our margin. */
        val WINDOW: Duration = 10.seconds
        const val CAPACITY = 512
    }
}
