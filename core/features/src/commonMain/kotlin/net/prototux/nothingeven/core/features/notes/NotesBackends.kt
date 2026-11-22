package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.data.config.NotesConfig
import net.prototux.nothingeven.core.data.notes.NotePinRepository
import net.prototux.nothingeven.core.data.notes.NoteRepository
import net.prototux.nothingeven.core.features.CachedClient
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.caldav.CalDavAccount
import net.prototux.nothingeven.core.providers.notes.CalDavJournal
import net.prototux.nothingeven.core.providers.notes.DbNotePins
import net.prototux.nothingeven.core.providers.notes.LocalNotes
import net.prototux.nothingeven.core.providers.notes.MarkdownFolderNotes
import net.prototux.nothingeven.core.providers.notes.MemoryNotePins
import net.prototux.nothingeven.core.providers.notes.NoteFolder
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig

/**
 * Builds the back-end `[notes]` names, for [NotesDeps.backend]. [folder] opens `[notes] folder` on this platform
 * (a directory on the desktop, the persisted SAF tree on Android; null when it cannot be opened). The journal
 * signs in with the CalDAV account `[notes] caldav_account` names ([account]: the app graph builds it from
 * Providers, null when it is not set up; D44). The CalDAV client is kept until the login changes (safe across
 * coroutines); [close] closes it.
 */
class NotesBackends(
    private val http: HttpFactory,
    private val account: suspend (id: String) -> CalDavAccount?,
    private val local: NoteRepository?,
    private val folder: (String) -> NoteFolder?,
    /** App-side pins of Markdown files (`db.notePins`); null keeps them in memory only (tests, no database). */
    private val pins: NotePinRepository? = null,
) : AutoCloseable {
    private val caldav = CachedClient<DavConfig, CalDavJournal>()
    private val memoryPins = MemoryNotePins()

    private val problemState = MutableStateFlow<String?>(null)

    /** Why the configured back-end could not be built the last time (for the Notes screen); null when it was. */
    val problem: StateFlow<String?> = problemState.asStateFlow()

    suspend fun build(c: NotesConfig): NotesBackend? = when (c.backend) {
        "local" -> local?.let { LocalNotes(it) }
        "markdown_folder" -> c.folder.takeIf { it.isNotBlank() }?.let { value ->
            openFolder(value)?.let { MarkdownFolderNotes(it, pins?.let { p -> DbNotePins(p, value) } ?: memoryPins) }
        }
        "caldav_journal" -> journal(c)
        else -> null
    }.also { if (it != null) problemState.value = null }

    private suspend fun journal(c: NotesConfig): NotesBackend? {
        val id = c.caldavAccount.ifBlank { CalDavAccount.DEFAULT_ID }
        val login = account(id)?.at(c.caldavUrl)
        if (login == null || login.url.isBlank()) {
            problemState.value = "The notes' CalDAV account '$id' is not set up; add it in Providers"
            return null
        }
        return caldav.get(login) { CalDavJournal.create(it, http) }
    }

    /** A value this platform cannot open (another platform's path, a revoked grant) is a problem, not a crash. */
    private fun openFolder(value: String): NoteFolder? {
        val opened = try {
            folder(value)
        } catch (e: Exception) {
            null
        }
        if (opened == null) problemState.value = "The notes folder cannot be opened here; pick it again"
        return opened
    }

    override fun close() = caldav.close()
}
