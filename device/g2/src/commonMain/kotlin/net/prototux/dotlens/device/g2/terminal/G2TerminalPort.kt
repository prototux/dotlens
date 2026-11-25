package net.prototux.nothingeven.device.g2.terminal

import g2.terminal.TerminalCommandId
import g2.terminal.TerminalDataPackage
import g2.terminal.TerminalErrorCode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.device.terminal.TerminalRequest
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [TerminalPort] on the G2's Terminal app (SID 48). Every update is one `30-20` frame the glasses are expected to
 * echo by msgId, as the other native services do; a COMM_RESP with an error code is a refusal. While the app is
 * open (an Open went through, no Close or Exit since) a heartbeat goes out every [HEARTBEAT_INTERVAL].
 * [run] must run while the driver runs. All of it is inferred from the 2.4.1 schema; unverified on hardware.
 */
class G2TerminalPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
) : TerminalPort {
    private val inbound = Channel<TerminalDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<TerminalRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<TerminalRequest> = requestFlow.asSharedFlow()

    @Volatile
    private var isOpen = false

    /** Called by the inbound router for every Terminal frame; only the right lens's notifies count. */
    fun onInbound(lens: Lens, notify: Boolean, p: TerminalDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("terminal: inbound queue full, frame dropped")
    }

    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) {
            val r = TerminalInbound.request(p) ?: continue
            if (r == TerminalRequest.Exit) isOpen = false
            requestFlow.emit(r)
        }
    }

    override suspend fun send(update: TerminalUpdate): PortResult {
        val r = send(FramePurpose.Content) { TerminalMessages.encode(it, update) }
        when (update) {
            is TerminalUpdate.Open -> if (r == PortResult.Ok) isOpen = true
            is TerminalUpdate.Close -> isOpen = false
            else -> {}
        }
        return r
    }

    /** That the Terminal app needs a heartbeat at all, and its interval, are inferred from Even AI's (§1.4). */
    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (!isOpen) continue
            val r = send(FramePurpose.Heartbeat) { TerminalMessages.heartbeat(it) }
            if (r == PortResult.NotConnected) isOpen = false
        }
    }

    private suspend fun send(purpose: FramePurpose, build: (Int) -> ByteArray): PortResult =
        result(transport.send(G2Request(SID, reply = ReplyKey.MsgId, timeout = timeout, purpose = purpose, build = build)))

    private fun result(reply: G2Reply): PortResult {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? TerminalDataPackage
        val code = body?.takeIf { it.commandId == TerminalCommandId.TERMINAL_COMM_RESP }?.commResp?.errCode
        if (code != null && code != TerminalErrorCode.TERMINAL_SUCCESS) return PortResult.Rejected(code.value, "terminal: $code")
        return reply.toPortResult()
    }

    companion object {
        /** `service_id_def.proto` UI_TERMINAL_APP_ID. */
        const val SID = 48

        /** Ours, after Even AI's "one every 3-5 s" (`PROTOCOL_NATIVE.md` §1.4); unverified for Terminal. */
        val HEARTBEAT_INTERVAL: Duration = 5.seconds

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64
    }
}
