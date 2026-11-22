package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.notes.Note
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import kotlin.coroutines.cancellation.CancellationException

/** How [fileNote] ended. */
internal sealed interface Filed {
    /** On the user's back-end. */
    data class Synced(val note: Note) : Filed

    /** The user's back-end refused it ([reason]); it is in this device's notes table, not synced. */
    data class KeptLocally(val note: Note, val reason: String) : Filed

    /** Neither back-end took it. */
    data class Lost(val reason: String) : Filed
}

/**
 * Files a new note on [primary] and, when that back-end refuses it (CalDAV offline, a revoked folder grant, none
 * set up), in [local], this device's notes table, so dictated or transcribed text is never dropped. An exception
 * from either, or from building [primary], counts as a refusal.
 */
internal suspend fun fileNote(primary: suspend () -> NotesBackend?, local: NotesBackend?, title: String, body: String): Filed {
    val reason = when (val w = attempt { primary()?.create(title, body) }) {
        is NoteWrite.Saved -> return Filed.Synced(w.note)
        is NoteWrite.Conflict -> "a note of that name appeared meanwhile"
        is NoteWrite.Failed -> w.error.message
        null -> "no notes back-end is set up"
    }
    val kept = local?.let { attempt { it.create(title, body) } }
    return if (kept is NoteWrite.Saved) Filed.KeptLocally(kept.note, reason) else Filed.Lost(reason)
}

/** [op], an exception becoming a [NoteWrite.Failed]. */
private suspend fun attempt(op: suspend () -> NoteWrite?): NoteWrite? = try {
    op()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    NoteWrite.Failed(ProviderError.Source(e.message ?: e::class.simpleName ?: "error"))
}
