package net.prototux.dotlens.core.providers.notes

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import net.prototux.dotlens.core.providers.MockHttp
import net.prototux.dotlens.core.providers.ok
import net.prototux.dotlens.core.providers.tasks.caldav.DavConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** VJOURNAL back-end against recorded jtx Board-style resources (a note: VJOURNAL without DTSTART). */
class CalDavJournalTest {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-11-22T10:00:00Z")
    }

    private fun backend(http: MockHttp) =
        CalDavJournal(DavConfig("https://dav.example/me/notes", null, null, 10.seconds), http.client("notes"), { TimeZone.UTC }, clock)

    private val jtxNote = listOf(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:+//IDN bitfire.at//ical4android (at.techbee.jtx)", "BEGIN:VJOURNAL",
        "UID:1234", "DTSTAMP:20261120T080000Z", "LAST-MODIFIED:20261121T090000Z", "SUMMARY:Gate code",
        "DESCRIPTION:Code is 4521\\nRing twice", "CATEGORIES:Home", "END:VJOURNAL", "END:VCALENDAR",
    ).joinToString("\r\n", postfix = "\r\n")

    private val report = """
        <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/me/notes/1234.ics</d:href>
        <d:propstat><d:prop><d:getetag>"j1"</d:getetag><c:calendar-data>$jtxNote</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
        <d:propstat><d:prop><d:displayname/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>
    """.trimIndent()

    @Test
    fun jtxNotesListWithTitleBodyAndTime() = runTest {
        val http = MockHttp { respond(report, HttpStatusCode.MultiStatus) }
        val note = backend(http).list().ok().value.single()
        assertEquals("/me/notes/1234.ics", note.id)
        assertEquals("Gate code", note.title)
        assertEquals("Code is 4521\nRing twice", note.body)
        assertEquals(Instant.parse("2026-11-21T09:00:00Z"), note.modified)
        assertEquals("\"j1\"", note.version)
        assertFalse(note.pinned)
        assertTrue("comp-filter name=\"VJOURNAL\"" in (http.requests.single().body as TextContent).text)
    }

    @Test
    fun pinningRewritesOnlyOurPropertiesAndStopsAtAConflict() = runTest {
        var put: String? = null
        var etag = "\"j1\""
        val http = MockHttp { req ->
            when (req.method) {
                HttpMethod.Get -> respond(jtxNote, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, etag))
                else -> {
                    put = (req.body as TextContent).text
                    respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.ETag, "\"j2\""))
                }
            }
        }
        val b = backend(http)
        val note = Note("/me/notes/1234.ics", "Gate code", "Code is 4521\nRing twice", false, Instant.parse("2026-11-21T09:00:00Z"), "\"j1\"")
        val saved = assertIs<NoteWrite.Saved>(b.update(note, note.title, note.body, pinned = true))
        assertTrue(saved.note.pinned)
        assertTrue("CATEGORIES:Home" in put!! && "${CalDavJournal.PINNED}:TRUE" in put!! && "LAST-MODIFIED:20261122T100000Z" in put!!)

        etag = "\"j9\""
        put = null
        assertIs<NoteWrite.Conflict>(b.update(note, "Gate", "changed", pinned = false))
        assertEquals(null, put)
    }

    @Test
    fun aPinWrittenBeforeTheRenameIsReadAndReplacedOnEdit() = runTest {
        val legacy = jtxNote.replace("CATEGORIES:Home", "CATEGORIES:Home\r\n${CalDavJournal.LEGACY_PINNED}:TRUE")
        var put: String? = null
        val http = MockHttp { req ->
            when (req.method) {
                HttpMethod.Get -> respond(legacy, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"j1\""))
                HttpMethod("REPORT") -> respond(report.replace("CATEGORIES:Home", "CATEGORIES:Home\r\n${CalDavJournal.LEGACY_PINNED}:TRUE"), HttpStatusCode.MultiStatus)
                else -> {
                    put = (req.body as TextContent).text
                    respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.ETag, "\"j2\""))
                }
            }
        }
        val b = backend(http)
        val note = b.list().ok().value.single()
        assertTrue(note.pinned)
        assertIs<NoteWrite.Saved>(b.update(note, note.title, note.body, pinned = true))
        assertTrue("${CalDavJournal.PINNED}:TRUE" in put!!, put)
        assertFalse(CalDavJournal.LEGACY_PINNED in put!!, put)
    }

    @Test
    fun aNewNoteIsAJournalWithoutStartDate() = runTest {
        val http = MockHttp { respond("", HttpStatusCode.Created, headersOf(HttpHeaders.ETag, "\"n\"")) }
        val saved = assertIs<NoteWrite.Saved>(backend(http).create("Voice note", "remember the milk"))
        val body = (http.requests.single().body as TextContent).text
        assertTrue("BEGIN:VJOURNAL" in body && "DESCRIPTION:remember the milk" in body)
        assertFalse("DTSTART" in body)
        assertEquals("Voice note", saved.note.title)
    }
}
