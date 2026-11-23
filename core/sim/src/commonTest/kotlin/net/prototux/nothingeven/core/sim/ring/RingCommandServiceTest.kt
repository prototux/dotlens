package net.prototux.nothingeven.core.sim.ring

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import net.prototux.nothingeven.core.sim.RingGatt
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.RingSimConfig
import net.prototux.nothingeven.core.sim.SimGattLink
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.ring.RingAssembler
import net.prototux.nothingeven.device.g2.ring.RingAssembly
import net.prototux.nothingeven.device.g2.ring.RingFragments
import net.prototux.nothingeven.device.g2.ring.RingFrame
import net.prototux.nothingeven.device.g2.ring.RingHealth

/** The sim's R1 command channel, driven by hand with the :device:g2 ring codec. */
@OptIn(ExperimentalCoroutinesApi::class)
class RingCommandServiceTest {
    private val opts = ConnectOpts(attempts = 1, attemptTimeout = 1.seconds, notify = setOf(RingGatt.NOTIFY))

    private suspend fun SimGattLink.send(frame: RingFrame) {
        for (f in RingFragments.split(frame.encode(), chunk = 15)) {
            assertEquals(WriteStatus.Ok, write(RingGatt.WRITE, f, WriteMode.WithoutResponse))
        }
    }

    private suspend fun SimGattLink.pairAuth(seq: Int = 1) = send(RingFrame.pairAuth(seq))

    private suspend fun SimGattLink.deviceInfo(seq: Int) = send(RingFrame.system(RingFrame.SUB_DEVICE_INFO, seq))

    private suspend fun SimGattLink.answers(): List<RingFrame> {
        val asm = RingAssembler()
        return history().filterIsInstance<GattEvent.Notify>().filter { it.ch == RingGatt.NOTIFY }
            .mapNotNull { (asm.feed(it.bytes) as? RingAssembly.Complete)?.frame }
            .map { assertIs<RingFrame.Parsed.Frame>(RingFrame.parse(it)).also { p -> assertTrue(p.crcOk) }.frame }
    }

    @Test
    fun nothingIsAnsweredBeforePairAuth() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world)
        val link = world.central().link(ring.addr)
        assertIs<ConnectResult.Connected>(link.connect(opts))

        link.deviceInfo(seq = 1)
        testScheduler.advanceTimeBy(1.seconds)
        assertEquals(emptyList(), link.answers())

        link.pairAuth(seq = 2)
        link.deviceInfo(seq = 3)
        testScheduler.advanceTimeBy(1.seconds)
        val answers = link.answers()
        assertEquals(listOf(2, 3), answers.map { it.seq })
        assertTrue(answers.all { it.status == RingFrame.STATUS_ACK })
        assertEquals("2.2.0.0014", answers.last().data.copyOf(16).decodeToString().trimEnd('\u0000'))
    }

    @Test
    fun onlyCorrectlyFramedRequestsAreAnswered() = runTest {
        // Hardware test 1: v1's framing (command 8 as the command byte, no role byte, MODBUS inner CRC, reflected
        // CRC-32C batch id) was never answered. Each mistake alone must stay unanswered too.
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world)
        val link = world.central().link(ring.addr)
        assertIs<ConnectResult.Connected>(link.connect(opts))
        val good = RingFrame.pairAuth(1).encode()
        val noRole = RingFrame.system(RingFrame.SUB_PAIR_AUTH, 2).encode()
        val oldLayout = RingFrame(RingFrame.MODULE_SYSTEM, RingFrame.SUB_PAIR_AUTH, 0, seq = 3, data = byteArrayOf(1)).encode()
        val modbus = RingFrame.pairAuth(4).encodeFromRing()
        for (bad in listOf(noRole, oldLayout, modbus)) {
            assertEquals(WriteStatus.Ok, link.write(RingGatt.WRITE, RingFragments.split(bad).single(), WriteMode.WithoutResponse))
        }
        val wrongBatch = RingFragments.split(good).single().also { it[1] = (it[1] + 1).toByte() }
        link.write(RingGatt.WRITE, wrongBatch, WriteMode.WithoutResponse)
        testScheduler.advanceTimeBy(1.seconds)
        assertEquals(emptyList(), link.answers())
        assertTrue(link.history().any { it is GattEvent.Notify && it.bytes.size == 6 }, "a bad batch id gets a transport error")

        link.pairAuth(seq = 5)
        testScheduler.advanceTimeBy(1.seconds)
        assertEquals(listOf(5), link.answers().map { it.seq })
    }

    @Test
    fun aLargeHealthRecordIsFragmentedToTheConnectionMtu() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world)
        val slots = (0 until 144).map { RingSimHealth.Slot(it, it + 1, 2, 3) }
        val payload = RingSimHealth.activity(0, 0, slots)
        ring.setHealth(RingHealth.ACTIVITY, payload)
        val link = world.central().link(ring.addr)
        assertIs<ConnectResult.Connected>(link.connect(opts))

        link.pairAuth()
        link.send(RingFrame(RingFrame.MODULE_HEALTH, RingHealth.ACTIVITY, RingHealth.HEALTH_SUB_DAILY, seq = 2))
        testScheduler.advanceTimeBy(1.seconds)

        val notifies = link.history().filterIsInstance<GattEvent.Notify>()
        assertTrue(notifies.all { it.bytes.size <= 20 }, "MTU 23: at most 20 B per notification")
        assertEquals(payload.toList(), link.answers().last().data.toList())
    }

    @Test
    fun aRingAsleepWhileConnectedDropsTheLink() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world, RingSimConfig(sleepAfterIdle = 60.seconds, sleepWhileConnected = true))
        val link = world.central().link(ring.addr)
        assertIs<ConnectResult.Connected>(link.connect(opts))

        testScheduler.advanceTimeBy(30.seconds)
        link.pairAuth() // traffic restarts the idle time
        testScheduler.advanceTimeBy(45.seconds)
        assertFalse(ring.isAsleep())
        testScheduler.advanceTimeBy(20.seconds)
        assertTrue(ring.isAsleep())
        assertTrue(link.history().any { it is GattEvent.Disconnected })
    }
}
