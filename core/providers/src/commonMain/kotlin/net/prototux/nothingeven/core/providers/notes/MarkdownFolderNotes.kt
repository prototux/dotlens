package net.prototux.nothingeven.core.providers.notes

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/**
 * Notes as Markdown files in a [NoteFolder] (D29), shared with Markor, Obsidian or a sync tool. [Note.id] is the
 * file name, [Note.version] the file's mtime and size: before a write the file is looked at again, and one that
 * changed or went away since it was read is a [NoteWrite.Conflict] (no merge). The check and the write are not
 * atomic (folders have no compare-and-swap); a write landing in between is overwritten.
 */
class MarkdownFolderNotes(private val folder: NoteFolder) : NotesBackend {
    override val name: String = "folder ${folder.name}"

    override suspend fun list(): ProviderResult<List<Note>> = io("list") {
        val notes = folder.files().filter { it.name.endsWith(MarkdownNote.EXTENSION) }.mapNotNull { f ->
            folder.read(f.name)?.let { note(f, MarkdownNote.parse(f.name, it)) }
        }
        ProviderResult.Ok(notes)
    }

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite = write("create") {
        val existing = folder.files().map { it.name }.toSet()
        val stem = MarkdownNote.stem(title)
        val fileName = generateSequence(1) { it + 1 }.map { n -> if (n == 1) "$stem.md" else "$stem-$n.md" }.first { it !in existing }
        val md = MarkdownNote(title, body, pinned)
        NoteWrite.Saved(note(folder.write(fileName, md.render()), md))
    }

    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = write("update") {
        val now = folder.stat(base.id) ?: return@write NoteWrite.Conflict(null)
        val text = folder.read(base.id) ?: return@write NoteWrite.Conflict(null)
        val current = MarkdownNote.parse(base.id, text)
        if (now.version != base.version) return@write NoteWrite.Conflict(note(now, current))
        val md = current.copy(title = title, body = body, pinned = pinned)
        NoteWrite.Saved(note(folder.write(base.id, md.render()), md))
    }

    override suspend fun delete(base: Note): NoteWrite = write("delete") {
        val now = folder.stat(base.id) ?: return@write NoteWrite.Saved(base)
        if (now.version != base.version) {
            return@write NoteWrite.Conflict(folder.read(base.id)?.let { note(now, MarkdownNote.parse(base.id, it)) })
        }
        folder.delete(base.id)
        NoteWrite.Saved(base)
    }

    private fun note(f: FolderFile, md: MarkdownNote) =
        Note(f.name, md.title, md.body, md.pinned, Instant.fromEpochMilliseconds(f.modifiedMs), f.version)

    private suspend fun <T> io(what: String, block: suspend () -> ProviderResult<T>): ProviderResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProviderResult.Failed(failure(what, e))
    }

    private suspend fun write(what: String, block: suspend () -> NoteWrite): NoteWrite = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        NoteWrite.Failed(failure(what, e))
    }

    /** The exception class only: messages may carry the user's paths. */
    private fun failure(what: String, e: Exception) = ProviderError.Source("$name: $what failed (${e::class.simpleName})")
}
