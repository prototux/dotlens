package net.prototux.nothingeven.core.providers.conversate

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import kotlin.time.Duration

/**
 * One stretch of speech by one voice. [start] and [end] count audio from the start of the stream. [wearer] is
 * true or false when the provider can tell the wearer's voice (an enrolled voice, the glasses' beamforming),
 * null when it only separates voices.
 */
data class SpeakerTurn(val speaker: String, val start: Duration, val end: Duration, val wearer: Boolean? = null) {
    val length: Duration get() = end - start
}

/**
 * Optional speaker turns for Conversate (PLAN §2.1, §4b "talk ratio"): sherpa-onnx offline, or an STT server
 * that labels speakers. None is built in yet; without one the insights carry no talk ratio.
 */
interface DiarisationProvider : Provider {
    /** Cold: collecting starts labelling [pcm]; turns come out as each one ends. */
    fun label(pcm: Flow<Pcm16k>): Flow<SpeakerTurn>

    companion object Kind : ProviderKind<DiarisationProvider>("diarisation")
}
