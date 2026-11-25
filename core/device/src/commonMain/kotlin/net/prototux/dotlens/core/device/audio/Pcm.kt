package net.prototux.nothingeven.core.device.audio

import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Speech input: 16 kHz mono signed 16-bit PCM. The G2 microphone decodes to it and STT providers take it,
 * so microphones resample to it rather than every consumer handling several rates.
 */
class Pcm16k(val samples: ShortArray) {
    val duration: Duration get() = (samples.size * 1_000_000L / SAMPLE_RATE).microseconds

    override fun toString(): String = "Pcm16k(${samples.size} samples)"

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

/**
 * Audio to play: interleaved signed 16-bit PCM at the producer's rate (OpenAI `/audio/speech` with
 * `response_format=pcm` sends 24 kHz mono). A flow may change format between chunks; players reconfigure.
 */
class PcmChunk(val samples: ShortArray, val sampleRate: Int, val channels: Int = 1) {
    init {
        require(sampleRate > 0) { "sample rate $sampleRate" }
        require(channels == 1 || channels == 2) { "$channels channels" }
        require(samples.size % channels == 0) { "${samples.size} samples do not split into $channels channels" }
    }

    override fun toString(): String = "PcmChunk(${samples.size} samples, $sampleRate Hz, $channels ch)"
}

/** A microphone or player that cannot be opened or failed while running (permission, device busy, link down). */
class AudioException(message: String, cause: Throwable? = null) : Exception(message, cause)
