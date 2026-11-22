package net.prototux.nothingeven.core.device.notes

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult

/** A row of the glasses' note list. [id] is the phone's short wire id, [time] the text the glasses display. */
data class NoteSummary(val id: String, val title: String, val summary: String, val time: String, val pinned: Boolean)

/** What the detail view needs before it asks for pages. */
data class NoteDetail(val id: String, val title: String, val time: String, val pinned: Boolean, val pages: Int, val lines: Int)

/** Page [page] (from 0) of a note: [lines] display lines starting at line [startLine]. */
data class NotePageText(val noteId: String, val page: Int, val startLine: Int, val lines: Int, val text: String)

/** Which batch of the list the glasses want: the first one, the one above [NoteRequest.ListPage.from], or below. */
enum class NoteListDirection { First, Up, Down }

/** The wearer on the voice-draft screen: start a draft, take back the last part, keep it, or drop it. */
enum class DraftAction { Create, Undo, Save, Discard }

/** The draft's dictation: started, stopped by the wearer, or stopped by the device's own timeout. */
enum class VoiceAction { Start, StopManual, StopTimeout }

/** What the glasses' notes app asks of the phone. Answers carry the request's [requestId] back. */
sealed interface NoteRequest {
    /** The notes app opened, in the foreground or as a background shortcut. */
    data class Opened(val background: Boolean) : NoteRequest

    data object Closed : NoteRequest

    data class ListPage(val requestId: Int, val direction: NoteListDirection, val from: String?) : NoteRequest

    data class Detail(val requestId: Int, val noteId: String) : NoteRequest

    data class Page(val requestId: Int, val noteId: String, val page: Int) : NoteRequest

    data class Draft(val action: DraftAction) : NoteRequest

    data class Voice(val action: VoiceAction) : NoteRequest
}

/**
 * The glasses' notes app (G2 2.4.1: list, detail paging, pins, voice draft). The device asks, the phone answers
 * from its notes back-end; [refresh] and [invalidate] tell it that phone-side data changed.
 */
interface NotePort : Port {
    val requests: Flow<NoteRequest>

    /** One batch for [NoteRequest.ListPage]; [more] false when nothing follows in [direction]. */
    suspend fun list(requestId: Int, direction: NoteListDirection, from: String?, notes: List<NoteSummary>, more: Boolean): PortResult

    /** The answer to [NoteRequest.Detail]; null when the note no longer exists. */
    suspend fun detail(requestId: Int, noteId: String, detail: NoteDetail?): PortResult

    suspend fun page(requestId: Int, page: NotePageText): PortResult

    /** The draft's text so far: keep the first [replaceFrom] characters shown and append [text]. */
    suspend fun draft(replaceFrom: Int, text: String, lines: Int, final: Boolean): PortResult

    /** The list changed on the phone; the device re-asks for what it shows. */
    suspend fun refresh(): PortResult

    /** Note [noteId] changed or went away; the device drops its cached detail. */
    suspend fun invalidate(noteId: String): PortResult

    /** Whether the phone's speech service is unreachable (the draft cannot be transcribed). */
    suspend fun offline(disconnected: Boolean): PortResult

    companion object Key : PortKey<NotePort>("note")
}
