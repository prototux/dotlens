package net.prototux.nothingeven.core.features.transcribe

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.FallbackAudioIn
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.evenai.backend.GateConfig
import net.prototux.nothingeven.core.features.evenai.backend.UtteranceGate
import net.prototux.nothingeven.core.features.evenai.backend.joined
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** One line of live speech: [final] false is the growing line, replaced by the next caption. */
data class Caption(val text: String, val final: Boolean)

data class CaptionConfig(
    /** v1's energy gate, listening without end: a caption stream has no "nothing said" timeout. */
    val gate: GateConfig = GateConfig(listenTimeout = Duration.INFINITE),
    /** Re-transcribe the growing utterance after this much new audio (v1 `stt.interim_interval_s`); null: finals only. */
    val interim: Duration? = DEFAULT_INTERIM,
    val options: SttOptions = SttOptions(),
) {
    companion object {
        val DEFAULT_INTERIM: Duration = 1_500.milliseconds
    }
}

/**
 * Continuous captions from a microphone: utterances cut by the energy gate, each sent to the STT provider as
 * it grows (every [CaptionConfig.interim] of new audio) and once final. Ported from evenapp v1
 * `python/eveng2/audio/capture.py` (`utterances` with interims) and `native/translate.py` (`_listen`).
 *
 * The microphone is read without waiting for the provider: utterances queue up, and a growing one is skipped
 * when a newer one is already waiting (as v1 skipped an interim while busy); a final one is never skipped.
 */
class LiveCaptions(
    private val stt: SttProvider,
    private val cfg: CaptionConfig = CaptionConfig(),
    private val log: (String) -> Unit = {},
) {
    fun captions(mic: Flow<Pcm16k>): Flow<Caption> = channelFlow {
        val queue = Channel<Utterance>(Channel.UNLIMITED)
        launch {
            try {
                segment(mic, queue)
            } finally {
                queue.close()
            }
        }
        for (first in queue) {
            var next = first
            while (!next.final) next = queue.tryReceive().getOrNull() ?: break
            when (val r = stt.transcribe(next, cfg.options)) {
                is ProviderResult.Ok -> r.value.text.trim().takeIf { it.isNotEmpty() }?.let { send(Caption(it, next.final)) }
                is ProviderResult.Failed -> log("speech to text failed: ${r.error.message}")
            }
        }
    }

    private suspend fun segment(mic: Flow<Pcm16k>, out: SendChannel<Utterance>) {
        var gate = UtteranceGate(cfg.gate)
        val blocks = mutableListOf<Pcm16k>()
        var sinceInterim = Duration.ZERO
        mic.collect { block ->
            val step = gate.feed(block)
            blocks += step.pass
            step.pass.forEach { sinceInterim += it.duration }
            val interim = cfg.interim
            when {
                step.done -> {
                    out.send(Utterance(blocks.joined(), final = true))
                    blocks.clear()
                    sinceInterim = Duration.ZERO
                    gate = UtteranceGate(cfg.gate)
                }
                interim != null && sinceInterim >= interim -> {
                    out.send(Utterance(blocks.joined(), final = false))
                    sinceInterim = Duration.ZERO
                }
            }
        }
        blocks += gate.end()
        if (blocks.isNotEmpty()) out.send(Utterance(blocks.joined(), final = true))
    }
}

/**
 * The glasses' microphone, which the firmware streams by itself while one of its apps listens, else the phone's
 * or desktop's [phone] mic; with both, the phone takes over when the glasses send nothing (v1 NativeAudioSource).
 */
internal fun speechInput(ctx: FeatureContext, phone: AudioIn?, app: String): AudioIn? {
    val glasses = ctx.port(MicPort)?.native
    if (glasses == null || phone == null) return glasses ?: phone
    return FallbackAudioIn(glasses, phone) { ctx.log("$app: $it; using the ${phone.name} microphone") }
}
