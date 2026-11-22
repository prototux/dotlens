package net.prototux.nothingeven.core.providers.stt

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.device.audio.Pcm16k

/**
 * One utterance, cut by the caller (providers run no VAD). [final] false marks an utterance that is still
 * growing: the caller re-sends it for a live caption (v1 `stt.interim`) and gets a non-final [Transcript].
 */
class Utterance(val pcm: Pcm16k, val final: Boolean = true)

/** [language] when the server reported it; [speaker] for servers that diarise. */
data class Transcript(val text: String, val final: Boolean, val language: String? = null, val speaker: String? = null)

/** [language] overrides the provider's setting for one call (`""` = let the server detect it). */
data class SttOptions(val language: String? = null, val prompt: String? = null)

interface SttProvider : Provider {
    suspend fun transcribe(utterance: Utterance, o: SttOptions = SttOptions()): ProviderResult<Transcript>

    /** One result per utterance, in order; a failed upload does not end the stream (PLAN §2.1 shape). */
    fun transcribe(utterances: Flow<Utterance>, o: SttOptions = SttOptions()): Flow<ProviderResult<Transcript>> =
        utterances.map { transcribe(it, o) }

    companion object Kind : ProviderKind<SttProvider>("stt")
}
