package net.prototux.nothingeven.device.g2.audio

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import net.prototux.nothingeven.core.device.audio.Lc3Params

/**
 * Drops repeated G2 mic packets: both lenses often send the same `…6402` notification, and a packet identical to
 * a recent one is a repeat (`PROTOCOL_V2.md` §6). Ported from evenapp v1 `android/…/audio/Lc3.kt`
 * (`MicPacketFilter`), comparing contents instead of hashes. Not thread-safe: one per stream.
 */
class MicPacketFilter(private val window: Duration = WINDOW) {
    private val recent = ArrayDeque<Pair<ByteArray, Duration>>()

    /** False for a packet shorter than one frame or seen within [window] before [now]. */
    fun accept(packet: ByteArray, now: Duration): Boolean {
        if (packet.size < Lc3Params.FRAME_BYTES) return false
        while (recent.isNotEmpty() && now - recent.first().second > window) recent.removeFirst()
        if (recent.any { it.first.contentEquals(packet) }) return false
        recent.addLast(packet to now)
        if (recent.size > REMEMBERED) recent.removeFirst()
        return true
    }

    companion object {
        /** v1's values: two lenses' copies arrive well within 400 ms; 16 packets cover it at ~20 packets/s. */
        val WINDOW: Duration = 400.milliseconds
        const val REMEMBERED = 16

        /** Start of every whole frame in a packet; trailing bytes short of a frame are ignored. */
        fun frameOffsets(size: Int): IntProgression = 0..size - Lc3Params.FRAME_BYTES step Lc3Params.FRAME_BYTES
    }
}
