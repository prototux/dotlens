package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.assistant.AssistantBackend
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.assistant.DeviceTools
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.networkError
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.prim
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.http.str
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

/**
 * The glasses as one device of a lapin assistant (docs/LAPIN.md), over one WebSocket. Ported from evenapp v1
 * `lapin/client.py` (`LapinLink`: hello, pending, welcome, reconnect with back-off, frames, probe) and
 * `lapin/assistant.py` (turns in [LapinTurn], device tools here). Tool calls run whenever they arrive, inside
 * or outside a turn.
 */
class LapinBackend internal constructor(
    private val cfg: LapinConfig,
    private val connector: LapinConnector,
    private val identity: suspend () -> LapinIdentity,
    private val random: Random = Random.Default,
) : AssistantBackend, ConnectionTest {
    private val host = redact(cfg.url)
    private val _status = MutableStateFlow<AssistantStatus>(AssistantStatus.Offline())
    override val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _unsolicited = MutableSharedFlow<AssistantEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val unsolicited: Flow<AssistantEvent> = _unsolicited.asSharedFlow()

    /** The socket while welcome'd; turns send on it. */
    private val online = MutableStateFlow<LapinSocket?>(null)
    private val turn = MutableStateFlow<TurnSlot?>(null)
    private val wakeIds = MutableStateFlow(0)
    private var offered: DeviceTools = DeviceTools.None

    override suspend fun connect(tools: DeviceTools) {
        offered = tools
        var failures = 0
        while (true) {
            failures = when (linkOnce(tools)) {
                LinkEnd.WasOnline -> 0
                LinkEnd.Failed -> failures
                // Wrong token or a blocked device: retrying quickly would only be noise.
                LinkEnd.Refused -> LapinProtocol.BACKOFF.lastIndex
            }
            val step = LapinProtocol.BACKOFF[minOf(failures, LapinProtocol.BACKOFF.lastIndex)]
            failures++
            delay(step + step * random.nextDouble(0.0, JITTER))
        }
    }

    private enum class LinkEnd { WasOnline, Failed, Refused }

    private sealed interface Handshake {
        data class Welcome(val server: String) : Handshake
        data class Refused(val message: String) : Handshake
        data class Failed(val why: String) : Handshake
    }

    private suspend fun linkOnce(tools: DeviceTools): LinkEnd {
        if (_status.value !is AssistantStatus.Refused) _status.value = AssistantStatus.Connecting
        val id = attempt("no device identity") { identity() } ?: return LinkEnd.Failed
        val socket = attempt(host) { withTimeoutOrNull(LapinProtocol.OPEN_TIMEOUT) { connector.open(cfg.url) } }
            ?: return LinkEnd.Failed
        try {
            return when (val h = handshake(socket, id, tools)) {
                is Handshake.Welcome -> {
                    serve(socket, tools, h.server)
                    offline("$host closed the link")
                    LinkEnd.WasOnline
                }
                is Handshake.Refused -> {
                    _status.value = AssistantStatus.Refused(h.message)
                    LinkEnd.Refused
                }
                is Handshake.Failed -> {
                    offline(h.why)
                    LinkEnd.Failed
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            offline(networkError(host, e).message)
            return LinkEnd.Failed
        } finally {
            online.value = null
            turn.value?.inbox?.trySend(Inbound.LinkLost)
            withContext(NonCancellable) { closeQuietly(socket) }
        }
    }

    /** Runs [block]; a failure or a null (a timeout) sets the status to offline, named after [what]. */
    private suspend fun <T : Any> attempt(what: String, block: suspend () -> T?): T? = try {
        block().also { if (it == null) offline("$what: no answer") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        offline(networkError(what, e).message)
        null
    }

    private fun offline(why: String) {
        // A refusal stays on screen until a welcome: it is the actionable one (v1).
        if (_status.value !is AssistantStatus.Refused) _status.value = AssistantStatus.Offline(why)
    }

    private suspend fun handshake(socket: LapinSocket, id: LapinIdentity, tools: DeviceTools): Handshake {
        socket.send(LapinProtocol.hello(cfg, id, tools.tools).toString())
        var reply = withTimeoutOrNull(LapinProtocol.HELLO_TIMEOUT) { nextJson(socket) }
            ?: return Handshake.Failed("$host did not answer the hello")
        if (reply.type() == "pending") {
            _status.value = AssistantStatus.Pending(id.deviceId, reply["message"].str().orEmpty())
            reply = awaitApproval(socket) ?: return Handshake.Failed("still waiting for approval; reconnecting")
        }
        return when (reply.type()) {
            "welcome" -> Handshake.Welcome(reply["server"].str() ?: "assistant")
            "error" -> Handshake.Refused(reply["message"].str() ?: "refused")
            else -> Handshake.Failed("$host: unexpected reply to hello (${reply.type()})")
        }
    }

    /** Stays connected while a human approves us on the server's web UI. */
    private suspend fun awaitApproval(socket: LapinSocket): JsonObject? {
        while (true) {
            val m = withTimeoutOrNull(LapinProtocol.APPROVAL_WAIT) { nextJson(socket) } ?: return null
            if (m.type() == "welcome" || m.type() == "error") return m
        }
    }

    private suspend fun serve(socket: LapinSocket, tools: DeviceTools, server: String) = coroutineScope {
        // The socket first: a caller that saw Online can start a turn at once.
        online.value = socket
        _status.value = AssistantStatus.Online(server)
        while (true) {
            when (val frame = socket.receive() ?: break) {
                is LapinFrame.Binary -> audio(frame.bytes)
                is LapinFrame.Text -> parse(frame.text)?.let { dispatch(it, socket, tools, this) }
            }
        }
        // Pending tool calls cannot answer on a closed socket.
        coroutineContext.cancelChildren()
    }

    private fun audio(bytes: ByteArray) {
        if (bytes.size < LapinProtocol.AUDIO_DOWN_HEADER || bytes[0] != LapinProtocol.AUDIO_DOWN) return
        toTurn(Inbound.Audio(bytes.copyOfRange(LapinProtocol.AUDIO_DOWN_HEADER, bytes.size)))
    }

    private fun dispatch(m: JsonObject, socket: LapinSocket, tools: DeviceTools, scope: CoroutineScope) {
        when (val type = m.type()) {
            "pong", "wake_ack", "earcon", "welcome" -> Unit
            "tool_call" -> scope.launch { runTool(m, socket, tools) }
            "listen" -> _unsolicited.tryEmit(AssistantEvent.ListenRequested)
            "set" -> {
                m["volume"].int()?.let { _unsolicited.tryEmit(AssistantEvent.Volume(it.coerceIn(0, MAX_VOLUME))) }
                if (m["mic_muted"].prim()?.booleanOrNull == true) toTurn(Inbound.MicMuted)
            }
            else -> if (!toTurn(Inbound.Message(type, m))) outsideTurn(type, m)
        }
    }

    /** Server messages with no turn to go to: the ones a user should still see. */
    private fun outsideTurn(type: String, m: JsonObject) {
        val event = when (type) {
            "error" -> AssistantEvent.Notice(m["message"].str() ?: "server error")
            "reply" -> m["text"].str()?.takeIf { it.isNotEmpty() }?.let { AssistantEvent.Notice(it) }
            "confirm" -> AssistantEvent.Confirm(m["summary"].str().orEmpty(), m["tool"].str().orEmpty())
            else -> null
        }
        event?.let { _unsolicited.tryEmit(it) }
    }

    private fun toTurn(i: Inbound): Boolean = turn.value?.inbox?.trySend(i)?.isSuccess == true

    /** v1 `tools.call`: always answers, inside the budget, with what the model should read. */
    private suspend fun runTool(m: JsonObject, socket: LapinSocket, tools: DeviceTools) {
        val name = m["name"].str().orEmpty()
        val args = m["args"].obj() ?: JsonObject(emptyMap())
        val result = callTool(tools, name, args)
        val reply = buildJsonObject {
            put("type", "tool_result")
            put("call_id", m["call_id"] ?: JsonNull)
            put("result", result)
        }
        try {
            socket.send(reply.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        val ran = AssistantEvent.ToolRan(name, args, result)
        if (!toTurn(Inbound.Event(ran))) _unsolicited.tryEmit(ran)
    }

    private suspend fun callTool(tools: DeviceTools, name: String, args: JsonObject): JsonObject {
        if (!cfg.tools || tools.tools.none { it.spec.name == name } || (cfg.onlyTools.isNotEmpty() && name !in cfg.onlyTools)) {
            return toolError("the glasses have no action named '$name'")
        }
        return try {
            withTimeoutOrNull(LapinProtocol.TOOL_BUDGET) { tools.call(name, args) }
                ?: toolError("the glasses did not finish $name in time")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toolError("${e::class.simpleName}: ${e.message.orEmpty()}")
        }
    }

    private fun toolError(why: String): JsonObject = buildJsonObject { put("error", why) }

    override fun session(t: AiTrigger, mic: Flow<Pcm16k>, followUp: Boolean): Flow<AssistantEvent> = turnFlow { running ->
        running.send(
            LapinProtocol.message("wake") {
                put("wake_id", running.wakeId)
                put("source", if (followUp) "followup" else "button")
                put("score", 1)
                put("preroll_ms", 0)
            },
        )
        running.listen(mic)
    }

    override fun ask(text: String, speak: Boolean): Flow<AssistantEvent> = turnFlow { running ->
        val q = text.trim()
        running.emit(AssistantEvent.Question(q, final = true))
        running.send(
            LapinProtocol.message("text") {
                put("text", q)
                put("speak", speak || cfg.speakTyped)
            },
        )
        running.thinking()
    }

    private fun turnFlow(start: suspend (LapinTurn) -> Unit): Flow<AssistantEvent> = channelFlow {
        val socket = online.value
        if (socket == null) {
            send(AssistantEvent.Failed(notOnline()))
            return@channelFlow
        }
        val slot = TurnSlot()
        turn.getAndUpdate { slot }?.inbox?.trySend(Inbound.Superseded)
        val running = LapinTurn(cfg, socket, slot, this, wakeIds.updateAndGet { it + 1 })
        try {
            start(running)
            running.loop()
        } finally {
            turn.compareAndSet(slot, null)
            running.stopMic()
            // The collector went away mid-turn (screen closed): stop the server too (v1 `cancel`).
            if (running.needsCancel) withContext(NonCancellable) { running.send(LapinProtocol.message("button") { put("action", "cancel") }) }
        }
    }

    private fun notOnline(): ProviderError = when (val s = _status.value) {
        is AssistantStatus.Pending -> ProviderError.Source("approve ${s.deviceId} on the assistant's web UI first")
        is AssistantStatus.Refused -> ProviderError.Source("the assistant refused this device: ${s.message}")
        else -> ProviderError.Network("the assistant server is not reachable")
    }

    override suspend fun confirm(yes: Boolean): Boolean {
        val socket = online.value ?: return false
        return try {
            socket.send(LapinProtocol.message("confirm_reply") { put("yes", yes) })
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /**
     * A throwaway connection with the same identity and tools (v1 `probe`): a `pending` answer here means the
     * glasses still have to be approved.
     */
    override suspend fun testConnection(): ProviderResult<String> {
        val id = try {
            identity()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ProviderResult.Failed(ProviderError.Source("no device identity: ${e::class.simpleName}"))
        }
        val socket = try {
            withTimeoutOrNull(LapinProtocol.OPEN_TIMEOUT) { connector.open(cfg.url) }
                ?: return ProviderResult.Failed(ProviderError.Network("$host: no answer"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ProviderResult.Failed(networkError(host, e))
        }
        return try {
            socket.send(LapinProtocol.hello(cfg, id, offered.tools).toString())
            val reply = withTimeoutOrNull(LapinProtocol.PROBE_TIMEOUT) { nextJson(socket) }
                ?: return ProviderResult.Failed(ProviderError.Network("$host did not answer the hello"))
            when (reply.type()) {
                "welcome" -> ProviderResult.Ok("${reply["server"].str() ?: "assistant"} v${reply["version"].str() ?: "?"}: it knows this device")
                "pending" -> ProviderResult.Failed(ProviderError.Source("not approved yet: approve ${id.deviceId} on the assistant's web UI"))
                else -> ProviderResult.Failed(ProviderError.Source(reply["message"].str()?.take(MESSAGE_CHARS) ?: "refused"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult.Failed(networkError(host, e))
        } finally {
            withContext(NonCancellable) { closeQuietly(socket) }
        }
    }

    private companion object {
        const val JITTER = 0.25
        const val MAX_VOLUME = 100
        const val MESSAGE_CHARS = 200
    }
}

/** The next JSON object on [socket]; binary and unreadable text frames are skipped. Null once it closed. */
internal suspend fun nextJson(socket: LapinSocket): JsonObject? {
    while (true) {
        val frame = socket.receive() ?: return null
        if (frame is LapinFrame.Text) parse(frame.text)?.let { return it }
    }
}

private fun parse(text: String): JsonObject? = try {
    parseJson(text).obj()
} catch (e: SerializationException) {
    null
}

private fun JsonObject.type(): String = this["type"].str().orEmpty()

private suspend fun closeQuietly(socket: LapinSocket) {
    try {
        socket.close()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Already closed.
    }
}
