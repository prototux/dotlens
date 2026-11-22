package net.prototux.nothingeven.core.features.evenai.backend

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.SettingTools
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolResult
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The providers one pipeline turn uses; [llm] null answers voice intents only. */
class PipelineServices(val stt: SttProvider?, val llm: LlmProvider?)

data class PipelineConfig(
    val systemPrompt: String = DEFAULT_PROMPT,
    val gate: GateConfig = GateConfig(),
    val intents: Boolean = true,
    /** Most tool rounds per answer before the model must answer in words. Ours. */
    val toolRounds: Int = 3,
    /**
     * While the wearer speaks, the utterance so far is uploaded this often for a live question (v1
     * `stt.interim`); null uploads once at the end. Ours; each upload costs the user's STT server.
     */
    val interimEvery: Duration? = 2.seconds,
) {
    companion object {
        const val DEFAULT_PROMPT =
            "You are the assistant on the wearer's smart glasses. Answer in one to three short sentences of plain text, " +
                "no markdown: the answer is read on a small display."
    }
}

/**
 * Our own backend: the glasses' microphone through an energy gate ([utterance]) to the user's speech-to-text,
 * v1's voice intents, then the user's chat model with the device tools (OpenAI tool calls), streamed into the
 * answer. Turn flow ported from evenapp v1 `python/eveng2/native/even_ai.py` (`_turn`, `_partial`, `handle_question`).
 * [context] gives the session's earlier turns; [localTime] goes in the system prompt.
 */
class PipelineBackend(
    private val services: () -> PipelineServices,
    private val config: () -> PipelineConfig,
    private val context: suspend () -> List<ChatMessage> = { emptyList() },
    private val localTime: () -> String = { "" },
) : AssistantBackend {
    override fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent> = channelFlow {
        val cfg = config()
        val s = services()
        val stt = s.stt ?: return@channelFlow send(AssistantEvent.Failed(AssistantFailure.SpeechServer, "no speech-to-text provider"))
        val heard = transcribe(mic.utterance(cfg.gate), stt, cfg.interimEvery) { send(AssistantEvent.Question(it, final = false)) }
        val question = when (heard) {
            null -> ""
            is ProviderResult.Ok -> heard.value.text.trim()
            is ProviderResult.Failed -> return@channelFlow send(AssistantEvent.Failed(AssistantFailure.SpeechServer, heard.error.message))
        }
        if (question.isEmpty()) return@channelFlow send(AssistantEvent.Failed(AssistantFailure.NothingHeard, "nothing was heard"))
        send(AssistantEvent.Question(question, final = true))
        val out = FlowCollector<AssistantEvent> { send(it) }
        out.answer(question, tools, s, cfg)
    }

    override fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent> = flow {
        emit(AssistantEvent.Question(question, final = true))
        answer(question, tools, services(), config())
    }

    /**
     * The whole utterance as one upload, null when nothing was heard. While it grows, the part so far goes up
     * every [every] of audio, one upload at a time, and its text comes back through [partial].
     */
    private suspend fun transcribe(
        utterance: Flow<Pcm16k>,
        stt: SttProvider,
        every: Duration?,
        partial: suspend (String) -> Unit,
    ): ProviderResult<Transcript>? = coroutineScope {
        val blocks = mutableListOf<Pcm16k>()
        var sinceInterim = Duration.ZERO
        var interim: Job? = null
        utterance.collect { b ->
            blocks += b
            sinceInterim += b.duration
            if (every != null && sinceInterim >= every && interim?.isActive != true) {
                sinceInterim = Duration.ZERO
                val soFar = blocks.toList().joined()
                interim = launch {
                    val r = stt.transcribe(Utterance(soFar, final = false))
                    if (r is ProviderResult.Ok && r.value.text.isNotBlank()) partial(r.value.text.trim())
                }
            }
        }
        interim?.cancel()
        if (blocks.isEmpty()) null else stt.transcribe(Utterance(blocks.joined(), final = true))
    }

    private suspend fun FlowCollector<AssistantEvent>.answer(q: String, tools: DeviceTools, s: PipelineServices, cfg: PipelineConfig) {
        if (cfg.intents) {
            val done = intent(q, tools)
            if (done != null) {
                emit(AssistantEvent.Answer(done))
                emit(AssistantEvent.Done())
                return
            }
        }
        val llm = s.llm ?: return emit(AssistantEvent.Failed(AssistantFailure.AiServer, "no language model provider"))
        emit(AssistantEvent.Thinking)
        chat(llm, q, tools, cfg)
    }

    /** The answer text when a voice intent ran, null when the model should answer. */
    private suspend fun intent(q: String, tools: DeviceTools): String? {
        val (tool, args) = when (val i = VoiceIntents.match(q) ?: return null) {
            is VoiceIntent.Remember -> "g2_task_add" to ToolArgs.of("text" to i.item)
            is VoiceIntent.Navigate -> "g2_navigate" to ToolArgs.of("destination" to i.destination)
            is VoiceIntent.Open -> "g2_open_app" to ToolArgs.of("app" to i.app.name.lowercase())
            is VoiceIntent.Brightness -> "g2_brightness" to when {
                i.level != null -> ToolArgs.of("level" to i.level)
                i.brighter == true -> ToolArgs.of("step" to SettingTools.STEP)
                else -> ToolArgs.of("step" to -SettingTools.STEP)
            }
        }
        if (!tools.has(tool)) return null
        val r: ToolResult = tools.call(tool, args)
        return sentence(r.text)
    }

    private suspend fun FlowCollector<AssistantEvent>.chat(llm: LlmProvider, q: String, tools: DeviceTools, cfg: PipelineConfig) {
        val system = cfg.systemPrompt + localTime().takeIf { it.isNotEmpty() }?.let { "\nCurrent local time: $it." }.orEmpty()
        val messages = mutableListOf<ChatMessage>(ChatMessage.System(system))
        messages += context()
        messages += ChatMessage.User(q)
        repeat(cfg.toolRounds + 1) { round ->
            // The last round offers no tools, so the model has to answer in words.
            val offered = if (round < cfg.toolRounds) tools.specs else emptyList()
            val text = StringBuilder()
            val calls = mutableListOf<ToolCall>()
            var failure: ChatDelta.Failed? = null
            llm.chat(ChatRequest(messages.toList(), offered)).collect { d ->
                when (d) {
                    is ChatDelta.Text -> {
                        text.append(d.text)
                        emit(AssistantEvent.Answer(d.text))
                    }
                    is ChatDelta.Call -> calls += d.call
                    is ChatDelta.Failed -> failure = d
                }
            }
            failure?.let { return emit(AssistantEvent.Failed(AssistantFailure.AiServer, it.error.message)) }
            if (calls.isEmpty()) return emit(AssistantEvent.Done())
            messages += ChatMessage.Assistant(text.toString(), calls.toList())
            for (call in calls) messages += ChatMessage.ToolResult(call.id, resultText(tools.call(call.name, call.args)))
        }
        emit(AssistantEvent.Done())
    }

    private fun resultText(r: ToolResult): String = if (r.ok) r.text else "error: ${r.text}"

    /** "brightness set to 60%" -> "Brightness set to 60%." */
    private fun sentence(s: String): String =
        s.replaceFirstChar { it.uppercaseChar() }.let { if (it.endsWith('.') || it.endsWith('!') || it.endsWith('?')) it else "$it." }
}
