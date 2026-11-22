package net.prototux.nothingeven.device.g2.notes

import g2.common.eErrorCode
import g2.note.NoteCommandId
import g2.note.NoteCtrlCmd
import g2.note.NoteDataPackage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.notes.NoteDetail
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NotePageText
import net.prototux.nothingeven.core.device.notes.NotePort
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.device.notes.NoteSummary
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration

/**
 * [NotePort] on the G2 notes app (SID 18, `note.proto` 2.4.1). Added in 2.4.1 and never seen on the wire, so
 * everything here is read from the schema and unverified on hardware: the glasses' requests (161-168) arrive
 * as notifies from the right lens, our answers (1-6) are acked by a reply echoing the msgId, a COMM_RESP with an
 * error code is a refusal. [run] must run while the driver runs.
 */
class G2NotePort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val log: (String) -> Unit = {},
) : NotePort {
    private val inbound = Channel<NoteDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<NoteRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<NoteRequest> = requestFlow.asSharedFlow()

    /** Counts openings of the notes app; sent as `NoteListItem.sessionId` (ours). */
    @Volatile
    private var session = 0

    fun onInbound(lens: Lens, notify: Boolean, p: NoteDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("note: inbound queue full, frame dropped")
    }

    suspend fun run() {
        for (p in inbound) {
            val request = NoteInbound.request(p) ?: continue
            if (request is NoteRequest.Opened) session = session % MAX_SESSION + 1
            requestFlow.emit(request)
        }
    }

    override suspend fun list(requestId: Int, direction: NoteListDirection, from: String?, notes: List<NoteSummary>, more: Boolean) =
        send { NoteMessages.list(it, session, requestId, direction, from, notes, more) }

    override suspend fun detail(requestId: Int, noteId: String, detail: NoteDetail?) =
        send { NoteMessages.detail(it, requestId, noteId, detail) }

    override suspend fun page(requestId: Int, page: NotePageText) = send { NoteMessages.page(it, requestId, page) }

    override suspend fun draft(replaceFrom: Int, text: String, lines: Int, final: Boolean) =
        send { NoteMessages.draft(it, replaceFrom, text, lines, final) }

    override suspend fun refresh() = send { NoteMessages.control(it, NoteCtrlCmd.NOTE_CTRL_REFRESH) }

    override suspend fun invalidate(noteId: String) = send { NoteMessages.control(it, NoteCtrlCmd.NOTE_CTRL_DETAIL_INVALID, noteId) }

    override suspend fun offline(disconnected: Boolean) = send { NoteMessages.network(it, disconnected) }

    private suspend fun send(build: (Int) -> ByteArray): PortResult {
        val reply = transport.send(G2Request(NoteMessages.SID, timeout = timeout, purpose = FramePurpose.Content, build = build))
        commRspError(reply)?.let { return PortResult.Rejected(it.value, "note: $it") }
        return reply.toPortResult()
    }

    private fun commRspError(reply: G2Reply): eErrorCode? {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? NoteDataPackage ?: return null
        if (body.commandId != NoteCommandId.NOTE_COMM_RESP) return null
        return body.commResp?.errorCode?.takeIf { it != eErrorCode.SUCCESS }
    }

    private companion object {
        const val INBOUND_BUFFER = 64
        const val REQUEST_BUFFER = 64

        /** Ours: one byte, like the magic. */
        const val MAX_SESSION = 255
    }
}
