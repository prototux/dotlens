package net.prototux.dotlens.core.providers.notes

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.datetime.TimeZone
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.net.HttpFactory
import net.prototux.dotlens.core.providers.ConnectionTest
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.map
import net.prototux.dotlens.core.providers.tasks.caldav.DavClient
import net.prototux.dotlens.core.providers.tasks.caldav.DavConfig
import net.prototux.dotlens.core.providers.tasks.caldav.DavEdit
import net.prototux.dotlens.core.providers.tasks.caldav.DavObjects
import net.prototux.dotlens.core.providers.tasks.caldav.DavResource
import net.prototux.dotlens.core.providers.tasks.caldav.ICalText
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Notes as VJOURNALs in one CalDAV collection (D29, RFC 5545 §3.6.3): SUMMARY is the title, DESCRIPTION the
 * body. jtx Board shows a VJOURNAL without DTSTART as a note, so new notes get none; journals with a DTSTART are
 * listed too. The pin is [PINNED] (an X- property: no standard property means "pinned"; whether jtx Board keeps
 * unknown X- properties when it edits a note is unverified); [LEGACY_PINNED], written before the rename (D59), is
 * read too and replaced on the next edit. [Note.id] is the href, [Note.version] the ETag.
 */
class CalDavJournal internal constructor(
    cfg: DavConfig,
    private val http: HttpClient,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    clock: Clock = Clock.System,
) : NotesBackend, ConnectionTest, AutoCloseable {
    private val dav = DavClient(cfg, http)
    private val objects = DavObjects(dav, VJOURNAL, clock, ::note)

    override val name: String = "CalDAV ${dav.host}"

    override fun close() = http.close()

    override suspend fun testConnection(): ProviderResult<String> = dav.check(VJOURNAL).map { "${dav.host}: journal '$it'" }

    override suspend fun list(): ProviderResult<List<Note>> = dav.report(VJOURNAL).map { found -> found.mapNotNull(::note) }

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite {
        val props = listOf("SUMMARY:${ICalText.escape(title)}", "DESCRIPTION:${ICalText.escape(body)}") +
            listOfNotNull(if (pinned) "$PINNED:TRUE" else null)
        return objects.create(props).toNoteWrite()
    }

    override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite =
        objects.edit(base.id, base.version) { ics ->
            ics.setText("SUMMARY", title)
            ics.setText("DESCRIPTION", body)
            ics.remove(LEGACY_PINNED)
            if (pinned) ics.set(PINNED, "TRUE") else ics.remove(PINNED)
        }.toNoteWrite()

    override suspend fun delete(base: Note): NoteWrite = objects.delete(base.id, base.version, base).toNoteWrite()

    private fun note(r: DavResource): Note? {
        val ics = ICalText.parse(r.data, VJOURNAL)
        if (!ics.valid || ics.raw("STATUS")?.uppercase() == "CANCELLED") return null
        val modified = ics.instant("LAST-MODIFIED", zone()) ?: ics.instant("DTSTAMP", zone()) ?: Instant.fromEpochSeconds(0)
        return Note(
            id = r.href,
            title = ics.text("SUMMARY").orEmpty(),
            body = ics.text("DESCRIPTION").orEmpty(),
            pinned = (ics.raw(PINNED) ?: ics.raw(LEGACY_PINNED))?.equals("TRUE", ignoreCase = true) == true,
            modified = modified,
            version = r.etag,
        )
    }

    private fun DavEdit<Note>.toNoteWrite(): NoteWrite = when (this) {
        is DavEdit.Saved -> NoteWrite.Saved(record)
        is DavEdit.Conflict -> NoteWrite.Conflict(current)
        is DavEdit.Failed -> NoteWrite.Failed(error)
    }

    companion object {
        const val VJOURNAL = "VJOURNAL"
        const val PINNED = "X-DOTLENS-PINNED"

        /** The pin property before the rename to DotLens (D59): still read, removed on the next edit. */
        const val LEGACY_PINNED = "X-NOTHINGEVEN-PINNED"

        /** Clients are opened for the notes feature, so the net policy attributes them to it. */
        val FEATURE = FeatureId("notes")

        fun create(cfg: DavConfig, http: HttpFactory, zone: () -> TimeZone = { TimeZone.currentSystemDefault() }): CalDavJournal =
            CalDavJournal(cfg, http.client(FEATURE) { install(HttpTimeout) }, zone)
    }
}
