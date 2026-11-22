package net.prototux.nothingeven.core.providers.tasks

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** VTODO back-end against a MockEngine replaying Radicale/Nextcloud-shaped answers (RFC 4791 examples). */
class CalDavTasksTest {
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-11-22T10:00:00Z")
    }
    private val cfg = DavConfig("https://dav.example/me/tasks/", "me", "pw", 10.seconds)

    private fun backend(http: MockHttp) = CalDavTasks(cfg, http.client(CalDavTasks.FEATURE.value), { TimeZone.UTC }, clock)

    private fun vtodo(uid: String, summary: String, extra: String = "") =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VTODO\r\nUID:$uid\r\nSUMMARY:$summary\r\n${extra}END:VTODO\r\nEND:VCALENDAR\r\n"

    private val report = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:multistatus xmlns:d="DAV:" xmlns:cal="urn:ietf:params:xml:ns:caldav">
          <d:response><d:href>/me/tasks/a.ics</d:href>
            <d:propstat><d:prop><d:getetag>"e-a"</d:getetag><cal:calendar-data>${vtodo("a", "Milk")}</cal:calendar-data></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
          <d:response><d:href>/me/tasks/b.ics</d:href>
            <d:propstat><d:prop><d:getetag>"e-b"</d:getetag><cal:calendar-data>${vtodo("b", "Call Bob", "STATUS:COMPLETED\r\nCOMPLETED:20261121T100000Z\r\n")}</cal:calendar-data></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
          <d:response><d:href>/me/tasks/c.ics</d:href>
            <d:propstat><d:prop><d:getetag>"e-c"</d:getetag><cal:calendar-data>${vtodo("c", "Gone", "STATUS:CANCELLED\r\n")}</cal:calendar-data></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
          <d:response><d:href>/me/tasks/d.ics</d:href>
            <d:propstat><d:prop><d:getetag>"e-d"</d:getetag><cal:calendar-data>${vtodo("d", "Water plants", "RRULE:FREQ=WEEKLY\r\nDUE:20261125T080000Z\r\n")}</cal:calendar-data></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
        </d:multistatus>
    """.trimIndent()

    @Test
    fun theReportListsOpenDoneAndRecurringTasksAndLeavesCancelledOnesOut() = runTest {
        val http = MockHttp { respond(report, HttpStatusCode.MultiStatus) }
        val tasks = backend(http).list().ok().value
        assertEquals(listOf("Milk", "Call Bob", "Water plants"), tasks.map { it.title })
        assertEquals(listOf(false, true, false), tasks.map { it.done })
        assertEquals(listOf("\"e-a\"", "\"e-b\"", "\"e-d\""), tasks.map { it.version })
        assertTrue(tasks[2].readOnly)
        assertEquals(Instant.parse("2026-11-25T08:00:00Z"), tasks[2].due)
        val req = http.requests.single()
        assertEquals("REPORT", req.method.value)
        assertEquals("1", req.headers["Depth"])
        assertTrue("comp-filter name=\"VTODO\"" in (req.body as TextContent).text)
        assertEquals(listOf("quick_list"), http.callers)
    }

    @Test
    fun aTickReReadsTheTaskAndWritesItBackWithIfMatch() = runTest {
        var put: String? = null
        val http = MockHttp { req ->
            when (req.method) {
                HttpMethod.Get -> respond(vtodo("a", "Milk", "BEGIN:VALARM\r\nACTION:DISPLAY\r\nEND:VALARM\r\n"), HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"e-a\""))
                HttpMethod.Put -> {
                    assertEquals("\"e-a\"", req.headers[HttpHeaders.IfMatch])
                    put = (req.body as TextContent).text
                    respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.ETag, "\"e-a2\""))
                }
                else -> error("unexpected ${req.method}")
            }
        }
        val w = backend(http).setDone(TaskRecord("/me/tasks/a.ics", "Milk", false, version = "\"e-a\""), true)
        val saved = assertIs<TaskWrite.Saved>(w)
        assertTrue(saved.task.done)
        assertEquals("\"e-a2\"", saved.task.version)
        val body = put!!
        assertTrue("STATUS:COMPLETED" in body && "COMPLETED:20261122T100000Z" in body && "PERCENT-COMPLETE:100" in body)
        assertTrue("BEGIN:VALARM" in body, "the alarm goes back untouched")
        assertEquals("https://dav.example/me/tasks/a.ics", http.requests.last().url.toString())
    }

    @Test
    fun aTaskChangedOnTheServerIsAConflictAndNothingIsWritten() = runTest {
        val http = MockHttp { respond(vtodo("a", "Milk and honey"), HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"e-new\"")) }
        val w = backend(http).setDone(TaskRecord("/me/tasks/a.ics", "Milk", false, version = "\"e-a\""), true)
        val conflict = assertIs<TaskWrite.Conflict>(w)
        assertEquals("Milk and honey", conflict.current?.title)
        assertTrue(http.requests.none { it.method == HttpMethod.Put })
    }

    @Test
    fun a412OnTheWriteIsAConflictWithTheServersCopy() = runTest {
        var gets = 0
        val http = MockHttp { req ->
            if (req.method == HttpMethod.Get) {
                gets++
                val (summary, etag) = if (gets == 1) "Milk" to "\"e-a\"" else "Oat milk" to "\"e-b\""
                respond(vtodo("a", summary), HttpStatusCode.OK, headersOf(HttpHeaders.ETag, etag))
            } else {
                respond("", HttpStatusCode.PreconditionFailed)
            }
        }
        val w = backend(http).rename(TaskRecord("/me/tasks/a.ics", "Milk", false, version = "\"e-a\""), "Soy milk")
        assertEquals("Oat milk", assertIs<TaskWrite.Conflict>(w).current?.title)
    }

    @Test
    fun aNewTaskIsPutWithIfNoneMatchAndRecurringTasksAreNotTicked() = runTest {
        val http = MockHttp { req ->
            assertEquals("*", req.headers[HttpHeaders.IfNoneMatch])
            respond("", HttpStatusCode.Created, headersOf(HttpHeaders.ETag, "\"n1\""))
        }
        val b = backend(http)
        val saved = assertIs<TaskWrite.Saved>(b.add("Bread, butter"))
        assertEquals("Bread, butter", saved.task.title)
        assertTrue(saved.task.id.startsWith("https://dav.example/me/tasks/") && saved.task.id.endsWith(".ics"))
        assertTrue("SUMMARY:Bread\\, butter" in (http.requests.single().body as TextContent).text)
        assertIs<TaskWrite.Failed>(b.setDone(TaskRecord("x", "Water plants", false, readOnly = true), true))
        assertEquals(1, http.requests.size)
    }

    @Test
    fun aRecurringTaskIsNotDeleted() = runTest {
        val http = MockHttp { error("no request expected") }
        val w = backend(http).delete(TaskRecord("/me/tasks/d.ics", "Water plants", false, version = "\"e-d\"", readOnly = true))
        assertIs<TaskWrite.Failed>(w)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun aDeleteWithoutAKnownEtagFetchesItFirstAndStaysConditional() = runTest {
        val http = MockHttp { req ->
            when (req.method) {
                HttpMethod.Get -> respond(vtodo("a", "Milk"), HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"e-now\""))
                HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                else -> error("unexpected ${req.method}")
            }
        }
        assertIs<TaskWrite.Saved>(backend(http).delete(TaskRecord("/me/tasks/a.ics", "Milk", false, version = null)))
        assertEquals("\"e-now\"", http.requests.last().headers[HttpHeaders.IfMatch])
    }

    @Test
    fun withoutAnyEtagNothingIsEditedOrDeleted() = runTest {
        val http = MockHttp { req ->
            if (req.method == HttpMethod.Get) respond(vtodo("a", "Milk"), HttpStatusCode.OK) else error("unconditional ${req.method}")
        }
        val b = backend(http)
        val task = TaskRecord("/me/tasks/a.ics", "Milk", false, version = null)
        assertIs<TaskWrite.Failed>(b.rename(task, "Oat milk"))
        assertIs<TaskWrite.Failed>(b.delete(task))
        assertTrue(http.requests.all { it.method == HttpMethod.Get })
    }

    @Test
    fun anHrefOnAnotherServerNeverGetsTheCredentials() = runTest {
        val http = MockHttp { error("no request expected") }
        val b = backend(http)
        for (href in listOf("https://evil.example/me/tasks/a.ics", "http://dav.example/me/tasks/a.ics", "https://dav.example:8443/a.ics")) {
            val task = TaskRecord(href, "Milk", false, version = "\"e-a\"")
            assertIs<TaskWrite.Failed>(b.setDone(task, true), href)
            assertIs<TaskWrite.Failed>(b.delete(task), href)
        }
        assertTrue(http.requests.isEmpty())
        val same = MockHttp { respond("", HttpStatusCode.NoContent) }
        assertIs<TaskWrite.Saved>(backend(same).delete(TaskRecord("https://DAV.example/me/tasks/a.ics", "Milk", false, version = "\"e-a\"")))
        assertTrue(same.requests.single().url.host.equals("dav.example", ignoreCase = true), "the collection's own host, any case")
    }

    @Test
    fun theConnectionTestNeedsACalendarThatTakesTasks() = runTest {
        val propfind = """
            <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/me/tasks/</d:href>
            <d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Errands</d:displayname>
            <c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>
        """.trimIndent()
        val events = MockHttp { respond(propfind, HttpStatusCode.MultiStatus) }
        assertIs<net.prototux.nothingeven.core.providers.ProviderResult.Failed>(backend(events).testConnection())
        val tasks = MockHttp { respond(propfind.replace("VEVENT", "VTODO"), HttpStatusCode.MultiStatus) }
        assertEquals("https://dav.example: task list 'Errands'", backend(tasks).testConnection().ok().value)
        assertEquals("0", tasks.requests.single().headers["Depth"])
    }
}
