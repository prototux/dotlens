package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.NotesConfig
import net.prototux.nothingeven.core.data.notes.NoteRepository
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.notes.CalDavJournal
import net.prototux.nothingeven.core.providers.notes.LocalNotes
import net.prototux.nothingeven.core.providers.notes.MarkdownFolderNotes
import net.prototux.nothingeven.core.providers.notes.NoteFolder
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig
import kotlin.time.Duration.Companion.seconds

/**
 * Builds the back-end `[notes]` names, for [NotesDeps.backend]. [folder] opens `[notes] folder` on this platform
 * (a directory on the desktop, the persisted SAF tree on Android; null when it cannot be opened). The CalDAV
 * client is kept until the URL or user changes; [close] closes it.
 */
class NotesBackends(
    private val http: HttpFactory,
    private val secrets: SecretStore,
    private val local: NoteRepository?,
    private val folder: (String) -> NoteFolder?,
) : AutoCloseable {
    private var caldav: Pair<DavConfig, CalDavJournal>? = null

    suspend fun build(c: NotesConfig): NotesBackend? = when (c.backend) {
        "local" -> local?.let { LocalNotes(it) }
        "markdown_folder" -> c.folder.takeIf { it.isNotBlank() }?.let(folder)?.let { MarkdownFolderNotes(it) }
        "caldav_journal" -> c.caldavUrl.takeIf { it.isNotBlank() }?.let { url ->
            val cfg = DavConfig(url, c.caldavUsername.ifBlank { null }, secrets.get(NotesConfig.CALDAV_PASSWORD), TIMEOUT)
            caldav?.takeIf { it.first == cfg }?.second ?: CalDavJournal.create(cfg, http).also { fresh ->
                caldav?.second?.close()
                caldav = cfg to fresh
            }
        }
        else -> null
    }

    override fun close() {
        caldav?.second?.close()
        caldav = null
    }

    private companion object {
        val TIMEOUT = 30.seconds
    }
}
