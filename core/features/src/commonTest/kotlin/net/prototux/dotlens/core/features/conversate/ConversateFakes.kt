package net.prototux.dotlens.core.features.conversate

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.conversate.ConversatePort
import net.prototux.dotlens.core.device.conversate.ConversateRequest
import net.prototux.dotlens.core.device.conversate.ConversateSetup
import net.prototux.dotlens.core.device.conversate.CueCard
import net.prototux.dotlens.core.device.conversate.PrepNote
import net.prototux.dotlens.core.device.conversate.PrepNoteItem
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.llm.ChatDelta
import net.prototux.dotlens.core.providers.llm.ChatRequest
import net.prototux.dotlens.core.providers.llm.LlmProvider
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider
import net.prototux.dotlens.core.providers.stt.Transcript
import net.prototux.dotlens.core.providers.stt.Utterance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Records what the feature drew; [requests] is the wearer. */
class FakeConversatePort : ConversatePort {
    override val requests = MutableSharedFlow<ConversateRequest>(extraBufferCapacity = 16)
    val noteLists = mutableListOf<List<PrepNoteItem>>()
    val starts = mutableListOf<Pair<ConversateSetup, PrepNote?>>()
    val captions = mutableListOf<Pair<String, Boolean>>()
    val cues = mutableListOf<CueCard>()
    val switches = mutableListOf<Triple<Boolean, Boolean, Boolean>>()
    var closes = 0

    /** Set: the next cue waits for it, like a write on a link that is going away. */
    var cueGate: CompletableDeferred<Unit>? = null

    override suspend fun prepNotes(notes: List<PrepNoteItem>, setup: ConversateSetup): PortResult = PortResult.Ok.also { noteLists += notes }
    override suspend fun start(setup: ConversateSetup, note: PrepNote?): PortResult = PortResult.Ok.also { starts += setup to note }
    override suspend fun caption(text: String, final: Boolean): PortResult = PortResult.Ok.also { captions += text to final }
    override suspend fun cue(card: CueCard): PortResult {
        cueGate?.await()
        cues += card
        return PortResult.Ok
    }
    override suspend fun configure(setup: ConversateSetup): PortResult = PortResult.Ok
    override suspend fun interfaceSwitched(captions: Boolean, cues: Boolean, accepted: Boolean): PortResult =
        PortResult.Ok.also { switches += Triple(captions, cues, accepted) }
    override suspend fun languageSwitched(accepted: Boolean): PortResult = PortResult.Ok
    override suspend fun close(): PortResult = PortResult.Ok.also { closes++ }
}

/** Answers every chat with [reply] (by the system prompt), and records the requests. */
class FakeLlm(var reply: (ChatRequest) -> String?) : LlmProvider {
    val requests = mutableListOf<ChatRequest>()

    override fun chat(r: ChatRequest): Flow<ChatDelta> = flow {
        requests += r
        val text = reply(r)
        if (text == null) {
            emit(ChatDelta.Failed(ProviderError.Network("llm.lan: ConnectException")))
        } else {
            emit(ChatDelta.Text(text))
            emit(ChatDelta.Done("stop"))
        }
    }

    fun system(r: ChatRequest): String = r.messages.first().content.orEmpty()
}

/** One utterance per [texts] entry, in order: each "utterance" is one loud block followed by silence. */
class ScriptedStt(private val texts: List<String>) : SttProvider {
    private var next = 0

    override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
        if (!utterance.final) return ProviderResult.Ok(Transcript("…", final = false))
        val text = texts.getOrElse(next++) { "" }
        return ProviderResult.Ok(Transcript(text, final = true))
    }
}

/** [utterances] bursts of speech (1 s loud, then [gap] of silence) in 100 ms blocks of 16 kHz audio. */
class ScriptedMic(private val utterances: Int, private val gap: Duration, private val pace: suspend (Duration) -> Unit) : AudioIn {
    override val name = "test mic"

    override fun capture(): Flow<Pcm16k> = flow {
        repeat(utterances) {
            repeat(SPEECH_BLOCKS) { emit(block(LOUD)); pace(BLOCK) }
            repeat((gap / BLOCK).toInt()) { emit(block(0)); pace(BLOCK) }
        }
    }

    private fun block(level: Short) = Pcm16k(ShortArray(SAMPLES) { if (it % 2 == 0) level else (-level).toShort() })

    companion object {
        val BLOCK: Duration = 100.milliseconds
        const val SAMPLES = 1600
        const val SPEECH_BLOCKS = 10
        const val LOUD: Short = 8000
    }
}

class FakeKnowledge(private val notes: List<PrepNoteDoc> = emptyList(), private val hits: List<KbSnippet> = emptyList()) : KnowledgeSource {
    val searches = mutableListOf<String>()
    val remembered = mutableListOf<Pair<String, String>>()

    override suspend fun search(query: String, limit: Int): List<KbSnippet> = hits.take(limit).also { searches += query }
    override suspend fun prepNotes(limit: Int): List<PrepNoteDoc> = notes.take(limit)
    override suspend fun remember(sessionId: Long, title: String, body: String, at: Instant) {
        remembered += title to body
    }
}

class FakeStore : SessionStore {
    val starts = mutableListOf<String>()
    val cues = mutableListOf<ShownCue>()
    val dwells = mutableListOf<Pair<Int, Duration>>()
    val finished = mutableListOf<FinishedSession>()

    override suspend fun start(at: Instant, title: String, noteDocId: Long?, decisionModel: String): Long = 7L.also { starts += title }
    override suspend fun cue(sessionId: Long, cue: ShownCue) {
        cues += cue
    }
    override suspend fun dwell(sessionId: Long, tagId: Int, shown: Duration) {
        dwells += tagId to shown
    }
    override suspend fun finish(sessionId: Long, session: FinishedSession) {
        finished += session
    }
}
