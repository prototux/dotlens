package net.prototux.dotlens.device.g1.ports

import kotlin.time.Duration.Companion.milliseconds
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
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.Lc3Decoder
import net.prototux.dotlens.core.device.audio.Lc3DecoderFactory
import net.prototux.dotlens.core.device.audio.Lc3Params
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Transport

/**
 * The G1 microphone, on the right arm: `F1 seq` and ten LC3 frames of 20 bytes (MentraOS `G1.kt`). It also
 * streams by itself while the wearer holds Even AI, where switching it on again changes nothing, so [hub] and [native]
 * are the same. On for the first listener, off after the last. Never switched on on the left arm: nothing could switch
 * it off again (firmware 1.6.6).
 */
internal class G1Mic(
    private val transport: G1Transport,
    private val decoders: Lc3DecoderFactory,
    private val log: (String) -> Unit,
    /** Runs its argument with no text on the lens: over some screens the microphone does not open. */
    private val aside: suspend (suspend () -> PortResult) -> PortResult = { it() },
) : MicPort {
    private val packets = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val control = Mutex()
    private var users = 0

    override val hub: AudioIn = object : AudioIn {
        override val name = "glasses"
        override fun capture(): Flow<Pcm16k> = listen()
    }
    override val native: AudioIn get() = hub

    /** Never blocks the link host. */
    fun feed(lens: Lens, bytes: ByteArray) {
        if (lens == Lens.Right) packets.tryEmit(bytes)
    }

    suspend fun revive(lens: Lens): PortResult =
        if (lens == Lens.Right && control.withLock { users > 0 }) transport.revive(lens, listOf(G1Frames.mic(true))) else PortResult.Ok

    private fun listen(): Flow<Pcm16k> = channelFlow {
        val decoder = decoders.create()
        var on = false
        try {
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    var last = -1
                    packets.collect { p ->
                        val seq = p.getOrNull(1)?.toInt()?.and(0xFF) ?: return@collect
                        val lost = if (last < 0) 0 else (seq - last - 1) and 0xFF
                        if (seq == last) return@collect
                        last = seq
                        send(decode(decoder, p, if (lost <= MAX_CONCEALED) lost else 0))
                    }
                }
                // Not cancellable: else a cancelled capture could leave the glasses listening.
                withContext(NonCancellable) {
                    acquire()
                    on = true
                }
            }
        } finally {
            withContext(NonCancellable) { if (on) release() }
            decoder.close()
        }
    }

    /** Keeps the microphone on until [letGo]; false when it did not open. */
    suspend fun hold(): Boolean = try {
        acquire()
        true
    } catch (e: AudioException) {
        log("G1 mic: ${e.message}")
        false
    }

    suspend fun letGo() = release()

    private suspend fun acquire() = control.withLock {
        if (users == 0) {
            var r = switch(true)
            if (r is PortResult.Rejected) r = aside { switch(true) }
            if (r != PortResult.Ok) throw AudioException("glasses mic did not turn on: $r")
        }
        users++
    }

    private suspend fun release() = control.withLock {
        if (--users > 0) return@withLock
        switch(false).also { if (it != PortResult.Ok) log("G1 mic off: $it") }
        // Opened again before the capture has ended, it says yes and stays closed.
        delay(ENDING)
    }

    private suspend fun switch(on: Boolean): PortResult = transport.one(Lens.Right, G1Frames.mic(on))

    private fun decode(decoder: Lc3Decoder, packet: ByteArray, lost: Int): Pcm16k {
        val frames = (packet.size - HEADER) / FRAME_BYTES
        val concealed = lost * FRAMES
        val out = ShortArray((concealed + frames) * Lc3Params.FRAME_SAMPLES)
        for (i in 0 until concealed + frames) {
            val pcm = if (i < concealed) decoder.decode(null) else try {
                decoder.decode(packet, HEADER + (i - concealed) * FRAME_BYTES, FRAME_BYTES)
            } catch (e: IllegalArgumentException) {
                decoder.decode(null)
            }
            pcm.copyInto(out, i * Lc3Params.FRAME_SAMPLES)
        }
        return Pcm16k(out)
    }

    private companion object {
        val ENDING = 150.milliseconds
        const val HEADER = 2
        const val FRAME_BYTES = 20
        const val FRAMES = 10

        /** Longer gaps (0.3 s) are a dropout, not a lost packet; filling them would only add delay. */
        const val MAX_CONCEALED = 3
    }
}
