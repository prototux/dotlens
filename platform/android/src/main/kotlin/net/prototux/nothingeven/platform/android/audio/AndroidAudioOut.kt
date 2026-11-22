package net.prototux.nothingeven.platform.android.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioOut
import net.prototux.nothingeven.core.device.audio.PcmChunk

/**
 * The phone speaker (or the connected headset) through a streaming AudioTrack with assistant attributes. The
 * track is rebuilt when a chunk changes format. [stop] pauses and flushes, then stops the track, which releases
 * a blocked write.
 */
class AndroidAudioOut : AudioOut {
    private val serial = Mutex()

    @Volatile private var playing: Job? = null

    @Volatile private var track: AudioTrack? = null

    override suspend fun play(pcm: Flow<PcmChunk>) {
        serial.withLock {
            coroutineScope {
                // A child job, so stop() cancelling it ends this playback without cancelling the caller.
                val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) { playOnTrack(pcm) }
                playing = job
                job.join()
            }
        }
    }

    override fun stop() {
        playing?.cancel()
        track?.let {
            runCatching {
                it.pause()
                it.flush()
                it.stop()
            }
        }
    }

    private suspend fun playOnTrack(pcm: Flow<PcmChunk>) {
        var frames = 0L // written to the current track
        try {
            pcm.collect { chunk ->
                val current = track
                val out = if (current != null && current.sampleRate == chunk.sampleRate && current.channelCount == chunk.channels) {
                    current
                } else {
                    current?.let { awaitPlayed(it, frames) }
                    release()
                    frames = 0
                    newTrack(chunk).also { track = it }
                }
                val n = out.write(chunk.samples, 0, chunk.samples.size, AudioTrack.WRITE_BLOCKING)
                currentCoroutineContext().ensureActive()
                if (n < 0) throw AudioException("speaker write failed ($n)")
                frames += n / chunk.channels
            }
            track?.let { awaitPlayed(it, frames) }
        } finally {
            playing = null
            release()
        }
    }

    private fun newTrack(chunk: PcmChunk): AudioTrack {
        val mask = if (chunk.channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(chunk.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw AudioException("cannot play ${chunk.sampleRate} Hz ($min)")
        val format = AudioFormat.Builder()
            .setSampleRate(chunk.sampleRate)
            .setChannelMask(mask)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val t = AudioTrack.Builder()
            .setAudioAttributes(ATTRIBUTES)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(min * 2)
            .build()
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            t.release()
            throw AudioException("speaker unavailable")
        }
        t.play()
        return t
    }

    /** MODE_STREAM `stop()` plays out what was written; wait for the head to reach it, bounded. */
    private suspend fun awaitPlayed(t: AudioTrack, frames: Long) {
        t.stop()
        val budget = (frames * 1000 / t.sampleRate).milliseconds + DRAIN_SLACK
        withTimeoutOrNull(budget) {
            // The head position is an unsigned 32-bit frame count.
            while ((t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < frames) delay(DRAIN_POLL)
        }
    }

    private fun release() {
        track?.let {
            runCatching { it.stop() }
            it.release()
        }
        track = null
    }

    private companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val DRAIN_POLL = 20.milliseconds
        val DRAIN_SLACK = 1000.milliseconds
    }
}
