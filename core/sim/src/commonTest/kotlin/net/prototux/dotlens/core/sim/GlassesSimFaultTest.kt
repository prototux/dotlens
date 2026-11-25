package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.link.GattEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class GlassesSimFaultTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val phone: TestPhone, val link: SimGattLink)

    /** Connected, authenticated, with a one-text Hub page up (msgIds 1 and 2). */
    private suspend fun TestScope.rig(): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val link = world.central().link(glasses.right.addr)
        val phone = TestPhone(link)
        phone.connect()
        phone.send(Req.DEV_SETTINGS_TX, Req.auth(1))
        phone.send(Req.HUB, Req.hubLaunch(2))
        delay(1.seconds)
        assertNotNull(glasses.view.value.hub, "page up")
        return Rig(world, glasses, phone, link)
    }

    @Test
    fun msgIdAbove255IsDroppedSilentlyAndTheSlotGoes() = runTest {
        val r = rig()
        r.phone.send(Req.HUB, Req.hubText(256, "never shown"))
        delay(1.seconds)

        assertTrue(r.phone.repliesTo(0xE0, 256).isEmpty(), "no ack")
        assertNull(r.glasses.view.value.hub, "app slot dropped")
        assertEquals(1, r.glasses.view.value.slotDrops)
        assertTrue(r.world.env.log().any { it is SimRecord.Dropped && it.reason == DropReason.MsgIdOverflow })
        assertFalse(r.phone.disconnected(), "link stays up")

        // 255 is still a single byte for the firmware (§3) and is answered.
        r.phone.send(Req.HUB, Req.hubLaunch(255))
        delay(1.seconds)
        assertEquals(1, r.phone.repliesTo(0xE0, 255).size)
    }

    @Test
    fun keepaliveWedgeStopsAcksButKeepsLinkAndSlot() = runTest {
        val r = rig()
        r.world.faults.wedgeKeepaliveAcks(r.glasses)
        r.phone.send(Req.HUB, Req.hubKeepalive(3))
        r.phone.send(Req.DEV_SETTINGS_TX, Req.syncTrigger(4))
        r.phone.send(Req.HUB, Req.hubText(5, "probe")) // the fix-12 probe: an acked text re-push
        delay(1.seconds)

        assertTrue(r.phone.repliesTo(0xE0, 3).isEmpty(), "Hub keepalive not acked")
        assertTrue(r.phone.repliesTo(0x80, 4).isEmpty(), "sync trigger not acked")
        assertEquals(1, r.phone.repliesTo(0xE0, 5).size, "probe acked")
        assertEquals("probe", r.glasses.view.value.hub?.text(1))
        assertFalse(r.phone.disconnected())

        r.world.faults.wedgeKeepaliveAcks(r.glasses, wedged = false)
        r.phone.send(Req.HUB, Req.hubKeepalive(6))
        delay(1.seconds)
        assertEquals(HubService.KEEPALIVE_ACK, r.phone.repliesTo(0xE0, 6).single().int(1))
    }

    @Test
    fun ackLatencyFollowsTheMeasuredMedians() = runTest {
        val r = rig()
        r.phone.send(Req.HUB, Req.hubText(3, "x"))
        delay(SimTimings().textAck - 1.milliseconds)
        assertTrue(r.phone.repliesTo(0xE0, 3).isEmpty(), "not before 62 ms")
        delay(2.milliseconds)
        assertEquals(1, r.phone.repliesTo(0xE0, 3).size)
    }

    @Test
    fun longBodyBlockDropsTheLinkAtSupervisionTimeout() = runTest {
        val r = rig()
        r.world.faults.signalLoss(r.glasses.right, 8.seconds)
        delay(5.seconds)
        assertFalse(r.phone.disconnected(), "still within supervision timeout")
        delay(2.seconds)
        val drop = r.link.history().filterIsInstance<GattEvent.Disconnected>().single()
        assertEquals(SimTimings.HCI_CONNECTION_TIMEOUT, drop.reason.code)
        assertFalse(drop.reason.byLocal)
        assertNull(r.glasses.view.value.hub, "page lost with the link")
    }

    @Test
    fun forwardsInputFromTheRightLensWhileAPageIsUp() = runTest {
        val r = rig()
        assertTrue(r.glasses.input(ForwardedInput.DoubleClick, InputSource.Ring))
        delay(1.seconds)
        val event = r.phone.received().single { it.service == G2Svc.notify(0xE0) }
        val sys = PbReader.read(event.payload)?.message(13)?.message(3)
        assertEquals(3, sys?.int(1), "DOUBLE_CLICK")
        assertEquals(2, sys?.int(2), "from the ring")

        r.phone.send(Req.HUB, PbWriter().varint(1, 9).varint(2, 3).msg(11, PbWriter()))
        delay(1.seconds)
        assertFalse(r.glasses.input(ForwardedInput.Click), "no page, nothing forwarded")
    }

    @Test
    fun hubPageEndsAfterSessionTimeoutWithoutTraffic() = runTest {
        val r = rig()
        delay(25.seconds)
        assertNull(r.glasses.view.value.hub)
        assertEquals(1, r.glasses.view.value.slotDrops)
    }
}
