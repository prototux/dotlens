package net.prototux.nothingeven.core.sim.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.audio.Lc3Decoder
import net.prototux.nothingeven.core.device.audio.Lc3Params
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.sim.G2Gatt
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.GlassesSimConfig
import net.prototux.nothingeven.core.sim.PbReader
import net.prototux.nothingeven.core.sim.Req
import net.prototux.nothingeven.core.sim.SimGattLink
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.TestPhone
import net.prototux.nothingeven.core.sim.varint
import net.prototux.nothingeven.device.g2.audio.G2Mic
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport

/**
 * The driver's [G2Mic] against the sim's microphone model: switch frames, the sim's reply, and the stream from
 * both lenses decoded once. Relies on three sim hooks outside this package: `SimMic.AUDIO_NOTIFY` in
 * `G2Gatt.ALL`, `G2Firmware.mic = SimMic(env, view, timings.nativeAck)` with HubService routing cmd 15 to
 * `fw.mic.handle(req)`, and `GlassesSim` calling `firmware.mic.attach(left, right)`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MicOnSimTest {
    /** Sends [G2Request]s through a bare [TestPhone] and waits for the sim's reply, like the link host would. */
    private class PhoneTransport(private val phone: TestPhone) : G2Transport {
        private var nextId = 100 // clear of the msgIds the tests use directly

        override suspend fun send(request: G2Request): G2Reply {
            val id = nextId++
            phone.send((request.sid shl 8) or REQUEST_FLAGS, request.build(id))
            val deadline = request.timeout ?: 1.seconds
            var waited = Duration.ZERO
            while (waited < deadline) {
                val reply = phone.received().lastOrNull { m ->
                    m.service == (request.sid shl 8) && PbReader.read(m.payload)?.varint(2) == id.toLong()
                }
                if (reply != null) return G2Reply.Replied(G2Decoder.decode(AaMessage(AaFrame.TYPE_RSP, 0, request.sid, 0, reply.payload)))
                delay(POLL)
                waited += POLL
            }
            return G2Reply.TimedOut
        }
    }

    /** Frame contents are the sim's synthetic bytes, so decoding just tags each frame with its first byte. */
    private class TaggingDecoder : Lc3Decoder {
        override fun decode(frame: ByteArray?, offset: Int, length: Int) =
            ShortArray(Lc3Params.FRAME_SAMPLES) { frame?.get(offset)?.toShort() ?: 0 }

        override fun close() {}
    }

    private suspend fun connect(link: SimGattLink) {
        val r = link.connect(ConnectOpts(attempts = 1, notify = setOf(G2Gatt.NOTIFY, SimMic.AUDIO_NOTIFY)))
        assertIs<ConnectResult.Connected>(r)
        link.requestMtu(MTU)
    }

    private suspend fun notes(world: SimWorld): List<String> =
        world.env.log().filterIsInstance<SimRecord.Note>().map { it.text }.filter { it.startsWith("mic") }

    @Test
    fun theDriverSwitchesTheSimMicAndDecodesBothLensesOnce() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world, GlassesSimConfig(requireAuth = false))
        val right = world.central().link(glasses.config.rightAddr)
        val left = world.central().link(glasses.config.leftAddr)
        connect(right)
        connect(left)
        val phone = TestPhone(right)
        phone.send(Req.HUB, Req.hubLaunch(1))
        advanceTimeBy(1.seconds)

        val mic = G2Mic(PhoneTransport(phone), { TaggingDecoder() }, 1.seconds, timeSource = testScheduler.timeSource)
        val audioPackets = mutableListOf<ByteArray>()
        for (link in listOf(left, right)) {
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                link.events.collect { e ->
                    if (e is GattEvent.Notify && e.ch == SimMic.AUDIO_NOTIFY) {
                        audioPackets += e.bytes
                        mic.feed(e.bytes)
                    }
                }
            }
        }

        val chunks = mutableListOf<Pcm16k>()
        val capture = launch { mic.hub.capture().collect { chunks += it } }
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf("mic on"), notes(world))
        // Both lenses sent every packet; each was decoded once, five frames each.
        assertTrue(chunks.size >= 15, "only ${chunks.size} chunks in 1 s")
        assertEquals(2 * chunks.size, audioPackets.size)
        assertTrue(chunks.all { it.samples.size == 5 * Lc3Params.FRAME_SAMPLES })
        assertEquals(chunks.size, chunks.map { it.samples[0] }.toSet().size)

        capture.cancelAndJoin()
        advanceTimeBy(1.seconds)
        assertEquals(listOf("mic on", "mic off"), notes(world))
        val after = audioPackets.size
        advanceTimeBy(1.seconds)
        assertEquals(after, audioPackets.size)
    }

    @Test
    fun theMicStopsWithThePage() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world, GlassesSimConfig(requireAuth = false))
        val right = world.central().link(glasses.config.rightAddr)
        connect(right)
        val phone = TestPhone(right)
        phone.send(Req.HUB, Req.hubLaunch(1))
        advanceTimeBy(1.seconds)
        val mic = G2Mic(PhoneTransport(phone), { TaggingDecoder() }, 1.seconds, timeSource = testScheduler.timeSource)
        val capture = launch { mic.hub.capture().collect {} }
        advanceTimeBy(500.milliseconds)
        phone.send(Req.HUB, Req.generic(SHUTDOWN, 99))
        advanceTimeBy(1.seconds)
        assertEquals(listOf("mic on", "mic stopped: the page is gone"), notes(world))
        capture.cancelAndJoin()
    }

    private companion object {
        const val MTU = 247
        const val REQUEST_FLAGS = 0x20
        const val SHUTDOWN = 9
        val POLL = 10.milliseconds
    }
}
