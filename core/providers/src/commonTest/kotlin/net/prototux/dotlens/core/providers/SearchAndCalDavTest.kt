package net.prototux.dotlens.core.providers

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import net.prototux.dotlens.core.providers.calendar.CalDavCalendar
import net.prototux.dotlens.core.providers.calendar.CalDavConfig
import net.prototux.dotlens.core.providers.calendar.CalDavXml
import net.prototux.dotlens.core.providers.search.SearchHit
import net.prototux.dotlens.core.providers.search.SearxngConfig
import net.prototux.dotlens.core.providers.search.SearxngFactory
import net.prototux.dotlens.core.providers.search.SearxngSearch
import net.prototux.dotlens.core.providers.settings.SchemaResult
import net.prototux.dotlens.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class SearchAndCalDavTest {
    private fun searx(url: String, http: MockHttp, language: String = "") = SearxngSearch(SearxngConfig(url, language, 15.seconds), http.client("t"))

    @Test
    fun searxngBuildsTheJsonQueryAndKeepsTheBestHits() = runTest {
        val http = MockHttp {
            respondJson(
                """{"results":[{"title":"Rain","url":"https://a.example","content":" Wet. "},{"url":"https://b.example"},""" +
                    """{"title":"no url"},{"title":"C","url":"https://c.example","content":"c"}]}""",
            )
        }
        val hits = searx("https://searx.lan/", http, language = "fr").search("pluie à Paris", 2).ok().value
        assertEquals(listOf(SearchHit("Rain", "https://a.example", "Wet."), SearchHit("https://b.example", "https://b.example", "")), hits)
        assertEquals("https://searx.lan/search?q=pluie%20%C3%A0%20Paris&format=json&language=fr", http.requests.single().url.toString())
    }

    @Test
    fun aTemplateUrlGetsTheEncodedQuery() {
        val s = searx("https://searx.lan/search?format=json&categories=news&q={q}", MockHttp { respondJson("{}") })
        assertEquals("https://searx.lan/search?format=json&categories=news&q=a%26b", s.queryUrl("a&b"))
        val bad = SearxngFactory.schema.resolve(mapOf("url" to SettingValue.Text("https://{q}.example/search?x=1")))
        assertIs<SchemaResult.Invalid>(bad)
    }

    @Test
    fun aSearxngWithoutJsonSaysHowToFixIt() = runTest {
        val error = searx("https://searx.lan", MockHttp { respondText("Forbidden", HttpStatusCode.Forbidden) }).search("x", 3).failed()
        assertTrue("search.formats" in error.message)
        assertEquals(emptyList(), searx("https://searx.lan", MockHttp { respondJson("{}") }).search(" ", 3).ok().value)
    }

    private val home = "https://cloud.lan/remote.php/dav/calendars/me/"
    private val from = Instant.parse("2026-11-22T00:00:00Z")
    private val until = Instant.parse("2026-11-30T00:00:00Z")

    private fun multistatus(vararg responses: String) =
        """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:cal="urn:ietf:params:xml:ns:caldav">${responses.joinToString("")}</d:multistatus>"""

    private fun collection(href: String, name: String, calendar: Boolean) =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop><d:displayname>$name</d:displayname>" +
            "<d:resourcetype><d:collection/>${if (calendar) "<cal:calendar/>" else ""}</d:resourcetype></d:prop></d:propstat></d:response>"

    private fun event(href: String, ics: String) =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop><cal:calendar-data>$ics</cal:calendar-data></d:prop></d:propstat></d:response>"

    private fun ics(uid: String, start: String, title: String) =
        "BEGIN:VCALENDAR&#13;\nVERSION:2.0&#13;\nBEGIN:VEVENT&#13;\nUID:$uid&#13;\nDTSTART:$start&#13;\nSUMMARY:$title&#13;\nEND:VEVENT&#13;\nEND:VCALENDAR&#13;\n"

    @Test
    fun calDavFindsTheCalendarsAndQueriesEachForTheWindow() = runTest {
        val bodies = mutableListOf<String>()
        val http = MockHttp { request ->
            bodies += (request.body as TextContent).text
            val xml = when (request.method.value to request.url.encodedPath) {
                "PROPFIND" to "/remote.php/dav/calendars/me/" -> multistatus(
                    collection("/remote.php/dav/calendars/me/", "", calendar = false),
                    collection("/remote.php/dav/calendars/me/work/", "Work", calendar = true),
                    collection("/remote.php/dav/calendars/me/inbox/", "Inbox", calendar = false),
                    collection("/remote.php/dav/calendars/me/home/", "Home", calendar = true),
                )
                "REPORT" to "/remote.php/dav/calendars/me/work/" -> multistatus(event("/w/1.ics", ics("1", "20261125T090000Z", "Stand-up")))
                "REPORT" to "/remote.php/dav/calendars/me/home/" -> multistatus(event("/h/1.ics", ics("2", "20261123T180000Z", "Dinner &amp; friends")))
                else -> error("unexpected ${request.method.value} ${request.url}")
            }
            respond(xml, HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml"))
        }
        val cal = CalDavCalendar(CalDavConfig(home, "me", "app-pass", 30.seconds), http.client("t")) { TimeZone.UTC }
        val events = cal.events(from, until).ok()
        assertEquals(listOf("Dinner & friends", "Stand-up"), events.value.map { it.title })
        assertEquals(emptyList(), events.problems)
        val propfind = http.requests[0]
        assertEquals("1", propfind.headers["Depth"])
        assertEquals("Basic bWU6YXBwLXBhc3M=", propfind.headers[HttpHeaders.Authorization])
        assertTrue("<c:time-range start=\"20261122T000000Z\" end=\"20261130T000000Z\"/>" in bodies[1])
        assertEquals(3, http.requests.size)
    }

    @Test
    fun calDavWithoutACalendarOrWithABrokenOneSaysSo() = runTest {
        val none = MockHttp { respond(multistatus(collection("/dav/", "", false)), HttpStatusCode.MultiStatus) }
        val cal = CalDavCalendar(CalDavConfig(home, null, null, 30.seconds), none.client("t")) { TimeZone.UTC }
        assertTrue("no calendar" in cal.events(from, until).failed().message)
        assertEquals(null, none.requests.single().headers[HttpHeaders.Authorization])

        val oneDown = MockHttp { request ->
            when (request.method.value) {
                "PROPFIND" -> respond(
                    multistatus(collection("/a/", "A", true), collection("/b/", "B", true)),
                    HttpStatusCode.MultiStatus,
                )
                else -> if (request.url.encodedPath == "/b/") {
                    respondText("nope", HttpStatusCode.Unauthorized)
                } else {
                    respond(multistatus(event("/a/1.ics", ics("1", "20261124T090000Z", "A1"))), HttpStatusCode.MultiStatus)
                }
            }
        }
        val partly = CalDavCalendar(CalDavConfig(home, null, null, 30.seconds), oneDown.client("t")) { TimeZone.UTC }.events(from, until).ok()
        assertEquals(listOf("A1"), partly.value.map { it.title })
        assertEquals(401, (partly.problems.single() as ProviderError.Http).status)
        assertEquals("https://cloud.lan/a/", oneDown.requests[1].url.toString())
    }

    @Test
    fun aCalendarOnAnotherServerIsNotFollowedWithTheLogin() = runTest {
        val http = MockHttp { respond(multistatus(collection("https://other.lan/b/", "B", true)), HttpStatusCode.MultiStatus) }
        val r = CalDavCalendar(CalDavConfig(home, "me", "app-pass", 30.seconds), http.client("t")) { TimeZone.UTC }.events(from, until)
        assertTrue("another server" in r.failed().message)
        assertEquals(listOf("cloud.lan"), http.requests.map { it.url.host })
    }

    @Test
    fun calDavTestConnectionListsTheCalendars() = runTest {
        val http = MockHttp { respond(multistatus(collection("/c/work/", "Work", true), collection("/c/x/", "", true)), HttpStatusCode.MultiStatus) }
        val line = CalDavCalendar(CalDavConfig(home, null, null, 30.seconds), http.client("t")) { TimeZone.UTC }.testConnection().ok().value
        assertEquals("https://cloud.lan: 2 calendar(s): Work, x", line)
    }

    @Test
    fun timeRangeIsUtcBasicFormat() {
        assertEquals("20260105T030405Z", CalDavXml.utc(Instant.parse("2026-01-05T03:04:05.900Z")))
    }
}
