package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.audio.pcmChunkOfLe
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.prim
import net.prototux.nothingeven.core.providers.http.str
import kotlin.coroutines.cancellation.CancellationException

/** What the link's reader hands the running turn. */
internal sealed interface Inbound {
    data class Message(val type: String, val m: JsonObject) : Inbound
    class Audio(val pcm: ByteArray) : Inbound
    data class Event(val event: AssistantEvent) : Inbound
    data object MicMuted : Inbound
    data object MicEnded : Inbound
    data object LinkLost : Inbound
    data object Superseded : Inbound
}

/** The running turn's mailbox; the reader never blocks on it. */
internal class TurnSlot {
    val inbox = Channel<Inbound>(Channel.UNLIMITED)
}

/**
 * One turn, ported from evenapp v1 `lapin/assistant.py` `LapinAssistant._on_message`: the server listens and
 * decides the end of speech (`eot`), answers (`transcript`, `reply`, voice stream) and ends the turn
 * (`session_end`, `cancel`). All state is touched from [loop]'s coroutine only; the microphone job reports
 * through the inbox.
 */
internal class LapinTurn(
    private val cfg: LapinConfig,
    private val socket: LapinSocket,
    private val slot: TurnSlot,
    private val out: ProducerScope<AssistantEvent>,
    val wakeId: Int,
) {
    private var listening = false
    private var micJob: Job? = null
    private var voice: PcmFormat? = null
    private var answered = false
    private var question = ""
    private var done = false

    /** False once the server ended the turn, or there is nothing to cancel (link lost, a newer turn). */
    var needsCancel = true
        private set

    private class PcmFormat(val rate: Int, val channels: Int)

    suspend fun emit(e: AssistantEvent) = out.send(e)

    suspend fun send(text: String) {
        try {
            socket.send(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A dead link is reported by the reader as LinkLost.
        }
    }

    suspend fun listen(mic: Flow<Pcm16k>) {
        listening = true
        emit(AssistantEvent.Listening)
        state("listening")
        micJob = out.launch {
            try {
                mic.frames().collect { socket.send(LapinProtocol.audioUp(it)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed microphone or send ends the speech like the mic ending: the server transcribes what it got.
            }
            slot.inbox.trySend(Inbound.MicEnded)
        }
    }

    suspend fun thinking() {
        emit(AssistantEvent.Thinking)
        state("thinking")
    }

    fun stopMic() {
        listening = false
        micJob?.cancel()
        micJob = null
    }

    suspend fun loop() {
        while (!done) {
            val next = withTimeoutOrNull(LapinProtocol.TURN_IDLE) { slot.inbox.receive() }
            if (next == null) {
                finish(AssistantEvent.Failed(ProviderError.Network("the assistant did not answer within ${LapinProtocol.TURN_IDLE}")))
            } else {
                handle(next)
            }
        }
    }

    private suspend fun handle(i: Inbound) {
        when (i) {
            is Inbound.Message -> message(i.type, i.m)
            is Inbound.Audio -> voice?.let { emit(AssistantEvent.Voice(pcmChunkOfLe(i.pcm, it.rate, it.channels))) }
            is Inbound.Event -> emit(i.event)
            Inbound.MicEnded -> if (listening) {
                // The speech ended by hand (v1 `end_voice`): transcribe what was sent.
                listening = false
                send(LapinProtocol.message("audio_end") { put("wake_id", wakeId) })
                thinking()
            }
            Inbound.MicMuted -> if (listening) {
                stopMic()
                emit(AssistantEvent.Notice("Microphone muted."))
                finish(AssistantEvent.TurnEnd(followUp = false, answered = answered))
            }
            Inbound.LinkLost -> {
                needsCancel = false
                finish(AssistantEvent.Failed(ProviderError.Network("the link to the assistant was lost")))
            }
            Inbound.Superseded -> {
                needsCancel = false
                finish(AssistantEvent.Failed(ProviderError.Source("a newer turn replaced this one")))
            }
        }
    }

    private suspend fun message(type: String, m: JsonObject) {
        when (type) {
            "eot" -> if (listening) {
                stopMic()
                thinking()
            }
            "transcript" -> {
                question = m["text"].str()?.takeIf { it.isNotEmpty() } ?: question
                emit(AssistantEvent.Question(question, m["final"].prim()?.booleanOrNull == true))
            }
            "reply" -> {
                val text = m["text"].str().orEmpty()
                val ack = m["ack"].str().orEmpty()
                if (text.isNotEmpty()) {
                    answered = true
                    emit(AssistantEvent.Reply(text))
                } else if (ack.isNotEmpty()) {
                    emit(AssistantEvent.Ack(ack))
                }
            }
            "stream_open" -> if (cfg.playReplies && (m["kind"].str() ?: "tts") == "tts") {
                voice = PcmFormat(m["rate"].int() ?: DEFAULT_VOICE_RATE, m["channels"].int() ?: 1)
                if (!listening) state("speaking")
            }
            "stream_close" -> endVoice(interrupted = false)
            "stop" -> endVoice(interrupted = true)
            "confirm" -> emit(AssistantEvent.Confirm(m["summary"].str().orEmpty(), m["tool"].str().orEmpty()))
            "error" -> emit(AssistantEvent.Notice(m["message"].str()?.takeIf { it.isNotEmpty() } ?: "server error"))
            "cancel" -> cancelled(m["reason"].str().orEmpty())
            "session_end" -> {
                stopMic()
                endVoice(interrupted = true)
                needsCancel = false
                val follow = m["follow_up"].prim()?.booleanOrNull == true && cfg.followUp
                if (!follow) state("idle")
                finish(AssistantEvent.TurnEnd(followUp = follow, answered = answered))
            }
        }
    }

    private suspend fun cancelled(reason: String) {
        stopMic()
        endVoice(interrupted = true)
        needsCancel = false
        when (reason) {
            in LapinProtocol.NOTHING_HEARD -> emit(AssistantEvent.Notice("I did not hear anything."))
            in LapinProtocol.QUIET_CANCELS, "" -> Unit
            else -> emit(AssistantEvent.Notice("Cancelled."))
        }
        state("idle")
        finish(AssistantEvent.TurnEnd(followUp = false, answered = answered))
    }

    private suspend fun endVoice(interrupted: Boolean) {
        if (voice == null) return
        voice = null
        emit(AssistantEvent.VoiceEnd(interrupted))
    }

    private suspend fun finish(last: AssistantEvent) {
        done = true
        emit(last)
    }

    private suspend fun state(s: String) = send(LapinProtocol.message("state") { put("state", s); put("muted", false) })

    private companion object {
        /** v1 `playback.py`: the answer's speech comes at 24 kHz mono when stream_open does not say. */
        const val DEFAULT_VOICE_RATE = 24_000
    }
}
