package net.prototux.nothingeven.device.g2.transport

import net.prototux.nothingeven.core.device.Lens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The UnmatchedAck keys of hardware test 1, sorted into the replies they were (I111). */
class SentLedgerTest {
    private val t0 = Instant.fromEpochSeconds(1_800_000_000)
    private val dev = 0x80

    @Test
    fun theRightLinksEchoOfALeftRequestIsAnOtherLensReply() {
        val l = SentLedger()
        l.sent(dev, 25, Lens.Left, writeOnly = false, now = t0)
        l.sent(dev, 26, Lens.Left, writeOnly = true, now = t0)
        assertEquals(EchoKind.OtherLens, l.classify(dev, 25, Lens.Right, t0 + 1.seconds), "auth: L answers, R echoes")
        assertEquals(EchoKind.OtherLens, l.classify(dev, 26, Lens.Right, t0 + 1.seconds), "time sync: answered on R only")
    }

    @Test
    fun aHeartbeatReplyOnEitherLensIsExpected() {
        val l = SentLedger()
        l.sent(dev, 20, Lens.Left, writeOnly = true, now = t0)
        assertEquals(EchoKind.WriteOnly, l.classify(dev, 20, Lens.Left, t0))
        assertEquals(EchoKind.OtherLens, l.classify(dev, 20, Lens.Right, t0))
    }

    @Test
    fun duplicatesAndLateRepliesAreTold() {
        val l = SentLedger()
        l.sent(dev, 30, Lens.Right, writeOnly = false, now = t0)
        assertNull(l.classify(dev, 30, Lens.Right, t0), "still waiting: the match table answers it, not the ledger")
        l.answered(dev, 30)
        assertEquals(EchoKind.Duplicate, l.classify(dev, 30, Lens.Right, t0))
        l.sent(dev, 31, Lens.Right, writeOnly = false, now = t0)
        l.expired(dev, 31)
        assertEquals(EchoKind.Late, l.classify(dev, 31, Lens.Right, t0 + 4.seconds))
    }

    @Test
    fun unsolicitedFramesAndOldKeysStayUnmatched() {
        val l = SentLedger()
        l.sent(dev, 40, Lens.Right, writeOnly = true, now = t0)
        assertNull(l.classify(0x09, 40, Lens.Right, t0), "another service with the same f2 (the glasses' own counter)")
        assertNull(l.classify(dev, 41, Lens.Right, t0), "never sent")
        assertNull(l.classify(dev, 40, Lens.Right, t0 + 11.seconds), "outside the window")
    }

    @Test
    fun theNewestRequestWinsAfterTheMsgIdWraps() {
        val l = SentLedger(capacity = 4)
        l.sent(dev, 5, Lens.Left, writeOnly = true, now = t0)
        l.sent(dev, 5, Lens.Right, writeOnly = false, now = t0 + 1.seconds)
        assertNull(l.classify(dev, 5, Lens.Right, t0 + 1.seconds))
        repeat(4) { l.sent(dev, 100 + it, Lens.Right, writeOnly = true, now = t0) }
        assertNull(l.classify(dev, 5, Lens.Left, t0 + 1.seconds), "evicted beyond the capacity")
    }
}
