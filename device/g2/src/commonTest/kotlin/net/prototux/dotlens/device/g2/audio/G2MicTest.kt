package net.prototux.nothingeven.device.g2.audio

import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.evenhub_main_msg_ctx
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.Lc3Decoder
import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.Lc3Params
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport

@OptIn(ExperimentalCoroutinesApi::class)
class G2MicTest {
    /** Each decoded frame repeats the frame's first byte, so tests can tell frames apart; a null frame gives -1. */
    private class FakeDecoders(private val reject: Byte? = null) : Lc3DecoderFactory {
        val made = mutableListOf<FakeDecoder>()

        override fun create(): Lc3Decoder = FakeDecoder(reject).also { made += it }
    }

    private class FakeDecoder(private val reject: Byte?) : Lc3Decoder {
        var closed = false

        override fun decode(frame: ByteArray?, offset: Int, length: Int): ShortArray {
            check(!closed) { "decode after close" }
            val first = frame?.get(offset)
            require(first == null || first != reject) { "rejected" }
            return ShortArray(Lc3Params.FRAME_SAMPLES) { first?.toShort() ?: CONCEALED }
        }

        override fun close() {
            closed = true
        }
    }

    private companion object {
        const val CONCEALED: Short = -1
    }

    /** Five 40-byte frames whose first bytes are n, n+1, ... n+4. */
    private fun packet(n: Int) = ByteArray(5 * Lc3Params.FRAME_BYTES) { (n + it / Lc3Params.FRAME_BYTES).toByte() }

    /** The on/off value of every mic control the glasses received, checking where each went. */
    private fun switches(t: FakeTransport): List<Boolean> = t.sent.map { s ->
        assertEquals(ServiceTable.EVENHUB, s.request.sid)
        assertEquals(Lens.Right, s.request.lens)
        val msg = evenhub_main_msg_ctx.ADAPTER.decode(s.payload)
        assertEquals(EvenHub_Cmd_List.APP_REQUEST_AUDIO_CTR_PACKET, msg.Cmd)
        msg.AudioCtrCommand!!.AudoFuncEn == 1
    }

    private fun TestScope.mic(t: FakeTransport, decoders: FakeDecoders = FakeDecoders()) =
        G2Mic(t, decoders, 1.seconds, timeSource = testScheduler.timeSource)

    @Test
    fun theHubMicIsSwitchedOnForACaptureAndOffAfterIt() = runTest {
        val t = FakeTransport()
        val decoders = FakeDecoders()
        val mic = mic(t, decoders)
        val got = mutableListOf<Pcm16k>()
        val job = launch { mic.hub.capture().collect { got += it } }
        runCurrent()
        assertEquals(listOf(true), switches(t))

        mic.feed(packet(10))
        mic.feed(packet(10)) // the other lens's copy
        mic.feed(packet(20))
        runCurrent()
        assertEquals(2, got.size)
        assertEquals(5 * Lc3Params.FRAME_SAMPLES, got[0].samples.size)
        assertEquals(listOf<Short>(10, 11, 12, 13, 14), (0 until 5).map { got[0].samples[it * Lc3Params.FRAME_SAMPLES] })
        assertEquals(20, got[1].samples[0].toInt())

        job.cancelAndJoin()
        assertEquals(listOf(true, false), switches(t))
        assertTrue(decoders.made.single().closed)
    }

    @Test
    fun aCaptureCancelledWhileTheMicSwitchesOnStillSwitchesItOff() = runTest {
        val t = FakeTransport()
        val slow = object : G2Transport {
            // Written at once, answered later: cancelling meanwhile leaves the glasses' mic on.
            override suspend fun send(request: G2Request): G2Reply = t.send(request).also { delay(300.milliseconds) }
        }
        val mic = G2Mic(slow, FakeDecoders(), 1.seconds, timeSource = testScheduler.timeSource)
        val job = launch { mic.hub.capture().collect {} }
        advanceTimeBy(100.milliseconds)
        job.cancelAndJoin()
        assertEquals(listOf(true, false), switches(t), "the switch-on completed, so the switch-off follows")
    }

    @Test
    fun twoCapturesShareOneSwitch() = runTest {
        val t = FakeTransport()
        val mic = mic(t)
        val a = launch { mic.hub.capture().collect {} }
        val b = launch { mic.hub.capture().collect {} }
        runCurrent()
        a.cancelAndJoin()
        assertEquals(listOf(true), switches(t))
        b.cancelAndJoin()
        assertEquals(listOf(true, false), switches(t))
    }

    @Test
    fun aRefusedSwitchFailsTheCaptureAndLeavesTheMicOff() = runTest {
        val refused = PbWriter().varint(1, 16).varint(2, 1).message(19, PbWriter().varint(1, 14)).encode()
        val t = FakeTransport { FakeTransport.reply(ServiceTable.EVENHUB, refused) }
        val decoders = FakeDecoders()
        val mic = mic(t, decoders)
        assertFailsWith<AudioException> { mic.hub.capture().first() }
        assertEquals(listOf(true), switches(t))
        assertTrue(decoders.made.single().closed)
    }

    @Test
    fun aLinkThatIsDownFailsTheCapture() = runTest {
        val t = FakeTransport { G2Reply.Failed(PortResult.NotConnected) }
        assertFailsWith<AudioException> { mic(t).hub.capture().first() }
    }

    @Test
    fun aMissingReplyStillStreams() = runTest {
        val t = FakeTransport { G2Reply.TimedOut }
        val mic = mic(t)
        val got = mutableListOf<Pcm16k>()
        val job = launch { mic.hub.capture().collect { got += it } }
        runCurrent()
        mic.feed(packet(1))
        runCurrent()
        assertEquals(1, got.size)
        job.cancelAndJoin()
    }

    @Test
    fun theNativeStreamNeverSwitchesTheMic() = runTest {
        val t = FakeTransport()
        val mic = mic(t)
        val got = mutableListOf<Pcm16k>()
        val job = launch { mic.native.capture().collect { got += it } }
        runCurrent()
        mic.feed(packet(1))
        runCurrent()
        job.cancelAndJoin()
        assertEquals(1, got.size)
        assertTrue(t.sent.isEmpty())
    }

    @Test
    fun aRepeatAfterTheWindowIsKept() = runTest {
        val mic = mic(FakeTransport())
        val got = mutableListOf<Pcm16k>()
        val job = launch { mic.native.capture().collect { got += it } }
        runCurrent()
        mic.feed(packet(1))
        advanceTimeBy(MicPacketFilter.WINDOW + 1.milliseconds)
        mic.feed(packet(1))
        runCurrent()
        job.cancelAndJoin()
        assertEquals(2, got.size)
    }

    @Test
    fun aFrameLc3RejectsIsConcealed() = runTest {
        val mic = mic(FakeTransport(), FakeDecoders(reject = 12))
        val got = mutableListOf<Pcm16k>()
        val job = launch { mic.native.capture().collect { got += it } }
        runCurrent()
        mic.feed(packet(10))
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf<Short>(10, 11, CONCEALED, 13, 14), (0 until 5).map { got.single().samples[it * Lc3Params.FRAME_SAMPLES] })
    }

    @Test
    fun rearmTurnsTheMicOffAndOnAgainOnlyWhileListening() = runTest {
        val t = FakeTransport()
        val mic = mic(t)
        mic.rearm()
        assertTrue(t.sent.isEmpty())

        val job = launch { mic.hub.capture().collect {} }
        runCurrent()
        val before = testScheduler.currentTime
        mic.rearm()
        assertTrue(testScheduler.currentTime - before >= MicMessages.REARM_GAP.inWholeMilliseconds)
        assertEquals(listOf(true, false, true), switches(t))
        job.cancelAndJoin()
        assertEquals(listOf(true, false, true, false), switches(t))
    }

    @Test
    fun theControlFrameMatchesV1() {
        // v1 V2.kt HubExtra.mic: {1:15, 2:m, 18:{1:1}}, used on hardware.
        assertContentEquals(
            byteArrayOf(0x08, 0x0f, 0x10, 0x07, 0x92.toByte(), 0x01, 0x02, 0x08, 0x01),
            MicMessages.control(7, on = true),
        )
        assertEquals(0, evenhub_main_msg_ctx.ADAPTER.decode(MicMessages.control(7, on = false)).AudioCtrCommand!!.AudoFuncEn)
    }

    @Test
    fun shortPacketsAreDropped() {
        assertTrue(!MicPacketFilter().accept(ByteArray(Lc3Params.FRAME_BYTES - 1), 0.seconds))
        assertEquals(listOf(0, 40), MicPacketFilter.frameOffsets(2 * Lc3Params.FRAME_BYTES + 7).toList())
    }
}
