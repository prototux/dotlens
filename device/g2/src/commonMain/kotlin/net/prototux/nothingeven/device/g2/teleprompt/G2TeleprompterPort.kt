package net.prototux.nothingeven.device.g2.teleprompt

import g2.teleprompt.TelepromptCommandId
import g2.teleprompt.TelepromptCtrlCmd
import g2.teleprompt.TelepromptDataPackage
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
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterPort
import net.prototux.nothingeven.core.device.TeleprompterRequest
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.device.TeleprompterStart
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.teleprompt.TeleprompterLayout.Companion.LINES_PER_PAGE
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [TeleprompterPort] on the G2's native Teleprompt (SID 6, evenapp v1 `docs/PROTOCOL_NATIVE.md` §4). [start]
 * sends CONTROL START and the first [PRELOAD_PAGES]; the glasses pull every other page with PAGE_DATA_REQUEST,
 * which this port answers from the started script's [TeleprompterLayout]. Glasses-menu starts come in as
 * [TeleprompterRequest.ListScripts] and [TeleprompterRequest.Select]; a 2.4.1 mode switch is acknowledged here.
 * [run] must run while the driver runs.
 */
class G2TeleprompterPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
) : TeleprompterPort {
    private val lock = Mutex()
    private val inbound = Channel<TelepromptDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<TeleprompterRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<TeleprompterRequest> = requestFlow.asSharedFlow()

    /** The running script; null while nothing is up. */
    @Volatile
    private var layout: TeleprompterLayout? = null

    /** The line last synced (AI follow) or scrolled to, for the heartbeat. */
    @Volatile
    private var line = 0

    fun onInbound(lens: Lens, notify: Boolean, p: TelepromptDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("teleprompt: inbound queue full, frame dropped")
    }

    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) handle(p)
    }

    override suspend fun list(scripts: List<TeleprompterScript>, mode: TeleprompterMode): PortResult = lock.withLock {
        send { TelepromptMessages.fileList(it, scripts, mode) }
    }

    override suspend fun start(start: TeleprompterStart): PortResult = lock.withLock {
        val l = TeleprompterLayout.of(start.text)
        val first = l.lineAt(start.startAt)
        // Set before START so a page request arriving with the answer finds the script.
        layout = l
        line = first
        val r = send { TelepromptMessages.start(it, l, start, first) }
        if (r != PortResult.Ok) {
            layout = null
            return@withLock r
        }
        val from = first / LINES_PER_PAGE
        for (page in from until minOf(from + PRELOAD_PAGES, l.pageCount)) {
            val p = send { TelepromptMessages.page(it, l, page) }
            if (p != PortResult.Ok) return@withLock p
        }
        PortResult.Ok
    }

    override suspend fun follow(position: Int): PortResult = lock.withLock {
        val l = layout ?: return@withLock PortResult.Rejected(null, "teleprompt: no script up")
        val target = l.lineAt(position)
        if (target == line) return@withLock PortResult.Ok
        line = target
        send { TelepromptMessages.aiSync(it, target) }
    }

    override suspend fun stop(): PortResult = lock.withLock { closeSession() }

    private suspend fun handle(p: TelepromptDataPackage) {
        when (p.commandId) {
            TelepromptCommandId.TELEPROMPT_PAGE_DATA_REQUEST -> answerPage(p.pageDataReq?.pageId ?: 0)
            TelepromptCommandId.TELEPROMPT_FILE_LIST_REQUEST -> requestFlow.emit(TeleprompterRequest.ListScripts)
            TelepromptCommandId.TELEPROMPT_FILE_SELECT ->
                p.fileSelect?.fileId?.utf8()?.let { requestFlow.emit(TeleprompterRequest.Select(it)) }
            TelepromptCommandId.TELEPROMPT_PAGE_SCROLL_SYNC -> scrolled(p.scrollSync?.pageId ?: 0, p.scrollSync?.lineId ?: 0)
            TelepromptCommandId.TELEPROMPT_STATUS_NOTIFY -> when (p.statusNotify?.cmd) {
                TelepromptCtrlCmd.PAUSE -> requestFlow.emit(TeleprompterRequest.Paused)
                TelepromptCtrlCmd.RESUME -> requestFlow.emit(TeleprompterRequest.Resumed)
                TelepromptCtrlCmd.CLOSE -> {
                    layout = null
                    requestFlow.emit(TeleprompterRequest.Closed)
                }
                else -> {}
            }
            TelepromptCommandId.TELEPROMPT_OS_REQUEST_MODE_SWITCH -> {
                val r = transport.send(request(ReplyKey.None) { TelepromptMessages.modeAccepted(it) })
                if (r !is G2Reply.Written) log("teleprompt: mode switch answer not sent: $r")
                p.modeSwitchReq?.mode?.let { requestFlow.emit(TeleprompterRequest.ModeSwitched(TelepromptMessages.mode(it))) }
            }
            TelepromptCommandId.TELEPROMPT_OS_REQUEST_END_SESSION -> {
                val r = lock.withLock { closeSession() }
                if (r != PortResult.Ok) log("teleprompt: end of session not confirmed: $r")
                requestFlow.emit(TeleprompterRequest.Closed)
            }
            TelepromptCommandId.TELEPROMPT_PAGE_LOAD_DONE -> p.loadDone?.let { log("teleprompt: glasses loaded pages ${it.startPageId}-${it.endPageId}") }
            else -> {}
        }
    }

    private suspend fun answerPage(page: Int) {
        val r = lock.withLock {
            val l = layout ?: return@withLock null
            if (page !in 0 until l.pageCount) {
                log("teleprompt: glasses asked for page $page of ${l.pageCount}")
                return@withLock null
            }
            send { TelepromptMessages.page(it, l, page) }
        }
        if (r != null && r != PortResult.Ok) log("teleprompt: page $page not sent: $r")
    }

    private suspend fun scrolled(page: Int, lineInPage: Int) {
        val l = layout ?: return
        line = (page * LINES_PER_PAGE + lineInPage).coerceIn(0, l.lines.lastIndex)
        requestFlow.emit(TeleprompterRequest.Scrolled(l.offsetOf(line)))
    }

    /** Under [lock]. */
    private suspend fun closeSession(): PortResult {
        if (layout == null) return PortResult.Ok
        layout = null
        return send { TelepromptMessages.close(it) }
    }

    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (layout == null) continue
            val at = line
            val r = transport.send(request(ReplyKey.None, FramePurpose.Heartbeat) { TelepromptMessages.heartbeat(it, at) })
            if (r is G2Reply.Failed && r.result == PortResult.NotConnected) layout = null
        }
    }

    private suspend fun send(build: (Int) -> ByteArray): PortResult {
        val reply = transport.send(request(build = build))
        val code = TelepromptMessages.errorCode(reply)
        return if (code != null && code != 0) PortResult.Rejected(code, "teleprompt: error code $code") else reply.toPortResult()
    }

    private fun request(reply: ReplyKey = ReplyKey.MsgId, purpose: FramePurpose = FramePurpose.Content, build: (Int) -> ByteArray) =
        G2Request(TelepromptMessages.SID, reply = reply, timeout = timeout, purpose = purpose, build = build)

    companion object {
        /** v1 sent pages 0-2 after START; the glasses pull the rest (5 behind, 8 ahead, §4.1 [F]). */
        const val PRELOAD_PAGES = 3

        /** v1's Kotlin app (its Python app used 6 s); whether the firmware needs it is unknown. */
        val HEARTBEAT_INTERVAL: Duration = 5.seconds

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64
    }
}
