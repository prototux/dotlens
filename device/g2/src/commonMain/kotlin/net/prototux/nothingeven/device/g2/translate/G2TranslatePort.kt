package net.prototux.nothingeven.device.g2.translate

import g2.translate.TranslateDataPackage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.device.TranslatePort
import net.prototux.nothingeven.core.device.TranslateRequest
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
 * [TranslatePort] on the G2's native Translate (SID 5, evenapp v1 `docs/PROTOCOL_NATIVE.md` §6). Behaviour
 * ported from evenapp v1 `python/eveng2/native/translate.py`: a refused OPEN with `MAGIC_DUPLICATE` is sent
 * again with a fresh magic after [RETRY_GAP], up to [OPEN_RETRIES] times (the official app's behaviour, per v1);
 * a language pick is acknowledged before it is reported; a heartbeat goes out every [HEARTBEAT_INTERVAL]
 * while a session is open. [run] must run while the driver runs.
 */
class G2TranslatePort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
) : TranslatePort {
    private val lock = Mutex()
    private val inbound = Channel<TranslateDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<TranslateRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<TranslateRequest> = requestFlow.asSharedFlow()

    @Volatile
    private var isOpen = false

    /** Called by the inbound router for every Translate frame; only the right lens's notifies count (§0.2). */
    fun onInbound(lens: Lens, notify: Boolean, p: TranslateDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("translate: inbound queue full, frame dropped")
    }

    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) handle(p)
    }

    override suspend fun open(pair: LanguagePair, languages: List<TranslateLanguage>): PortResult = lock.withLock {
        val open = request { TranslateMessages.open(it, pair, languages) }
        var reply = transport.send(open)
        var retries = 0
        while (TranslateMessages.errorCode(reply) == TranslateMessages.MAGIC_DUPLICATE && retries < OPEN_RETRIES) {
            retries++
            log("translate: open refused (magic duplicate), retry $retries")
            sleep(RETRY_GAP)
            reply = transport.send(open)
        }
        result(reply, TranslateMessages.errorCode(reply)).also { if (it == PortResult.Ok) isOpen = true }
    }

    override suspend fun result(source: String, translation: String, final: Boolean): PortResult = lock.withLock {
        if (!isOpen) return@withLock PortResult.Rejected(null, "translate: no session open")
        send { TranslateMessages.result(it, source, translation, final) }
    }

    override suspend fun close(): PortResult = lock.withLock {
        val wasOpen = isOpen
        isOpen = false
        if (!wasOpen) PortResult.Ok else send { TranslateMessages.close(it) }
    }

    private suspend fun handle(p: TranslateDataPackage) {
        val request = TranslateMessages.request(p) ?: return
        when (request) {
            TranslateRequest.Closed -> isOpen = false
            is TranslateRequest.LanguagePicked -> {
                val r = transport.send(request(ReplyKey.None) { TranslateMessages.languageAccepted(it) })
                if (r !is G2Reply.Written) log("translate: language answer not sent: $r")
            }
            else -> {}
        }
        requestFlow.emit(request)
    }

    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (!isOpen) continue
            val r = transport.send(request(ReplyKey.None, FramePurpose.Heartbeat) { TranslateMessages.heartbeat(it) })
            if (r is G2Reply.Failed && r.result == PortResult.NotConnected) isOpen = false
        }
    }

    private suspend fun send(build: (Int) -> ByteArray): PortResult {
        val reply = transport.send(request(build = build))
        return result(reply, TranslateMessages.errorCode(reply))
    }

    private fun result(reply: G2Reply, code: Int?): PortResult =
        if (code != null && code != 0) PortResult.Rejected(code, "translate: error code $code") else reply.toPortResult()

    private fun request(reply: ReplyKey = ReplyKey.MsgId, purpose: FramePurpose = FramePurpose.Content, build: (Int) -> ByteArray) =
        G2Request(TranslateMessages.SID, reply = reply, timeout = timeout, purpose = purpose, build = build)

    companion object {
        /** v1 `HEARTBEAT_S` (Python; its Kotlin app used 5 s). The firmware's deadline is unknown. */
        val HEARTBEAT_INTERVAL: Duration = 4.seconds

        /** v1: the official app waits 1 s and retries a refused OPEN, up to 5 times. */
        val RETRY_GAP: Duration = 1.seconds
        const val OPEN_RETRIES = 5

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64
    }
}
