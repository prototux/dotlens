package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The Terminal app's voice prompt through the user's own STT (even-terminal has none, api doc §6): the glasses say
 * start and stop, the audio in between is one utterance for [stt]. At most [MAX_LENGTH] is kept.
 */
internal class VoiceInput(
    private val scope: CoroutineScope,
    private val mic: AudioIn?,
    private val stt: suspend () -> SttProvider?,
    private val log: (String) -> Unit,
) {
    private var recording: Job? = null
    private val chunks = mutableListOf<Pcm16k>()
    private var samples = 0
    private var transcript: Deferred<String?>? = null

    /** False when there is no microphone to record from. */
    suspend fun start(): Boolean {
        val m = mic ?: return false
        cancel()
        recording = scope.launch {
            try {
                m.capture().takeWhile { samples < MAX_SAMPLES }.collect { pcm ->
                    chunks += pcm
                    samples += pcm.samples.size
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("terminal: microphone failed: ${e.message ?: e::class.simpleName}")
            }
        }
        return true
    }

    /**
     * Ends the recording and starts its transcription (null: nothing understood). Called again after a stop, it
     * returns the same transcription, so a stop followed by a confirm transcribes once.
     */
    fun stop(): Deferred<String?> {
        transcript?.let { if (recording == null) return it }
        val job = recording
        recording = null
        return scope.async(start = CoroutineStart.UNDISPATCHED) {
            job?.cancelAndJoin()
            transcribe(join())
        }.also { transcript = it }
    }

    suspend fun cancel() {
        recording?.cancelAndJoin()
        transcript?.cancel()
        recording = null
        reset()
    }

    private fun reset() {
        transcript = null
        chunks.clear()
        samples = 0
    }

    private fun join(): Pcm16k? {
        if (samples == 0) return null
        val all = ShortArray(samples)
        var at = 0
        for (c in chunks) {
            c.samples.copyInto(all, at)
            at += c.samples.size
        }
        return Pcm16k(all)
    }

    private suspend fun transcribe(pcm: Pcm16k?): String? {
        if (pcm == null) return null
        val provider = stt() ?: return null.also { log("terminal: no speech-to-text server is set") }
        return when (val r = provider.transcribe(Utterance(pcm))) {
            is ProviderResult.Ok -> r.value.text.trim().ifEmpty { null }
            is ProviderResult.Failed -> null.also { log("terminal: speech-to-text failed: ${r.error.message}") }
        }
    }

    companion object {
        /** Ours: a spoken prompt longer than this is cut. */
        val MAX_LENGTH: Duration = 60.seconds
        private val MAX_SAMPLES = (MAX_LENGTH.inWholeSeconds * Pcm16k.SAMPLE_RATE).toInt()
    }
}
