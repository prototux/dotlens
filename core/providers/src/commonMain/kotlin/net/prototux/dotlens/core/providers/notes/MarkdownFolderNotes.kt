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
 *
 * An edit changes only what the user changed in the file ([MarkdownNote.edit]). A pin is written into the file
 * only when it already has a `pinned:` front-matter key; otherwise it is kept in [pins] and the file is not
 * touched. Each operation runs as one [NoteFolder.batch].
 */
class MarkdownFolderNotes(private val folder: NoteFolder, private val pins: NotePins = MemoryNotePins()) : NotesBackend {
    override val name: String = "folder ${folder.name}"

    override suspend fun list(): ProviderResult<List<Note>> = io("list") {
        val pinned = pins.pinned()
        val notes = folder.batch { f ->
            f.files().filter { it.name.endsWith(MarkdownNote.EXTENSION) }.mapNotNull { file ->
                f.read(file.name)?.let { note(file, MarkdownNote.parse(file.name, it), pinned) }
            }
        }
        ProviderResult.Ok(notes)
    }

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite = write("create") {
        val text = MarkdownNote.render(title, body)
        val file = folder.batch { f ->
            val existing = f.files().map { it.name }.toSet()
            val stem = MarkdownNote.stem(title)
            val fileName = generateSequence(1) { it + 1 }.map { n -> if (n == 1) "$stem.md" else "$stem-$n.md" }.first { it !in existing }
            f.write(fileName, text)
        }
        pins.set(file.name, pinned)
        NoteWrite.Saved(note(file, MarkdownNote.parse(file.name, text), if (pinned) setOf(file.name) else emptySet()))
    }

    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = write("update") {
        val appPins = pins.pinned()
        var pinInApp = false
        val outcome = folder.batch<NoteWrite> { f ->
            val now = f.stat(base.id) ?: return@batch NoteWrite.Conflict(null)
            val text = f.read(base.id) ?: return@batch NoteWrite.Conflict(null)
            val current = MarkdownNote.parse(base.id, text)
            if (now.version != base.version) return@batch NoteWrite.Conflict(note(now, current, appPins))
            // The file keeps the pin when it has a `pinned:` key; else the app does.
            pinInApp = current.pinned == null
            val edited = current.edit(title, body, pinned)
            val file = if (edited == text) now else f.write(base.id, edited)
            val shown = if (pinInApp && pinned) appPins + file.name else appPins - file.name
            NoteWrite.Saved(note(file, MarkdownNote.parse(file.name, edited), shown))
        }
        if (outcome is NoteWrite.Saved) pins.set(outcome.note.id, pinInApp && pinned)
        outcome
    }

    override suspend fun delete(base: Note): NoteWrite = write("delete") {
        val outcome = folder.batch<NoteWrite> { f ->
            val now = f.stat(base.id) ?: return@batch NoteWrite.Saved(base)
            if (now.version != base.version) {
                return@batch NoteWrite.Conflict(f.read(base.id)?.let { note(now, MarkdownNote.parse(base.id, it), pins.pinned()) })
            }
            f.delete(base.id)
            NoteWrite.Saved(base)
        }
        if (outcome is NoteWrite.Saved) pins.set(base.id, false)
        outcome
    }

    private fun note(f: FolderFile, md: MarkdownNote, appPins: Set<String>) =
        Note(f.name, md.title, md.body, md.pinned ?: (f.name in appPins), Instant.fromEpochMilliseconds(f.modifiedMs), f.version)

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
