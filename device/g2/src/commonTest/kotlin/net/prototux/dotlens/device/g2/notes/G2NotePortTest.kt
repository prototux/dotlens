package net.prototux.nothingeven.device.g2.notes

import g2.common.eErrorCode
import g2.note.NoteBatchDir
import g2.note.NoteBatchStatus
import g2.note.NoteCommandId
import g2.note.NoteCtrlCmd
import g2.note.NoteDataPackage
import g2.note.NoteDetailPageRequest
import g2.note.NoteDraftVoiceAction
import g2.note.NoteDraftVoiceControl
import g2.note.NoteEntry
import g2.note.NoteListRequest
import g2.note.NoteStatusNotify
import g2.note.NoteUpdateType
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.device.notes.NoteSummary
import net.prototux.nothingeven.core.device.notes.VoiceAction
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class G2NotePortTest {
    @Test
    fun glassesRequestsBecomeNoteRequests() = runTest {
        val p = G2NotePort(FakeTransport(), 1.seconds)
        backgroundScope.launch { p.run() }
        val got = async { p.requests.take(4).toList() }
        runCurrent()
        p.onInbound(Lens.Right, true, NoteDataPackage(NoteCommandId.NOTE_STATUS_NOTIFY, statusNotify = NoteStatusNotify(NoteCtrlCmd.NOTE_CTRL_START, NoteEntry.NOTE_ENTRY_BACKGROUND)))
        p.onInbound(Lens.Right, true, NoteDataPackage(NoteCommandId.NOTE_LIST_REQUEST, listReq = NoteListRequest(NoteBatchDir.NOTE_DIR_DOWN, "ab12".encodeUtf8(), 7)))
        p.onInbound(Lens.Left, true, NoteDataPackage(NoteCommandId.NOTE_LIST_REQUEST, listReq = NoteListRequest(requestId = 99)))
        p.onInbound(Lens.Right, true, NoteDataPackage(NoteCommandId.NOTE_DETAIL_PAGE_REQUEST, pageReq = NoteDetailPageRequest("ab12".encodeUtf8(), 2, 8)))
        p.onInbound(Lens.Right, true, NoteDataPackage(NoteCommandId.NOTE_DRAFT_VOICE_CONTROL, draftVoiceControl = NoteDraftVoiceControl(NoteDraftVoiceAction.NOTE_DRAFT_VOICE_START)))
        runCurrent()
        assertEquals(
            listOf(
                NoteRequest.Opened(background = true),
                NoteRequest.ListPage(7, NoteListDirection.Down, "ab12"),
                NoteRequest.Page(8, "ab12", 2),
                NoteRequest.Voice(VoiceAction.Start),
            ),
            got.await(),
        )
    }

    @Test
    fun aListAnswerCarriesTheRequestIdDirectionAndBatchStatus() = runTest {
        val t = FakeTransport()
        val p = G2NotePort(t, 1.seconds)
        val notes = listOf(NoteSummary("ab12", "Groceries", "milk", "14:05", pinned = true))
        assertEquals(PortResult.Ok, p.list(7, NoteListDirection.First, null, notes, more = false))
        val item = NoteDataPackage.ADAPTER.decode(t.sent.single().payload).listItem!!
        assertEquals(7, item.requestId)
        assertEquals(NoteUpdateType.NOTE_UPDATE_FULL, item.updateType)
        assertEquals(NoteBatchStatus.NOTE_BATCH_NO_MORE, item.batchStatus)
        assertEquals("ab12", item.items.single().noteId.utf8())
        assertEquals(true, item.items.single().isPinned)
        assertEquals(18, t.sent.single().request.sid)
    }

    @Test
    fun aCommRespWithAnErrorIsARefusal() = runTest {
        val t = FakeTransport { s ->
            FakeTransport.reply(
                18,
                PbWriter().varint(1, NoteCommandId.NOTE_COMM_RESP.value).varint(2, s.msgId)
                    .message(12, PbWriter().varint(1, NoteCommandId.NOTE_DRAFT_ASR_RESULT.value).varint(2, eErrorCode.FAIL.value)).encode(),
            )
        }
        val r = G2NotePort(t, 1.seconds).draft(0, "hello", 1, final = false)
        assertEquals(eErrorCode.FAIL.value, assertIs<PortResult.Rejected>(r).code)
    }
}
