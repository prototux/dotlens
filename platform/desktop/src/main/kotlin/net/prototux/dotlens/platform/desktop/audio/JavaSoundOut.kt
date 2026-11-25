package net.prototux.nothingeven.platform.desktop.audio

import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioOut
import net.prototux.nothingeven.core.device.audio.PcmChunk

/**
 * The desktop speaker through javax.sound. The line is reopened when a chunk changes format. [stop] cancels the
 * playback and flushes the line, which releases a blocked `write` or `drain` (`DataLine` contract); a stopped
 * line would leave `drain` blocked, so the line is never stopped while it is being drained.
 */
class JavaSoundOut(private val mixer: String? = null) : AudioOut {
    private val serial = Mutex()

    @Volatile private var playing: Job? = null

    @Volatile private var line: SourceDataLine? = null

    override suspend fun play(pcm: Flow<PcmChunk>) {
        serial.withLock {
            coroutineScope {
                // A child job, so stop() cancelling it ends this playback without cancelling the caller.
                val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { playOnLine(pcm) }
                playing = job
                job.join()
            }
        }
    }

    private suspend fun playOnLine(pcm: Flow<PcmChunk>) {
        try {
            pcm.collect { chunk ->
                val out = lineFor(chunk)
                val bytes = PcmBytes.toBytes(chunk.samples)
                out.write(bytes, 0, bytes.size)
                currentCoroutineContext().ensureActive()
            }
            line?.drain()
        } finally {
            playing = null
            close()
        }
    }

    override fun stop() {
        playing?.cancel()
        line?.flush()
    }

    private fun lineFor(chunk: PcmChunk): SourceDataLine {
        line?.let { current ->
            val f = current.format
            if (f.sampleRate.toInt() == chunk.sampleRate && f.channels == chunk.channels) return current
            current.drain()
            close()
        }
        val format = PcmBytes.format(chunk.sampleRate, chunk.channels)
        val opened = PcmBytes.line(SourceDataLine::class.java, format, mixer)
        try {
            opened.open(format, chunk.sampleRate * chunk.channels * 2 * BUFFER_MS / 1000)
        } catch (e: LineUnavailableException) {
            throw AudioException("cannot open the speaker: ${e.message}", e)
        }
        opened.start()
        line = opened
        return opened
    }

    private fun close() {
        line?.let {
            it.stop()
            it.close()
        }
        line = null
    }

    companion object {
        /** Line buffer: how far [stop] can lag at worst before the flush empties it. Ours. */
        private const val BUFFER_MS = 200

        /** Mixer names that offer a speaker line. */
        fun devices(): List<String> = PcmBytes.mixers(SourceDataLine::class.java)
    }
}
