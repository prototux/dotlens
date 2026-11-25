package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.EvenAiAbilities
import net.prototux.nothingeven.core.device.EvenAiConfig
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.EvenAiRequest
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.HistoryQuery
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.Suggestion
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.AudioOut
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.features.evenai.backend.AssistantBackend
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.AssistantFailure
import net.prototux.nothingeven.core.features.evenai.backend.ChatDelta
import net.prototux.nothingeven.core.features.evenai.backend.ChatRequest
import net.prototux.nothingeven.core.features.evenai.backend.LlmProvider
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.TaskItem
import net.prototux.nothingeven.core.features.evenai.tools.TaskList
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import net.prototux.nothingeven.core.providers.tts.Speech
import net.prototux.nothingeven.core.providers.tts.TtsOptions
import net.prototux.nothingeven.core.providers.tts.TtsProvider
import kotlin.time.Duration.Companion.milliseconds

/** Records every call in order as a short line; [abilities] and [answer] script the device. */
class FakeEvenAiPort(full: Boolean = true) : EvenAiPort {
    val calls = mutableListOf<String>()
    val cards = mutableListOf<SkillCard>()
    val pages = mutableListOf<Pair<HistoryQuery, HistoryPage>>()
    val topics = mutableListOf<HistoryItem.Topic>()
    val replies = StringBuilder()
    var answer: (String) -> PortResult = { PortResult.Ok }

    override val requests = MutableSharedFlow<EvenAiRequest>(extraBufferCapacity = 16)
    override val abilities = MutableStateFlow(if (full) EvenAiAbilities.Full else EvenAiAbilities.Basic)

    private fun call(line: String): PortResult = answer(line).also { calls += line }

    override suspend fun configure(config: EvenAiConfig) = call("config wake=${config.wakeWord} exit=${config.autoExit}")
    override suspend fun open() = call("open")
    override suspend fun thinking() = call("thinking")
    override suspend fun ask(ref: TurnRef, text: String) = call("ask ${ref.id} $text")

    override suspend fun reply(ref: TurnRef, chunk: String, final: Boolean): PortResult {
        replies.append(chunk)
        return call("reply ${ref.id} $chunk${if (final) " <end>" else ""}")
    }

    override suspend fun skill(ref: TurnRef, card: SkillCard): PortResult {
        if (!abilities.value.cards) return PortResult.Unsupported.also { calls += "skill unsupported" }
        cards += card
        return call("skill ${card::class.simpleName}")
    }

    override suspend fun prompt(ref: TurnRef?, prompt: AiPrompt) = call("prompt $prompt")

    override suspend fun home(greeting: String, suggestions: List<Suggestion>): PortResult {
        if (!abilities.value.home) return PortResult.Unsupported
        return call("home $greeting ${suggestions.map { it.text }}")
    }

    override suspend fun history(query: HistoryQuery, page: HistoryPage): PortResult {
        pages += query to page
        return call("history ${query.requestId}")
    }

    override suspend fun topic(topic: HistoryItem.Topic): PortResult {
        topics += topic
        return call("topic ${topic.title}")
    }

    override suspend fun exit() = call("exit")

    fun lines(prefix: String) = calls.filter { it.startsWith(prefix) }
}

/** [voiced] blocks of loud audio after [quiet] silent ones, then silence until cancelled (100 ms blocks). */
class FakeMic(private val quiet: Int = 2, private val voiced: Int = 10, private val endless: Boolean = true) : AudioIn {
    var opened = 0
    override val name = "fake"

    override fun capture(): Flow<Pcm16k> = flow {
        opened++
        suspend fun send(level: Short) {
            delay(BLOCK)
            emit(block(level))
        }
        repeat(quiet) { send(0) }
        repeat(voiced) { send(LOUD) }
        if (endless) {
            while (true) send(0)
        } else {
            repeat(SILENCE_BLOCKS) { send(0) }
        }
    }

    companion object {
        const val LOUD: Short = 8_000
        const val SILENCE_BLOCKS = 10
        val BLOCK = 100.milliseconds

        fun block(level: Short) = Pcm16k(ShortArray(1_600) { if (it % 2 == 0) level else (-level).toShort() })
    }
}

/** A final utterance gets [text]; a growing one its first word. [uploads] counts the calls. */
class FakeStt(var text: String = "What time is it?", var fail: Boolean = false) : SttProvider {
    var uploads = 0

    override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
        uploads++
        if (fail) return ProviderResult.Failed(ProviderError.Network("stt down"))
        return ProviderResult.Ok(Transcript(if (utterance.final) text else text.substringBefore(' '), utterance.final))
    }
}

/** Each chat call takes the next script; a script is the deltas of one model answer. */
class FakeLlm(vararg scripts: List<ChatDelta>) : LlmProvider {
    private val queue = ArrayDeque(scripts.toList())
    val requests = mutableListOf<ChatRequest>()

    override fun chat(request: ChatRequest): Flow<ChatDelta> = flow {
        requests += request
        (queue.removeFirstOrNull() ?: listOf(ChatDelta.Text("(no script)"))).forEach { emit(it) }
    }

    companion object {
        fun text(vararg chunks: String): List<ChatDelta> = chunks.map { ChatDelta.Text(it) }
    }
}

class FakeTts : TtsProvider {
    val spoken = mutableListOf<String>()

    override fun speak(text: String, o: TtsOptions): Flow<Speech> = flow {
        spoken += text
        emit(Speech.Audio(PcmChunk(ShortArray(10), 24_000)))
    }
}

class FakeSpeaker : AudioOut {
    var played = 0
    var stops = 0

    override suspend fun play(pcm: Flow<PcmChunk>) {
        pcm.collect { played++ }
    }

    override fun stop() {
        stops++
    }
}

/** A lapin-like backend: [unreachable] fails before doing anything, otherwise it plays [script]. */
class FakeRemote(var unreachable: Boolean = false, var script: List<AssistantEvent> = emptyList()) : AssistantBackend {
    var sessions = 0
    var confirmAnswer: CompletableDeferred<Boolean>? = null

    override fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent> = play()

    override fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent> = play()

    private fun play() = flow {
        sessions++
        if (unreachable) return@flow emit(AssistantEvent.Failed(AssistantFailure.Unreachable, "connect refused"))
        for (e in script) {
            if (e is AssistantEvent.Confirm) confirmAnswer = e.answer
            emit(e)
            if (e is AssistantEvent.Confirm) e.answer.await()
        }
    }
}

class FakeTasks : TaskList {
    val items = mutableListOf<TaskItem>()

    override suspend fun tasks(): List<TaskItem> = items.toList()

    override suspend fun add(text: String): PortResult {
        items += TaskItem(items.size + 1L, text, done = false)
        return PortResult.Ok
    }

    override suspend fun setDone(id: Long, done: Boolean): PortResult {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return PortResult.Rejected(null, "no such task")
        items[i] = items[i].copy(done = done)
        return PortResult.Ok
    }
}
