package net.prototux.nothingeven.core.providers.audio

import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk

// The audio types are :core:device's (shared with the microphones and players); HTTP and WebSocket bodies carry
// them as signed 16-bit little-endian bytes, converted here.

private const val SAMPLES_PER_MS = Pcm16k.SAMPLE_RATE / 1000

/** [ms] of digital silence. */
fun Pcm16k.Companion.silence(ms: Int): Pcm16k = Pcm16k(ShortArray(ms * SAMPLES_PER_MS))

/** The samples as signed 16-bit little-endian bytes (WAV data, lapin's mic frames). */
fun Pcm16k.leBytes(): ByteArray = samples.toLeBytes()

fun PcmChunk.leBytes(): ByteArray = samples.toLeBytes()

/** 16 kHz mono from little-endian bytes; an odd trailing byte (half a sample) is dropped. */
fun pcm16kOfLe(bytes: ByteArray): Pcm16k = Pcm16k(bytes.toShorts(bytes.size / 2))

/** A chunk from little-endian bytes, cut to whole frames of [channels] samples. */
fun pcmChunkOfLe(bytes: ByteArray, rate: Int, channels: Int = 1): PcmChunk {
    val samples = bytes.size / 2
    return PcmChunk(bytes.toShorts(samples - samples % channels), rate, channels)
}

private fun ShortArray.toLeBytes(): ByteArray {
    val out = ByteArray(size * 2)
    for (i in indices) {
        val s = this[i].toInt()
        out[2 * i] = s.toByte()
        out[2 * i + 1] = (s shr 8).toByte()
    }
    return out
}

private fun ByteArray.toShorts(count: Int): ShortArray =
    ShortArray(count) { i -> ((this[2 * i].toInt() and 0xFF) or (this[2 * i + 1].toInt() shl 8)).toShort() }
