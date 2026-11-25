package net.prototux.nothingeven.device.g2.conversate

import g2.conversate.ConversateCommandId
import g2.conversate.ConversateDataPackage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.conversate.ConversatePort
import net.prototux.nothingeven.core.device.conversate.ConversateRequest
import net.prototux.nothingeven.core.device.conversate.ConversateSetup
import net.prototux.nothingeven.core.device.conversate.CueCard
import net.prototux.nothingeven.core.device.conversate.PrepNote
import net.prototux.nothingeven.core.device.conversate.PrepNoteItem
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [ConversatePort] on the G2's native Conversate (SID 0x0B, `PROTOCOL_NATIVE.md` §5): CONTROL START with the
 * settings, the prep note in packets, captions as TRANSCRIBE_DATA, cue cards as TAG_DATA and a heartbeat while
 * the session is open. Ported from evenapp v1 `python/eveng2/native/conversate.py` and
 * `android/…/native/ConversateNative.kt`.
 *
 * The glasses' schema (2.3.2 or 2.4.1) is unknown until they send something only 2.4.1 sends (an interface or
 * language switch, an end-session request); until then the port sends 2.3.2 shapes and tag numbers, which a
 * 2.4.1 firmware still draws (as other card styles). [v241] forces it. [run] must run while the driver runs.
 */
class G2ConversatePort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
    v241: Boolean? = null,
) : ConversatePort {
    private val lock = Mutex()
    private val inbound = Channel<ConversateDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<ConversateRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<ConversateRequest> = requestFlow.asSharedFlow()

    @Volatile
    private var schema241: Boolean? = v241

    /** A session is open on the glasses: heartbeats go out. */
    @Volatile
    private var open = false

    /** Called by the inbound router for every Conversate frame; only the right lens's notifies count (§0.2). */
    fun onInbound(lens: Lens, notify: Boolean, p: ConversateDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("conversate: inbound queue full, frame dropped")
    }

    /** Turns glasses notifies into [requests] and sends the heartbeat while a session is open. */
    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) handle(p)
    }

    override suspend fun prepNotes(notes: List<PrepNoteItem>, setup: ConversateSetup): PortResult = lock.withLock {
        send { ConversateMessages.noteList(it, notes, setup, is241) }
    }

    override suspend fun start(setup: ConversateSetup, note: PrepNote?): PortResult = lock.withLock {
        val packets = note?.let { ConversateMessages.notePackets(it.text) }.orEmpty()
        val r = send { ConversateMessages.start(it, setup, note?.title, packets.size, is241) }
        if (r != PortResult.Ok) return@withLock r
        open = true
        for ((i, text) in packets.withIndex()) {
            val p = send { ConversateMessages.notePacket(it, i, text) }
            if (p != PortResult.Ok) return@withLock p
        }
        PortResult.Ok
    }

    /** Short timeout: a caption the glasses did not confirm is superseded by the next one anyway. */
    override suspend fun caption(text: String, final: Boolean): PortResult = lock.withLock {
        send(timeout = minOf(timeout, CAPTION_TIMEOUT)) { ConversateMessages.caption(it, text, final) }
    }

    override suspend fun cue(card: CueCard): PortResult = lock.withLock {
        val type = if (is241) CueTags.v241(card.kind) else CueTags.legacy(card.kind)
        send { ConversateMessages.tag(it, type, card.id, card.title, card.text) }
    }

    override suspend fun configure(setup: ConversateSetup): PortResult = lock.withLock {
        send { ConversateMessages.configure(it, setup, is241) }
    }

    override suspend fun interfaceSwitched(captions: Boolean, cues: Boolean, accepted: Boolean): PortResult = lock.withLock {
        send { ConversateMessages.interfaceSwitched(it, captions, cues, accepted) }
    }

    override suspend fun languageSwitched(accepted: Boolean): PortResult = lock.withLock {
        send { ConversateMessages.languageSwitched(it, accepted) }
    }

    override suspend fun close(): PortResult = lock.withLock {
        open = false
        send { ConversateMessages.close(it) }
    }

    private suspend fun handle(p: ConversateDataPackage) {
        if (ConversateInbound.isV241(p) && schema241 != true) {
            schema241 = true
            log("conversate: glasses speak the 2.4.1 schema")
        }
        val request = ConversateInbound.request(p) ?: return
        if (request == ConversateRequest.Closed) open = false
        requestFlow.emit(request)
    }

    /** Period unknown (§5 flow step 2); v1 sent one every 5 s and the glasses close after ~60 s idle (VERIFIED). */
    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (!open) continue
            val r = send(FramePurpose.Heartbeat) { ConversateMessages.heartbeat(it) }
            if (r == PortResult.NotConnected) open = false
        }
    }

    private val is241: Boolean get() = schema241 == true

    private suspend fun send(
        purpose: FramePurpose = FramePurpose.Content,
        timeout: Duration = this.timeout,
        build: (Int) -> ByteArray,
    ): PortResult {
        val reply = transport.send(
            G2Request(SID, reply = ReplyKey.MsgId, timeout = timeout, purpose = purpose, build = build),
        )
        return result(reply)
    }

    /** A COMM_RESP with an error is a refusal; otherwise the reply's own status. */
    private fun result(reply: G2Reply): PortResult {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? ConversateDataPackage
        if (body?.commandId == ConversateCommandId.CONVERSATE_COMM_RESP) {
            body.commResp?.let(ConversateInbound::refusal)?.let { return PortResult.Rejected(it, "conversate: error $it") }
        }
        return reply.toPortResult()
    }

    companion object {
        /** `service_id_def.proto` UI_CONVERSATE_APP_ID. */
        const val SID = 11

        /** v1 `cvHeartbeat` every 5 s (`ConversateNative.start`); unverified on hardware. */
        val HEARTBEAT_INTERVAL: Duration = 5.seconds

        /** v1 waited 500 ms for a caption's ack (`timeout=0.5`). */
        val CAPTION_TIMEOUT: Duration = 500.milliseconds

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64
    }
}
