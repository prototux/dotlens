package net.prototux.nothingeven.core.features.evenai.backend

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import net.prototux.nothingeven.core.device.audio.Pcm16k
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Energy-gate settings; defaults are evenapp v1's `AudioCfg` (`python/eveng2/config.py`). */
data class GateConfig(
    /** RMS (0..1) above which a block is speech; 0 tracks the noise floor instead. */
    val threshold: Double = 0.012,
    val silence: Duration = 700.milliseconds,
    val maxUtterance: Duration = 15.seconds,
    val minUtterance: Duration = 350.milliseconds,
    /** Nothing said within this much audio ends the turn empty (v1 `listen_timeout_s`). */
    val listenTimeout: Duration = 12.seconds,
    /** Audio kept from before the first voiced block so the first syllable is not cut. Ours. */
    val preRoll: Duration = 300.milliseconds,
)

/**
 * One utterance out of a microphone stream: silence/energy segmentation ported from evenapp v1
 * `python/eveng2/audio/capture.py` (`utterances`, `Vad`). Pure: feed it blocks, it says what to pass on and
 * when the utterance is over. Durations are counted in audio, not wall time.
 */
class UtteranceGate(private val cfg: GateConfig = GateConfig()) {
    class Step(val pass: List<Pcm16k>, val done: Boolean)

    private val preRoll = ArrayDeque<Pcm16k>()
    private val pending = mutableListOf<Pcm16k>()
    private var started = false
    private var streaming = false
    private var heardMs = 0
    private var speechMs = 0
    private var voicedMs = 0
    private var silenceMs = 0
    private var noise = INITIAL_NOISE

    fun feed(block: Pcm16k): Step {
        val ms = block.ms
        heardMs += ms
        val voiced = isSpeech(block)
        if (!started) {
            if (!voiced) {
                keepPreRoll(block)
                return Step(emptyList(), done = heardMs >= cfg.listenTimeout.inWholeMilliseconds)
            }
            started = true
            pending += preRoll
            preRoll.clear()
            speechMs = 0
            voicedMs = 0
            silenceMs = 0
        }
        speechMs += ms
        if (voiced) {
            voicedMs += ms
            silenceMs = 0
        } else {
            silenceMs += ms
        }
        val pass = if (streaming) {
            listOf(block)
        } else {
            pending += block
            if (voicedMs >= cfg.minUtterance.inWholeMilliseconds) {
                streaming = true
                pending.toList().also { pending.clear() }
            } else {
                emptyList()
            }
        }
        val over = silenceMs >= cfg.silence.inWholeMilliseconds || speechMs >= cfg.maxUtterance.inWholeMilliseconds
        if (over && !streaming) reset()
        return Step(pass, done = over && streaming)
    }

    /** The microphone stopped (push-to-talk release, glasses VAD): what is held back, if it is long enough. */
    fun end(): List<Pcm16k> =
        if (!streaming && started && speechMs >= cfg.minUtterance.inWholeMilliseconds) pending.toList() else emptyList()

    /** v1 `Vad.is_speech`: a fixed RMS threshold, or 3x a tracked noise floor (at least 0.006) when it is 0. */
    private fun isSpeech(block: Pcm16k): Boolean {
        val level = rms(block)
        if (cfg.threshold > 0) return level > cfg.threshold
        if (level < noise * 2) noise = 0.95 * noise + 0.05 * level
        return level > maxOf(noise * 3, AUTO_FLOOR)
    }

    private fun keepPreRoll(block: Pcm16k) {
        preRoll.addLast(block)
        while (preRoll.sumOf { it.ms } > cfg.preRoll.inWholeMilliseconds && preRoll.size > 1) preRoll.removeFirst()
    }

    /** Too short to be an utterance: listen on (v1 drops it the same way). */
    private fun reset() {
        started = false
        pending.clear()
    }

    private val Pcm16k.ms: Int get() = duration.inWholeMilliseconds.toInt()

    companion object {
        private const val INITIAL_NOISE = 0.004
        private const val AUTO_FLOOR = 0.006

        fun rms(block: Pcm16k): Double {
            if (block.samples.isEmpty()) return 0.0
            val sum = block.samples.sumOf { s -> (s.toDouble() / Short.MAX_VALUE).let { it * it } }
            return sqrt(sum / block.samples.size)
        }
    }
}

/** The first utterance of this stream; stops collecting the microphone once it is over. */
fun Flow<Pcm16k>.utterance(cfg: GateConfig = GateConfig()): Flow<Pcm16k> = flow {
    val gate = UtteranceGate(cfg)
    var done = false
    transformWhile { block ->
        val step = gate.feed(block)
        step.pass.forEach { emit(it) }
        done = step.done
        !step.done
    }.collect { emit(it) }
    if (!done) gate.end().forEach { emit(it) }
}
