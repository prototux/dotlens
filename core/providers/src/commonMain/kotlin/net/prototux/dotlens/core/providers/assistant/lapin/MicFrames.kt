package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.device.audio.Pcm16k

/**
 * Re-cuts the microphone into frames of exactly [samples] (the phone mic delivers 50 ms chunks, lapin's
 * PROTOCOL.md asks for 20-40 ms); what is left when the microphone ends goes out as a last, shorter frame.
 */
internal fun Flow<Pcm16k>.frames(samples: Int = LapinProtocol.MIC_FRAME_SAMPLES): Flow<Pcm16k> = flow {
    require(samples > 0) { "frame of $samples samples" }
    val buf = ShortArray(samples)
    var filled = 0
    collect { chunk ->
        var i = 0
        while (i < chunk.samples.size) {
            val n = minOf(samples - filled, chunk.samples.size - i)
            chunk.samples.copyInto(buf, filled, i, i + n)
            filled += n
            i += n
            if (filled == samples) {
                emit(Pcm16k(buf.copyOf()))
                filled = 0
            }
        }
    }
    if (filled > 0) emit(Pcm16k(buf.copyOf(filled)))
}
