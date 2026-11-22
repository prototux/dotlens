package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.backend.joined
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One dictation through the user's STT (batch uploads; streaming STT is P9): the audio so far goes up every
 * [interimEvery], one upload at a time, and its text comes back through `partial`; the whole recording is
 * uploaded once more at the end. Same scheme as the Even AI pipeline's question (`PipelineBackend.transcribe`).
 */
internal class Dictation(
    private val stt: SttProvider,
    private val options: SttOptions,
    private val interimEvery: Duration = INTERIM_EVERY,
) {
    /** Ok("") when nothing was heard. */
    suspend fun run(mic: Flow<Pcm16k>, partial: suspend (String) -> Unit): ProviderResult<String> = coroutineScope {
        val blocks = mutableListOf<Pcm16k>()
        var since = Duration.ZERO
        var interim: Job? = null
        mic.collect { b ->
            blocks += b
            since += b.duration
            if (since >= interimEvery && interim?.isActive != true) {
                since = Duration.ZERO
                val soFar = blocks.toList().joined()
                interim = launch {
                    val r = stt.transcribe(Utterance(soFar, final = false), options)
                    if (r is ProviderResult.Ok && r.value.text.isNotBlank()) partial(r.value.text.trim())
                }
            }
        }
        interim?.cancel()
        if (blocks.isEmpty()) return@coroutineScope ProviderResult.Ok("")
        when (val r = stt.transcribe(Utterance(blocks.joined(), final = true), options)) {
            is ProviderResult.Ok -> ProviderResult.Ok(r.value.text.trim(), r.problems)
            is ProviderResult.Failed -> r
        }
    }

    companion object {
        /** Ours, as the Even AI pipeline's 2 s; each upload costs the user's STT server. */
        val INTERIM_EVERY: Duration = 2.seconds
    }
}
