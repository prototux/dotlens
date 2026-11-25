package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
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
 * set up), on this device so dictated or transcribed text is never dropped: in [unsynced] (D40: listed as not
 * synced and sent again later) or, without one, in [local], this device's notes table. An exception from either,
 * or from building [primary], counts as a refusal.
 */
internal suspend fun fileNote(
    primary: suspend () -> NotesBackend?,
    local: NotesBackend?,
    title: String,
    body: String,
    unsynced: UnsyncedNotes? = null,
): Filed {
    var meantFor = "no notes back-end"
    val w = attemptWrite { primary()?.also { meantFor = it.name }?.create(title, body) ?: NoteWrite.Failed(ProviderError.Source(UnsyncedNotes.NO_BACKEND)) }
    val reason = when (w) {
        is NoteWrite.Saved -> return Filed.Synced(w.note)
        is NoteWrite.Conflict -> "a note of that name appeared meanwhile"
        is NoteWrite.Failed -> w.error.message
    }
    val kept = when {
        unsynced != null -> attemptWrite { NoteWrite.Saved(unsynced.keep(title, body, meantFor, reason)) }
        local != null -> attemptWrite { local.create(title, body) }
        else -> null
    }
    return if (kept is NoteWrite.Saved) Filed.KeptLocally(kept.note, reason) else Filed.Lost(reason)
}

/** [op], an exception becoming a [NoteWrite.Failed]. */
internal suspend fun attemptWrite(op: suspend () -> NoteWrite): NoteWrite = try {
    op()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    NoteWrite.Failed(failure(e))
}

/** [op], an exception becoming a [ProviderResult.Failed]. */
internal suspend fun <T> attemptList(op: suspend () -> ProviderResult<T>): ProviderResult<T> = try {
    op()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    ProviderResult.Failed(failure(e))
}

private fun failure(e: Exception) = ProviderError.Source(e.message ?: e::class.simpleName ?: "error")
