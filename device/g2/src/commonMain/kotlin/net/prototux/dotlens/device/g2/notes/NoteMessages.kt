package net.prototux.nothingeven.device.g2.notes

import g2.note.NoteBatchDir
import g2.note.NoteBatchStatus
import g2.note.NoteCommandId
import g2.note.NoteControl
import g2.note.NoteCtrlCmd
import g2.note.NoteDataPackage
import g2.note.NoteDetailMeta
import g2.note.NoteDetailPage
import g2.note.NoteDraftAsrResult
import g2.note.NoteItem
import g2.note.NoteListItem
import g2.note.NoteNetworkStatus
import g2.note.NoteUpdateType
import g2.common.eErrorCode
import net.prototux.nothingeven.core.device.notes.NoteDetail
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NotePageText
import net.prototux.nothingeven.core.device.notes.NoteSummary
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

/**
 * Phone -> glasses notes messages (SID 18, `note.proto` from the 2.4.1 app; never seen on the wire). Commands
 * 1-6 go to the glasses, 161-168 come from them; the pairing of requests and answers below is read from the
 * schema (`requestId` on both sides) and unverified on hardware.
 */
internal object NoteMessages {
    const val SID = 18

    /** Ours: the firmware's title and summary limits are unknown. Cut on a codepoint boundary, no NUL. */
    const val MAX_TITLE_BYTES = 128
    const val MAX_SUMMARY_BYTES = 200

    /** Ours: unknown firmware limit for one page's text. */
    const val MAX_PAGE_BYTES = 1_000

    /** [session] is the notes-app session the list belongs to (ours: counted per opening). */
    fun list(
        msgId: Int,
        session: Int,
        requestId: Int,
        direction: NoteListDirection,
        from: String?,
        notes: List<NoteSummary>,
        more: Boolean,
    ): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_LIST_ITEM,
        magicRandom = msgId,
        listItem = NoteListItem(
            sessionId = session,
            // A first batch replaces the list; a page up or down adds to it. Inferred from the enum names.
            updateType = if (direction == NoteListDirection.First) NoteUpdateType.NOTE_UPDATE_FULL else NoteUpdateType.NOTE_UPDATE_MODIFY,
            dir = dir(direction),
            batchStatus = if (more) NoteBatchStatus.NOTE_BATCH_OK else NoteBatchStatus.NOTE_BATCH_NO_MORE,
            items = notes.map {
                NoteItem(
                    noteId = it.id.encodeUtf8(), displayTime = it.time, isPinned = it.pinned,
                    title = cut(it.title, MAX_TITLE_BYTES), summary = cut(it.summary, MAX_SUMMARY_BYTES),
                )
            },
            fromNoteId = from.orEmpty().encodeUtf8(),
            requestId = requestId,
        ),
    ).encode()

    /** A missing note is answered with errorCode NULL (ours; the firmware's expectation is unknown). */
    fun detail(msgId: Int, requestId: Int, noteId: String, d: NoteDetail?): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_DETAIL_META,
        magicRandom = msgId,
        detailMeta = if (d == null) {
            NoteDetailMeta(noteId = noteId.encodeUtf8(), errorCode = eErrorCode.NULL, requestId = requestId)
        } else {
            NoteDetailMeta(
                noteId = d.id.encodeUtf8(), title = cut(d.title, MAX_TITLE_BYTES), displayTime = d.time, isPinned = d.pinned,
                totalPages = d.pages, totalLines = d.lines, requestId = requestId,
            )
        },
    ).encode()

    fun page(msgId: Int, requestId: Int, p: NotePageText): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_DETAIL_PAGE,
        magicRandom = msgId,
        detailPage = NoteDetailPage(
            noteId = p.noteId.encodeUtf8(), pageId = p.page, pageLineCount = p.lines, pageText = cut(p.text, MAX_PAGE_BYTES),
            startLine = p.startLine, requestId = requestId,
        ),
    ).encode()

    fun draft(msgId: Int, replaceFrom: Int, text: String, lines: Int, final: Boolean): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_DRAFT_ASR_RESULT,
        magicRandom = msgId,
        draftAsrResult = NoteDraftAsrResult(replaceFrom = replaceFrom, text = text.encodeUtf8(), lineCount = lines, isFinal = final),
    ).encode()

    fun control(msgId: Int, cmd: NoteCtrlCmd, noteId: String? = null): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_CONTROL,
        magicRandom = msgId,
        ctrl = NoteControl(cmd = cmd, noteId = noteId.orEmpty().encodeUtf8()),
    ).encode()

    fun network(msgId: Int, disconnected: Boolean): ByteArray = NoteDataPackage(
        commandId = NoteCommandId.NOTE_NETWORK_STATUS,
        magicRandom = msgId,
        networkStatus = NoteNetworkStatus(disconnected = disconnected),
    ).encode()

    private fun dir(d: NoteListDirection): NoteBatchDir = when (d) {
        NoteListDirection.First -> NoteBatchDir.NOTE_DIR_INIT
        NoteListDirection.Up -> NoteBatchDir.NOTE_DIR_UP
        NoteListDirection.Down -> NoteBatchDir.NOTE_DIR_DOWN
    }

    /** UTF-8 cut at [max] bytes without splitting a codepoint. */
    fun cut(text: String, max: Int): ByteString {
        val utf8 = text.encodeToByteArray()
        if (utf8.size <= max) return utf8.toByteString()
        var end = max
        while (end > 0 && (utf8[end].toInt() and 0xC0) == 0x80) end--
        return utf8.copyOf(end).toByteString()
    }
}
