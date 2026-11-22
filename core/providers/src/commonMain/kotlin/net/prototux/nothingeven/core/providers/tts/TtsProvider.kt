package net.prototux.nothingeven.core.providers.tts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.device.audio.PcmChunk

/** Null fields use the provider's settings. */
data class TtsOptions(val voice: String? = null, val speed: Double? = null)

sealed interface Speech {
    data class Audio(val pcm: PcmChunk) : Speech

    /** The last element of a failed stream; audio already emitted was valid. */
    data class Failed(val error: ProviderError) : Speech
}

interface TtsProvider : Provider {
    /** A cold stream of audio as it arrives; failures are its last element, never thrown. */
    fun speak(text: String, o: TtsOptions = TtsOptions()): Flow<Speech>

    companion object Kind : ProviderKind<TtsProvider>("tts")
}

/** The audio only, for `AudioOut.play`; [onError] hears a failure. */
fun Flow<Speech>.audio(onError: (ProviderError) -> Unit = {}): Flow<PcmChunk> = mapNotNull {
    when (it) {
        is Speech.Audio -> it.pcm
        is Speech.Failed -> { onError(it.error); null }
    }
}
