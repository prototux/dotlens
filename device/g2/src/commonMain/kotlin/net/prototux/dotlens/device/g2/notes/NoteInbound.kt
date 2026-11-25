package net.prototux.nothingeven.device.g2.notes

import g2.note.NoteBatchDir
import g2.note.NoteCommandId
import g2.note.NoteCtrlCmd
import g2.note.NoteDataPackage
import g2.note.NoteDraftControlAction
import g2.note.NoteDraftVoiceAction
import g2.note.NoteEntry
import net.prototux.nothingeven.core.device.notes.DraftAction
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.device.notes.VoiceAction

/** Glasses -> phone notes messages (commands 161-168) as [NoteRequest]s; null for what needs no answer. */
internal object NoteInbound {
    fun request(p: NoteDataPackage): NoteRequest? = when (p.commandId) {
        NoteCommandId.NOTE_STATUS_NOTIFY -> when (p.statusNotify?.cmd) {
            NoteCtrlCmd.NOTE_CTRL_START -> NoteRequest.Opened(background = p.statusNotify?.entry == NoteEntry.NOTE_ENTRY_BACKGROUND)
            NoteCtrlCmd.NOTE_CTRL_CLOSE -> NoteRequest.Closed
            else -> null
        }
        NoteCommandId.NOTE_LIST_REQUEST -> p.listReq?.let {
            NoteRequest.ListPage(it.requestId, direction(it.dir), it.fromNoteId.utf8().ifEmpty { null })
        }
        NoteCommandId.NOTE_DETAIL_REQUEST -> p.detailReq?.let { NoteRequest.Detail(it.requestId, it.noteId.utf8()) }
        NoteCommandId.NOTE_DETAIL_PAGE_REQUEST -> p.pageReq?.let { NoteRequest.Page(it.requestId, it.noteId.utf8(), it.pageId) }
        NoteCommandId.NOTE_DRAFT_CONTROL -> draft(p.draftControl?.action)?.let { NoteRequest.Draft(it) }
        NoteCommandId.NOTE_DRAFT_VOICE_CONTROL -> voice(p.draftVoiceControl?.action)?.let { NoteRequest.Voice(it) }
        // PAGE_LOAD_DONE is informational; COMM_RESP answers our pushes and is matched by the host.
        else -> null
    }

    private fun direction(d: NoteBatchDir): NoteListDirection = when (d) {
        NoteBatchDir.NOTE_DIR_UP -> NoteListDirection.Up
        NoteBatchDir.NOTE_DIR_DOWN -> NoteListDirection.Down
        NoteBatchDir.NOTE_DIR_INIT -> NoteListDirection.First
    }

    private fun draft(a: NoteDraftControlAction?): DraftAction? = when (a) {
        NoteDraftControlAction.NOTE_DRAFT_CONTROL_CREATE -> DraftAction.Create
        NoteDraftControlAction.NOTE_DRAFT_CONTROL_UNDO -> DraftAction.Undo
        NoteDraftControlAction.NOTE_DRAFT_CONTROL_SAVE -> DraftAction.Save
        NoteDraftControlAction.NOTE_DRAFT_CONTROL_DISCARD -> DraftAction.Discard
        else -> null
    }

    private fun voice(a: NoteDraftVoiceAction?): VoiceAction? = when (a) {
        NoteDraftVoiceAction.NOTE_DRAFT_VOICE_START -> VoiceAction.Start
        NoteDraftVoiceAction.NOTE_DRAFT_VOICE_STOP_MANUAL -> VoiceAction.StopManual
        NoteDraftVoiceAction.NOTE_DRAFT_VOICE_STOP_TIMEOUT -> VoiceAction.StopTimeout
        else -> null
    }
}
