package net.prototux.dotlens.core.providers

import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import net.prototux.dotlens.core.providers.calendar.CalendarEvent
import net.prototux.dotlens.core.providers.calendar.IcsCalendar
import net.prototux.dotlens.core.providers.calendar.IcsConfig
import net.prototux.dotlens.core.providers.calendar.PhoneCalendar
import net.prototux.dotlens.core.providers.calendar.PhoneCalendarSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CalendarProviderTest {
    private val paris = TimeZone.of("Europe/Paris")
    private val from = Instant.parse("2026-11-22T00:00:00Z")
    private val until = Instant.parse("2026-12-31T00:00:00Z")

    private fun ics(vararg events: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + events.joinToString("") { "BEGIN:VEVENT\r\n$it\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"

    private suspend fun events(body: String, window: Pair<Instant, Instant> = from to until): ProviderResult.Ok<List<CalendarEvent>> {
        val http = MockHttp { respondText(body) }
        return IcsCalendar(IcsConfig(listOf("https://cloud.example/cal.ics")), http.client("t")) { paris }
            .events(window.first, window.second).ok()
    }

    private fun t(s: String) = Instant.parse(s)

    @Test
    fun readsUtcZonedFloatingAndAllDayEventsWithFoldingAndEscapes() = runTest {
        val body = ics(
            "UID:1\r\nDTSTART:20261123T090000Z\r\nDTEND:20261123T100000Z\r\nSUMMARY:Stand\r\n  up\\, daily\r\nLOCATION:Room\\; 2",
            "UID:2\r\nDTSTART;TZID=\"America/New_York\":20261124T090000\r\nDURATION:PT30M\r\nSUMMARY:NY call",
            "UID:3\r\nDTSTART:20261125T180000\r\nSUMMARY:Floating",
            "UID:4\r\nDTSTART;VALUE=DATE:20261126\r\nSUMMARY:Holiday\r\nBEGIN:VALARM\r\nSUMMARY:not the title\r\nEND:VALARM",
            "UID:5\r\nDTSTART:20261101T090000Z\r\nSUMMARY:Past",
            "UID:6\r\nDTSTART:20261127T090000Z\r\nSTATUS:CANCELLED\r\nSUMMARY:Cancelled",
        )
        val result = events(body)
        val e = result.value
        assertEquals(listOf("Stand up, daily", "NY call", "Floating", "Holiday"), e.map { it.title })
        assertEquals("Room; 2", e[0].location)
        assertEquals(t("2026-11-24T14:00:00Z"), e[1].start)
        assertEquals(t("2026-11-24T14:30:00Z"), e[1].end)
        assertEquals(t("2026-11-25T17:00:00Z"), e[2].start) // floating = the local zone (Paris, UTC+1)
        assertNull(e[2].end)
        assertTrue(e[3].allDay)
        assertEquals(t("2026-11-25T23:00:00Z"), e[3].start)
        assertEquals(t("2026-11-26T23:00:00Z"), e[3].end)
        assertEquals(emptyList(), result.problems)
    }

    @Test
    fun weeklyByDayHonoursCountExdateAndOverrides() = runTest {
        val body = ics(
            "UID:w\r\nDTSTART;TZID=Europe/Paris:20261123T100000\r\nDTEND;TZID=Europe/Paris:20261123T103000\r\n" +
                "RRULE:FREQ=WEEKLY;BYDAY=MO,WE;COUNT=5\r\nEXDATE;TZID=Europe/Paris:20261125T100000\r\nSUMMARY:Sync",
            "UID:w\r\nRECURRENCE-ID;TZID=Europe/Paris:20261130T100000\r\nDTSTART;TZID=Europe/Paris:20261130T150000\r\n" +
                "DTEND;TZID=Europe/Paris:20261130T153000\r\nSUMMARY:Sync (moved)",
        )
        val e = events(body).value
        // Occurrences: 23 Mon, 25 Wed (excluded), 30 Mon (moved), 2 Dec Wed, 7 Dec Mon; COUNT=5 stops there.
        assertEquals(
            listOf(
                t("2026-11-23T09:00:00Z") to "Sync",
                t("2026-11-30T14:00:00Z") to "Sync (moved)",
                t("2026-12-02T09:00:00Z") to "Sync",
                t("2026-12-07T09:00:00Z") to "Sync",
            ),
            e.map { it.start to it.title },
        )
        assertEquals(t("2026-11-23T09:30:00Z"), e[0].end)
    }

    @Test
    fun recurrencesStartBeforeTheWindowAndStopAtUntil() = runTest {
        val body = ics(
            "UID:d\r\nDTSTART:20200101T070000Z\r\nRRULE:FREQ=DAILY;INTERVAL=2;UNTIL=20261126T235959Z\r\nSUMMARY:Run",
            "UID:m\r\nDTSTART;VALUE=DATE:20260131\r\nRRULE:FREQ=MONTHLY\r\nSUMMARY:Rent",
            "UID:y\r\nDTSTART;VALUE=DATE:20001224\r\nRRULE:FREQ=YEARLY\r\nSUMMARY:Eve",
            "UID:x\r\nDTSTART:20261201T090000Z\r\nRRULE:FREQ=MONTHLY;BYDAY=2TU\r\nSUMMARY:Unexpanded",
        )
        val e = events(body).value
        val runs = e.filter { it.title == "Run" }.map { it.start }
        // 2020-01-01 + 2k days: 21 Nov 2026 is day 2516 (before the window), then 23 and 25 Nov; 27 Nov is past UNTIL.
        assertEquals(listOf(t("2026-11-23T07:00:00Z"), t("2026-11-25T07:00:00Z")), runs)
        // Monthly on the 31st: only months with a 31st (December here; November has none).
        assertEquals(listOf(t("2026-12-30T23:00:00Z")), e.filter { it.title == "Rent" }.map { it.start })
        assertEquals(listOf(t("2026-12-23T23:00:00Z")), e.filter { it.title == "Eve" }.map { it.start })
        assertEquals(1, e.count { it.title == "Unexpanded" })
    }

    @Test
    fun brokenEventsAreSkippedAndReported() = runTest {
        val body = ics("UID:a\r\nDTSTART:2026-11-23\r\nSUMMARY:Bad", "UID:b\r\nDTSTART:20261123T090000Z\r\nSUMMARY:Good")
        val result = events(body)
        assertEquals(listOf("Good"), result.value.map { it.title })
        val problem = assertIs<ProviderError.BadResponse>(result.problems.single())
        assertEquals("https://cloud.example: 1 unreadable event(s) skipped", problem.message)
    }

    @Test
    fun unknownTimeZonesFallBackToTheLocalZone() = runTest {
        val e = events(ics("UID:z\r\nDTSTART;TZID=W. Europe Standard Time:20261123T090000\r\nSUMMARY:Outlook")).value
        assertEquals(t("2026-11-23T08:00:00Z"), e.single().start)
    }

    @Test
    fun phoneCalendarFailuresBecomeSourceErrors() = runTest {
        val denied = PhoneCalendar { _, _ -> throw IllegalStateException("permission denied") }
        assertIs<ProviderError.Source>(denied.events(from, until).failed())

        val a = CalendarEvent("b", t("2026-11-24T09:00:00Z"), null, null, false)
        val b = CalendarEvent("a", t("2026-11-23T09:00:00Z"), null, null, false)
        val source = PhoneCalendarSource { _, _ -> listOf(a, b) }
        assertEquals(listOf(b, a), PhoneCalendar(source).events(from, until).ok().value)
    }

    @Test
    fun aLargeInlineAttachmentUnfoldsInLinearTime() = runTest {
        val body = "BEGIN:VEVENT\r\nUID:a\r\nDTSTART:20261122T100000Z\r\nSUMMARY:Meet\r\nATTACH;ENCODING=BASE64:" +
            "\r\n ".plus("A".repeat(73)).repeat(60_000) + "\r\nEND:VEVENT"
        val took = measureTime { assertEquals("Meet", events(ics(body)).value.single().title) }
        assertTrue(took < 10.seconds, "took $took")
    }
}
