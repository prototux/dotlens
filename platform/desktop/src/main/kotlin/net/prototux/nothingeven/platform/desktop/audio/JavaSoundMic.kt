package net.prototux.nothingeven.platform.desktop.audio

import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k

/**
 * The desktop microphone through javax.sound, opened at 16 kHz mono (PipeWire's and PulseAudio's ALSA plugins
 * resample). [mixer] is a name from [devices] (v1 `audio.device`); null is the system default.
 */
class JavaSoundMic(private val mixer: String? = null) : AudioIn {
    override val name: String = "desktop"

    override fun capture(): Flow<Pcm16k> = flow {
        val format = PcmBytes.format(Pcm16k.SAMPLE_RATE, 1)
        val line = PcmBytes.line(TargetDataLine::class.java, format, mixer)
        try {
            try {
                line.open(format, BUFFER_BYTES)
            } catch (e: LineUnavailableException) {
                throw AudioException("cannot open the microphone: ${e.message}", e)
            }
            line.start()
            val buffer = ByteArray(CHUNK_BYTES)
            while (true) {
                currentCoroutineContext().ensureActive()
                // Blocks until the chunk is full (20 ms), so cancellation is seen within one chunk.
                val n = line.read(buffer, 0, buffer.size)
                if (n > 0) emit(Pcm16k(PcmBytes.toShorts(buffer, n)))
                if (!line.isOpen) throw AudioException("the microphone was closed")
            }
        } finally {
            line.stop()
            line.close()
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        private const val CHUNK_MS = 20
        private const val CHUNK_BYTES = Pcm16k.SAMPLE_RATE / 1000 * CHUNK_MS * 2
        private const val BUFFER_BYTES = CHUNK_BYTES * 10

        /** Mixer names that offer a microphone line. */
        fun devices(): List<String> = PcmBytes.mixers(TargetDataLine::class.java)
    }
}
