package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.backend.GateConfig
import net.prototux.nothingeven.core.features.evenai.backend.UtteranceGate
import net.prototux.nothingeven.core.features.evenai.backend.joined
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What the captions pipeline reports. [start] counts audio from the start of the stream. */
sealed interface CaptionEvent {
    data class Partial(val text: String) : CaptionEvent

    data class Final(val text: String, val start: Duration, val speaker: String?) : CaptionEvent

    /** A final utterance could not be transcribed; the stream goes on. */
    data class Failed(val error: ProviderError) : CaptionEvent
}

/**
 * Microphone -> utterances -> speech to text, for live captions (v1 `conversate.py` `_listen` and
 * `audio/capture.py` `utterances`). The energy gate ([UtteranceGate]) cuts the stream; while an utterance grows
 * it is re-sent every [interim] of audio for a partial caption (skipped while one is being transcribed); a
 * finished one is transcribed in order. A partial that comes back after its utterance's final is dropped.
 */
class SpeechCaptions(
    private val stt: SttProvider,
    private val gate: GateConfig = CONVERSATION_GATE,
    private val interim: Duration = INTERIM,
    private val options: () -> SttOptions = { SttOptions() },
) {
    fun captions(audio: Flow<Pcm16k>): Flow<CaptionEvent> = channelFlow {
        val finals = Channel<Pair<Int, Pair<Pcm16k, Duration>>>(Channel.UNLIMITED)
        val partials = Channel<Pair<Int, Pcm16k>>(Channel.CONFLATED)
        val order = Mutex()
        var finished = -1
        launch {
            for ((id, utterance) in finals) {
                val (pcm, start) = utterance
                val r = stt.transcribe(Utterance(pcm, final = true), options())
                order.withLock {
                    finished = id
                    when (r) {
                        is ProviderResult.Failed -> send(CaptionEvent.Failed(r.error))
                        is ProviderResult.Ok -> r.value.text.trim().takeIf { it.isNotEmpty() }
                            ?.let { send(CaptionEvent.Final(it, start, r.value.speaker)) }
                    }
                }
            }
        }
        launch {
            for ((id, pcm) in partials) {
                val r = stt.transcribe(Utterance(pcm, final = false), options())
                val text = (r as? ProviderResult.Ok)?.value?.text?.trim().orEmpty()
                if (text.isNotEmpty()) order.withLock { if (id > finished) send(CaptionEvent.Partial(text)) }
            }
        }
        var cutter = UtteranceGate(gate)
        val blocks = mutableListOf<Pcm16k>()
        var id = 0
        var heard = Duration.ZERO
        var start = Duration.ZERO
        var sinceInterim = Duration.ZERO
        audio.collect { block ->
            val step = cutter.feed(block)
            if (blocks.isEmpty() && step.pass.isNotEmpty()) {
                start = heard + block.duration - step.pass.fold(Duration.ZERO) { d, b -> d + b.duration }
            }
            heard += block.duration
            blocks += step.pass
            if (blocks.isNotEmpty()) sinceInterim += block.duration
            if (step.done) {
                finals.send(id to (blocks.joined() to start.coerceAtLeast(Duration.ZERO)))
                id++
                blocks.clear()
                sinceInterim = Duration.ZERO
                cutter = UtteranceGate(gate)
            } else if (blocks.isNotEmpty() && sinceInterim >= interim) {
                partials.trySend(id to blocks.joined())
                sinceInterim = Duration.ZERO
            }
        }
        // The microphone stopped: a streaming utterance is in [blocks]; one still held back by the gate comes from end().
        val rest = blocks + cutter.end()
        val restStart = if (blocks.isNotEmpty()) start else heard - rest.fold(Duration.ZERO) { d, b -> d + b.duration }
        if (rest.isNotEmpty()) finals.send(id to (rest.joined() to restStart.coerceAtLeast(Duration.ZERO)))
        finals.close()
        partials.close()
    }

    companion object {
        /** v1 `stt.interim_interval_s`. */
        val INTERIM: Duration = 1500.milliseconds

        /**
         * Even AI's gate tuned for a conversation: no listen timeout (the room may be quiet for minutes) and a
         * 20 s cap so a monologue still yields captions. Ours.
         */
        val CONVERSATION_GATE = GateConfig(listenTimeout = Duration.INFINITE, maxUtterance = 20.seconds)
    }
}
