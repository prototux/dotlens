package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.providers.notes.NoteWrite

/**
 * Where other features file text as a note (Transcribe sessions, Conversate summaries): the user's notes
 * back-end, listed on the glasses' notes app from then on. Works without glasses.
 */
fun interface NoteSink {
    suspend fun save(title: String, body: String): NoteWrite
}
