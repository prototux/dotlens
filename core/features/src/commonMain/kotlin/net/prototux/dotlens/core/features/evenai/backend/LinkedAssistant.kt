package net.prototux.nothingeven.core.features.evenai.backend

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolSpec
import net.prototux.nothingeven.core.features.evenai.tools.parametersSchema
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent as LinkEvent
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.assistant.DeviceTool
import net.prototux.nothingeven.core.providers.assistant.DeviceTools as LinkTools
import net.prototux.nothingeven.core.providers.llm.ToolSpec as LinkSpec
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend as LinkBackend

/**
 * A :core:providers assistant with its own link (lapin) as a turn backend. Lapin declares its tools once per link
 * (`hello`) while the feature builds them per turn (each turn has its own cards), so the link offers the specs of
 * the turn that opened it and calls the running turn's tools; a turn with a different tool list relinks.
 *
 * A turn that finds the link down within [onlineWait], or fails before the question was heard, reports
 * [AssistantFailure.Unreachable], which lets the feature fall back to the pipeline.
 */
class LinkedAssistant(
    private val backend: LinkBackend,
    private val scope: CoroutineScope,
    private val onlineWait: Duration = ONLINE_WAIT,
) : AssistantBackend {
    private val lock = Mutex()
    private var link: Job? = null
    private var linked: List<ToolSpec>? = null

    @Volatile
    private var current: DeviceTools = DeviceTools.NONE

    /** The last turn ended on a question: the next spoken turn answers it (lapin `session_end.follow_up`). */
    @Volatile
    private var followUp = false

    /** The link's state, for the settings screen's readiness line. */
    val status: StateFlow<AssistantStatus> get() = backend.status

    /** Drops the link (the server's settings changed); a later turn links again. */
    fun close() {
        link?.cancel()
        link = null
        linked = null
    }

    override fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools): Flow<AssistantEvent> =
        turn(tools) { backend.session(trigger, mic, followUp.also { followUp = false }) }

    override fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent> = turn(tools) { backend.ask(question) }

    private fun turn(tools: DeviceTools, start: () -> Flow<LinkEvent>): Flow<AssistantEvent> = channelFlow {
        if (!online(tools)) {
            send(AssistantEvent.Failed(AssistantFailure.Unreachable, offlineReason()))
            return@channelFlow
        }
        var heard = false
        var answered = false
        var voice: Channel<PcmChunk>? = null
        val confirms = mutableListOf<Job>()
        try {
            start().collect { e ->
                when (e) {
                    LinkEvent.Listening, is LinkEvent.Ack, is LinkEvent.ToolRan, LinkEvent.ListenRequested, is LinkEvent.Volume -> Unit
                    is LinkEvent.Question -> {
                        heard = true
                        send(AssistantEvent.Question(e.text, e.final))
                    }
                    LinkEvent.Thinking -> send(AssistantEvent.Thinking)
                    is LinkEvent.Reply -> {
                        answered = true
                        send(AssistantEvent.Answer(e.text))
                    }
                    // "I did not hear anything." and server errors: shown when nothing else answered.
                    is LinkEvent.Notice -> if (!answered) {
                        answered = true
                        send(AssistantEvent.Answer(e.text))
                    }
                    is LinkEvent.Voice -> {
                        val out = voice ?: Channel<PcmChunk>(Channel.UNLIMITED).also {
                            voice = it
                            send(AssistantEvent.Voice(it.consumeAsFlow()))
                        }
                        out.send(e.pcm)
                    }
                    is LinkEvent.VoiceEnd -> voice = voice?.let { it.close(); null }
                    is LinkEvent.Confirm -> {
                        val answer = CompletableDeferred<Boolean>()
                        send(AssistantEvent.Confirm(e.summary, e.tool, answer))
                        confirms += launch { backend.confirm(answer.await()) }
                    }
                    is LinkEvent.TurnEnd -> {
                        followUp = e.followUp
                        send(AssistantEvent.Done(e.followUp))
                    }
                    is LinkEvent.Failed -> send(
                        AssistantEvent.Failed(if (heard) AssistantFailure.AiServer else AssistantFailure.Unreachable, e.error.message),
                    )
                }
            }
        } finally {
            voice?.close()
            // An unanswered confirmation timed out on the server; nothing is left to tell it.
            confirms.forEach { it.cancel() }
        }
    }

    private suspend fun online(tools: DeviceTools): Boolean {
        current = tools
        lock.withLock {
            if (linked != tools.specs || link?.isActive != true) {
                link?.cancelAndJoin()
                linked = tools.specs
                val offered = bridge(tools.specs)
                link = scope.launch { backend.connect(offered) }
            }
        }
        return withTimeoutOrNull(onlineWait) { backend.status.first { it is AssistantStatus.Online } } != null
    }

    private fun offlineReason(): String = when (val s = backend.status.value) {
        is AssistantStatus.Offline -> s.reason ?: "not connected"
        AssistantStatus.Connecting -> "still connecting"
        is AssistantStatus.Pending -> s.message
        is AssistantStatus.Refused -> s.message
        is AssistantStatus.Online -> "connected"
    }

    /** The link's tools: fixed [specs], each call run by the turn in progress. */
    private fun bridge(specs: List<ToolSpec>) = object : LinkTools {
        override val tools = specs.map { DeviceTool(LinkSpec(it.name, it.description, it.parametersSchema()), it.confirm, it.silent) }

        override suspend fun call(name: String, args: JsonObject): JsonObject {
            val r = current.call(name, ToolArgs.fromJson(args))
            return JsonObject(if (r.ok) mapOf("ok" to JsonPrimitive(true), "result" to JsonPrimitive(r.text)) else mapOf("error" to JsonPrimitive(r.text)))
        }
    }

    companion object {
        /** How long a turn waits for the link (ours): a cold start includes lapin's hello and welcome. */
        val ONLINE_WAIT: Duration = 5.seconds
    }
}
