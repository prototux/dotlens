package net.prototux.nothingeven.platform.android.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
 * The phone microphone through AudioRecord (VOICE_RECOGNITION: no AGC or noise suppression tuned for calls),
 * 16 kHz mono. Ported from evenapp v1 `android/…/audio/Audio.kt` (`MicSource`).
 *
 * Android records only for a visible app or a foreground service of type `microphone` that was started while
 * the app was visible; otherwise it delivers silence, which this class cannot tell from a quiet room.
 */
class AndroidMic(private val context: Context) : AudioIn {
    override val name: String = "phone"

    @SuppressLint("MissingPermission") // checked just before
    override fun capture(): Flow<Pcm16k> = flow {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw AudioException("microphone permission not granted")
        }
        val min = AudioRecord.getMinBufferSize(Pcm16k.SAMPLE_RATE, CHANNEL, ENCODING)
        if (min <= 0) throw AudioException("16 kHz mono recording not supported ($min)")
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Pcm16k.SAMPLE_RATE, CHANNEL, ENCODING, maxOf(min, BUFFER_BYTES))
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw AudioException("microphone unavailable")
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw AudioException("microphone busy")
            val chunk = ShortArray(CHUNK_SAMPLES)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = record.read(chunk, 0, chunk.size) // blocks for one chunk (20 ms)
                if (n < 0) throw AudioException("microphone read failed ($n)")
                if (n > 0) emit(Pcm16k(chunk.copyOf(n)))
            }
        } finally {
            if (record.state == AudioRecord.STATE_INITIALIZED) runCatching { record.stop() }
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val CHUNK_SAMPLES = Pcm16k.SAMPLE_RATE / 50 // 20 ms, v1's chunk
        const val BUFFER_BYTES = Pcm16k.SAMPLE_RATE * 2 // 1 s, v1's buffer
    }
}
