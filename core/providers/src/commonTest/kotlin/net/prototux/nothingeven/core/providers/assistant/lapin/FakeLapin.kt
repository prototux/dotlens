package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.providers.assistant.AssistantEvent
import net.prototux.nothingeven.core.providers.assistant.AssistantStatus
import net.prototux.nothingeven.core.providers.assistant.DeviceTools
import kotlin.random.Random

/** The server end of one [LapinSocket]: what the test says goes to the client, what the client sends is kept. */
class FakeLapinServer {
    private val toClient = Channel<LapinFrame>(Channel.UNLIMITED)
    val fromClient = Channel<LapinFrame>(Channel.UNLIMITED)
    var closedByClient = false
        private set

    val socket: LapinSocket = object : LapinSocket {
        override suspend fun receive(): LapinFrame? = toClient.receiveCatching().getOrNull()
        override suspend fun send(text: String) = fromClient.send(LapinFrame.Text(text))
        override suspend fun send(bytes: ByteArray) = fromClient.send(LapinFrame.Binary(bytes))
        override suspend fun close() {
            closedByClient = true
            toClient.close()
        }
    }

    fun say(json: String) {
        toClient.trySend(LapinFrame.Text(json))
    }

    fun sayAudio(streamId: Int, pcm: ByteArray) {
        val id = ByteArray(4) { (streamId ushr (8 * it)).toByte() }
        toClient.trySend(LapinFrame.Binary(byteArrayOf(LapinProtocol.AUDIO_DOWN) + id + pcm))
    }

    /** The server drops the link. */
    fun hangUp() {
        toClient.close()
    }

    /** The next JSON message, skipping binary frames and (unless asked for) `state` reports. */
    suspend fun nextJson(states: Boolean = false): JsonObject {
        while (true) {
            val frame = fromClient.receive()
            if (frame !is LapinFrame.Text) continue
            val m = Json.parseToJsonElement(frame.text).jsonObject
            if (!states && m.type == "state") continue
            return m
        }
    }

    suspend fun nextBinary(): ByteArray {
        while (true) {
            val frame = fromClient.receive()
            if (frame is LapinFrame.Binary) return frame.bytes
        }
    }

    /** Everything already sent and not read yet. */
    fun drain(): List<LapinFrame> = generateSequence { fromClient.tryReceive().getOrNull() }.toList()
}

val JsonObject.type: String get() = this["type"]?.jsonPrimitive?.content.orEmpty()

/** A backend whose every connection attempt opens a new [FakeLapinServer], handed out by [servers]. */
class LapinHarness(
    private val scope: TestScope,
    val cfg: LapinConfig = LapinConfig("ws://lapin.lan:8765/v1/device"),
    private val reachable: () -> Boolean = { true },
) {
    val servers = Channel<FakeLapinServer>(Channel.UNLIMITED)
    var opens = 0
        private set
    val identity = LapinIdentity("glasses-test", "token-test")
    val backend = LapinBackend(
        cfg,
        LapinConnector {
            opens++
            if (!reachable()) throw kotlinx.io.IOException("connection refused")
            FakeLapinServer().also { servers.trySend(it) }.socket
        },
        { identity },
        Random(1),
    )
    val unsolicited = Channel<AssistantEvent>(Channel.UNLIMITED)

    init {
        scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { backend.unsolicited.collect { unsolicited.send(it) } }
    }

    fun start(tools: DeviceTools = DeviceTools.None) {
        scope.backgroundScope.launch { backend.connect(tools) }
    }

    /** Accepts the next connection: reads the hello and answers welcome. */
    suspend fun online(): FakeLapinServer {
        val server = servers.receive()
        check(server.nextJson().type == "hello")
        server.say("""{"type":"welcome","server":"lapin","version":"1.0"}""")
        backend.status.first { it is AssistantStatus.Online }
        return server
    }

    /** Collects [flow] into a channel the test reads at its pace. */
    fun collect(flow: Flow<AssistantEvent>): Pair<Channel<AssistantEvent>, kotlinx.coroutines.Job> {
        val events = Channel<AssistantEvent>(Channel.UNLIMITED)
        val job = scope.backgroundScope.launch { flow.collect { events.send(it) } }
        return events to job
    }
}
