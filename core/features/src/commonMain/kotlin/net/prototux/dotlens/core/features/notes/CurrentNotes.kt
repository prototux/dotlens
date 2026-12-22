package net.prototux.dotlens.core.features.notes

import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.notes.Note
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.notes.NotesBackend
import kotlin.concurrent.Volatile

/**
 * The back-end as it is at each call. A session lasts as long as the connection, and when the user changes the CalDAV
 * login meanwhile the client it started with is closed. While [current] gives none, the last one answers (and says why
 * it cannot).
 */
internal class CurrentNotes(first: NotesBackend, private val current: suspend () -> NotesBackend?) : NotesBackend {
    @Volatile
    private var last = first

    override val name: String get() = last.name
    override val onThisDevice: Boolean get() = last.onThisDevice

    override suspend fun list(): ProviderResult<List<Note>> = now().list()
    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite = now().create(title, body, pinned)
    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = now().update(base, title, body, pinned)
    override suspend fun delete(base: Note): NoteWrite = now().delete(base)

    private suspend fun now(): NotesBackend = (current() ?: last).also { last = it }
}
