package net.prototux.nothingeven.device.g2.audio

import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Lc3Decoder
import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.Lc3Params
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport

/**
 * The G2 microphone: LC3 notifications on `…6402` from both lenses (`G2Gatt.AUDIO_NOTIFY`, not AA-framed), fed in
 * by the link host through [feed], deduplicated and decoded to 16 kHz PCM. Behaviour ported from evenapp v1
 * `android/…/audio/Audio.kt` (`GlassesMicSource`) and `host/AppHost.kt` (reference-counted mic control).
 *
 * Every collector gets its own decoder and filter; the EvenHub switch is shared: on for the first [hub]
 * collector, off after the last.
 */
class G2Mic(
    private val transport: G2Transport,
    private val decoders: Lc3DecoderFactory,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : MicPort {
    // Notifications arrive ~20/s per lens (v1 docs/AUDIO.md); a collector more than ~1.5 s behind loses the oldest.
    private val packets = MutableSharedFlow<ByteArray>(extraBufferCapacity = PACKET_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val control = Mutex()
    private var users = 0

    /**
     * Mic armed with EvenHub cmd 15. Needs one of our EvenHub pages up (`PROTOCOL_V2.md` §6): the glasses drop
     * the command otherwise. After a page relaunch or a reconnect call [rearm] (or register [reviveMic]).
     */
    override val hub: AudioIn = stream("glasses", arm = true)

    /**
     * Listens without arming: during native Even AI, Conversate or Translate the firmware opens the mic itself
     * and streams until the app exits (`PROTOCOL_NATIVE.md` §1.5, inferred, unverified on hardware). Pair with
     * [FallbackAudioIn] in case nothing arrives.
     */
    override val native: AudioIn = stream("glasses (native)", arm = false)

    /** One `…6402` notification from either lens (both carry the same stream); never blocks the link host. */
    fun feed(bytes: ByteArray) {
        packets.tryEmit(bytes)
    }

    /** Off, [MicMessages.REARM_GAP], on, when anything is listening on [hub]. Ok when nothing is. */
    suspend fun rearm(purpose: FramePurpose = FramePurpose.Content): PortResult = control.withLock {
        if (users == 0) return PortResult.Ok
        switch(false, purpose)
        delay(MicMessages.REARM_GAP)
        switch(true, purpose)
    }

    /** Revive step (Hub mode): must run after the page is laid out again, since the mic dies with the page. */
    val reviveMic: StepAction = revive@{ lens ->
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("EvenHub control goes to the right lens")
        when (val r = rearm(FramePurpose.Init)) {
            PortResult.Ok -> StepOutcome.Passed
            else -> StepOutcome.Failed(r.toString())
        }
    }

    private fun stream(name: String, arm: Boolean): AudioIn = object : AudioIn {
        override val name: String = name

        override fun capture(): Flow<Pcm16k> = channelFlow {
            val decoder = decoders.create()
            var armed = false
            try {
                // Returns only once the collector below has ended, so the decoder is never closed under it.
                coroutineScope {
                    val filter = MicPacketFilter()
                    val clock = timeSource.markNow()
                    // Subscribed before the mic is switched on, so the first packets are not lost.
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        packets.collect { p -> if (filter.accept(p, clock.elapsedNow())) send(decodePacket(decoder, p)) }
                    }
                    // Not cancellable: a capture cancelled while the switch-on is in flight would leave the
                    // glasses' mic on with nobody to switch it off (P4 review).
                    if (arm) {
                        withContext(NonCancellable) {
                            acquire()
                            armed = true
                        }
                    }
                }
            } finally {
                withContext(NonCancellable) { if (armed) release() }
                decoder.close()
            }
        }
    }

    /** Throws [AudioException] when the glasses refuse or the link is down; a missing reply is only logged. */
    private suspend fun acquire() {
        control.withLock {
            if (users == 0) {
                val r = switch(true)
                if (r != PortResult.Ok) throw AudioException("glasses mic did not turn on: $r")
            }
            users++
        }
    }

    private suspend fun release() {
        control.withLock {
            users--
            if (users == 0) switch(false)
        }
    }

    private suspend fun switch(on: Boolean, purpose: FramePurpose = FramePurpose.Content): PortResult {
        val request = G2Request(ServiceTable.EVENHUB, Lens.Right, timeout = timeout, purpose = purpose) { MicMessages.control(it, on) }
        val reply = transport.send(request)
        // v1 saw the stream start whether or not a reply came; a silent mic is the fallback's problem.
        if (reply == G2Reply.TimedOut) {
            log("G2 mic: no reply to mic ${if (on) "on" else "off"}")
            return PortResult.Ok
        }
        return MicMessages.result(reply).also { if (it != PortResult.Ok) log("G2 mic ${if (on) "on" else "off"}: $it") }
    }

    private companion object {
        const val PACKET_BUFFER = 64

        /** Five frames per packet; a frame LC3 rejects is concealed so the timing stays intact. */
        fun decodePacket(decoder: Lc3Decoder, packet: ByteArray): Pcm16k {
            val offsets = MicPacketFilter.frameOffsets(packet.size)
            val out = ShortArray(offsets.count() * Lc3Params.FRAME_SAMPLES)
            for ((i, off) in offsets.withIndex()) {
                val pcm = try {
                    decoder.decode(packet, off, Lc3Params.FRAME_BYTES)
                } catch (e: IllegalArgumentException) {
                    decoder.decode(null)
                }
                pcm.copyInto(out, i * Lc3Params.FRAME_SAMPLES)
            }
            return Pcm16k(out)
        }
    }
}
