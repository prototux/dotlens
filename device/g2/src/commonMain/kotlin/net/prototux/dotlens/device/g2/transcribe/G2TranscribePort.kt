package net.prototux.nothingeven.device.g2.transcribe

import g2.transcribe.TranscribeCmd
import g2.transcribe.TranscribeDataPackage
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
import net.prototux.nothingeven.core.device.TranscribePort
import net.prototux.nothingeven.core.device.TranscribeRequest
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [TranscribePort] on the G2's Transcribe service (SID 10), shaped like Translate (see [TranscribeMessages] for
 * why it is unverified). A firmware without the service answers nothing, so [open] then fails with "no reply";
 * the feature keeps transcribing on the phone. [run] must run while the driver runs.
 */
class G2TranscribePort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
) : TranscribePort {
    private val lock = Mutex()
    private val inbound = Channel<TranscribeDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<TranscribeRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<TranscribeRequest> = requestFlow.asSharedFlow()

    @Volatile
    private var isOpen = false

    fun onInbound(lens: Lens, notify: Boolean, p: TranscribeDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("transcribe: inbound queue full, frame dropped")
    }

    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) {
            val request = TranscribeMessages.request(p) ?: continue
            if (request == TranscribeRequest.Closed) isOpen = false
            requestFlow.emit(request)
        }
    }

    override suspend fun open(): PortResult = lock.withLock {
        send { TranscribeMessages.control(it, TranscribeCmd.OPEN) }.also { if (it == PortResult.Ok) isOpen = true }
    }

    override suspend fun caption(text: String, final: Boolean): PortResult = lock.withLock {
        if (!isOpen) return@withLock PortResult.Rejected(null, "transcribe: no session open")
        send { TranscribeMessages.result(it, text, final) }
    }

    override suspend fun close(): PortResult = lock.withLock {
        val wasOpen = isOpen
        isOpen = false
        if (!wasOpen) PortResult.Ok else send { TranscribeMessages.control(it, TranscribeCmd.CLOSE) }
    }

    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (!isOpen) continue
            val r = transport.send(request(ReplyKey.None, FramePurpose.Heartbeat) { TranscribeMessages.heartbeat(it) })
            if (r is G2Reply.Failed && r.result == PortResult.NotConnected) isOpen = false
        }
    }

    private suspend fun send(build: (Int) -> ByteArray): PortResult {
        val reply = transport.send(request(build = build))
        val code = TranscribeMessages.errorCode(reply)
        return if (code != null && code != 0) PortResult.Rejected(code, "transcribe: error code $code") else reply.toPortResult()
    }

    private fun request(reply: ReplyKey = ReplyKey.MsgId, purpose: FramePurpose = FramePurpose.Content, build: (Int) -> ByteArray) =
        G2Request(TranscribeMessages.SID, reply = reply, timeout = timeout, purpose = purpose, build = build)

    companion object {
        /** Translate's interval (v1); Transcribe's deadline is unknown. */
        val HEARTBEAT_INTERVAL: Duration = 4.seconds

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64
    }
}
