package net.prototux.nothingeven.device.g2

import kotlin.test.Test
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.core.link.FramePurpose
import kotlin.test.assertNotNull
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.device.g2.link.G2Steps
import net.prototux.nothingeven.device.g2.link.InitSequence
import net.prototux.nothingeven.device.g2.link.StepRunner
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply

/** g2cc fix 10: the prelude is status-checked and stops at the first failed step. */
class InitSequenceTest {
    private val clock = object : Clock {
        override fun now() = Instant.fromEpochSeconds(1_700_000_000)
    }

    /** The ports own the notification steps (G2NotificationPort, tested in PortsTest); here they only pass. */
    private val portSteps = listOf(G2Steps.NOTIFICATION_CTRL, G2Steps.NOTIFICATION_WHITELIST).associateWith<_, StepAction> {
        { StepOutcome.Skipped("owned by a port") }
    }

    private fun runner(transport: FakeTransport, ring: BdAddr? = null) =
        StepRunner(InitSequence(transport, clock, { (-5).hours }) { ring }.actions() + portSteps, log = {})

    private fun FakeTransport.trace() = sent.map { it.request.sid to it.command }

    @Test
    fun rightLensRunsTheWholePreludeInOrder() = runTest {
        val t = FakeTransport()
        assertNull(runner(t).run(Lens.Right, G2Steps.INIT))
        val dev = ServiceTable.DEV_CONFIG
        assertEquals(
            listOf(dev to 4, dev to 5, dev to 128, ServiceTable.ONBOARDING to 1, ServiceTable.SYNC_INFO to 0, ServiceTable.G2_SETTING to 2),
            t.trace(),
        )
        // Time sync carries -5 h as -20 quarter hours.
        val ts = t.sent[2].payload
        assertEquals("10ecffffffffffffffff01", ts.copyOfRange(ts.size - 11, ts.size).toHex())
    }

    @Test
    fun leftLensOnlyAuthenticatesAndSyncsTime() = runTest {
        val t = FakeTransport()
        assertNull(runner(t).run(Lens.Left, G2Steps.INIT))
        assertEquals(listOf(ServiceTable.DEV_CONFIG to 4, ServiceTable.DEV_CONFIG to 128), t.trace())
        assertEquals(setOf(Lens.Left), t.sent.map { it.request.lens }.toSet())
    }

    @Test
    fun theLeftTimeSyncPassesOnItsWrite() = runTest {
        // Hardware test 1 (fw 2.4.0.24): the reply to the left's time sync comes back on the right link (I110).
        val t = FakeTransport { s -> if (s.request.lens == Lens.Left && s.command == 128) G2Reply.Written else FakeTransport.ack(s) }
        assertNull(runner(t).run(Lens.Left, G2Steps.INIT))
        val sync = t.sent.single { it.command == 128 }.request
        assertEquals(ReplyKey.None, sync.reply)
        assertNull(sync.timeout, "nothing to wait for")
        assertEquals(ReplyKey.MsgId, t.sent.single { it.command == 4 }.request.reply, "the left auth still waits for its reply")
        // The right lens's time sync still waits for its reply.
        val right = FakeTransport()
        runner(right).run(Lens.Right, G2Steps.INIT)
        assertEquals(ReplyKey.MsgId, right.sent.single { it.command == 128 }.request.reply)
    }

    @Test
    fun ringIsRegisteredWhenPaired() = runTest {
        val t = FakeTransport()
        assertNull(runner(t, BdAddr.of("C2:00:00:C3:F0:B8")).run(Lens.Right, G2Steps.INIT))
        assertEquals(ServiceTable.DEV_CONFIG to 6, t.trace().last())
    }

    @Test
    fun firstRejectedStepAbortsTheRest() = runTest {
        val t = FakeTransport { s ->
            if (s.request.sid == ServiceTable.DEV_CONFIG && s.command == 5) {
                FakeTransport.reply(s.request.sid, byteArrayOf(0x08, 0x05, 0x10, s.msgId.toByte()), flags = 0x02)
            } else {
                FakeTransport.ack(s)
            }
        }
        assertEquals(G2Steps.PIPE_ROLE, runner(t).run(Lens.Right, G2Steps.INIT))
        assertEquals(2, t.sent.size, "nothing is sent after the failed step")
    }

    @Test
    fun missingReplyFailsARequiredStepOnTheRightOnly() = runTest {
        val silentAuth = { s: FakeTransport.Sent -> if (s.command == 4) G2Reply.TimedOut else FakeTransport.ack(s) }
        assertEquals(G2Steps.AUTH, runner(FakeTransport(silentAuth)).run(Lens.Right, G2Steps.INIT))
        // The left lens is not known to answer: a silent left is no failure.
        assertNull(runner(FakeTransport(silentAuth)).run(Lens.Left, G2Steps.INIT))
    }

    @Test
    fun bestEffortStepsSurviveSilence() = runTest {
        val silentOnboarding = { s: FakeTransport.Sent ->
            if (s.request.sid == ServiceTable.ONBOARDING || s.request.sid == ServiceTable.SYNC_INFO) G2Reply.TimedOut
            else FakeTransport.ack(s)
        }
        val t = FakeTransport(silentOnboarding)
        assertNull(runner(t).run(Lens.Right, G2Steps.INIT))
        assertEquals(ServiceTable.G2_SETTING, t.sent.last().request.sid)
    }

    @Test
    fun deviceInfoIsBestEffort() = runTest {
        // G2_BLE_PROTOCOL.md §10: the reply's f2 is a glasses-side counter, so it may never match our msgId.
        val silentInfo = { s: FakeTransport.Sent ->
            if (s.request.sid == ServiceTable.G2_SETTING) G2Reply.TimedOut else FakeTransport.ack(s)
        }
        assertNull(runner(FakeTransport(silentInfo)).run(Lens.Right, G2Steps.INIT))
        assertNull(runner(FakeTransport(silentInfo)).run(Lens.Right, G2Steps.REVIVE.getValue(LinkMode.Native).take(5)))
    }

    @Test
    fun theNativeProbeIsAnAckedTimeSyncOnTheRightLens() {
        val probe = InitSequence(FakeTransport(), clock, { (-5).hours }) { null }.timeSyncProbe()
        assertEquals(ServiceTable.DEV_CONFIG, probe.sid)
        assertEquals(Lens.Right, probe.lens)
        assertEquals(ReplyKey.MsgId, probe.reply)
        assertEquals(FramePurpose.Probe, probe.purpose)
        val head = assertNotNull(ProtoPeek.head(probe.build(42)))
        assertEquals(128, head.command)
        assertEquals(42, head.msgId)
    }

    @Test
    fun aStepWithoutAnActionFailsLoudly() = runTest {
        val t = FakeTransport()
        assertEquals(G2Steps.DASHBOARD, runner(t).run(Lens.Right, listOf(G2Steps.AUTH, G2Steps.DASHBOARD)))
    }
}
