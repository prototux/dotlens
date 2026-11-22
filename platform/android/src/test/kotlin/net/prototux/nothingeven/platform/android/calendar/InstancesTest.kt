package net.prototux.nothingeven.platform.android.calendar

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class InstancesTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val nov22 = Instant.parse("2026-11-22T00:00:00Z")
    private val from = Instant.parse("2026-11-21T23:00:00Z") // local midnight in Paris (UTC+1)
    private val until = from + 1.days

    private fun row(begin: Instant, end: Instant?, allDay: Boolean = false, title: String? = "Standup", location: String? = null) =
        InstanceRow(title, begin.toEpochMilliseconds(), end?.toEpochMilliseconds(), location, allDay)

    @Test
    fun anAllDayEventMovesFromUtcDatesToLocalMidnights() {
        // Stored by the provider at UTC midnight of 22 Nov, ending at UTC midnight of 23 Nov.
        val e = eventsOf(listOf(row(nov22, nov22 + 1.days, allDay = true)), from, until, paris).single()
        assertEquals(Instant.parse("2026-11-21T23:00:00Z"), e.start)
        assertEquals(Instant.parse("2026-11-22T23:00:00Z"), e.end)
        assertEquals(true, e.allDay)
    }

    @Test
    fun onlyEventsOverlappingTheWindowAreKeptSortedByStart() {
        val rows = listOf(
            row(from + 10.hours, from + 11.hours, title = "late"),
            row(from - 2.hours, from + 1.hours, title = "spans the start"),
            row(from - 2.hours, from, title = "ends at the start"),
            row(until, until + 1.hours, title = "starts at the end"),
            row(from + 3.hours, null, title = "no end"),
            // The day before in Paris: outside, although the widened query returned it.
            row(nov22 - 1.days, nov22, allDay = true, title = "yesterday"),
        )
        assertEquals(listOf("spans the start", "no end", "late"), eventsOf(rows, from, until, paris).map { it.title })
    }

    @Test
    fun blankTitlesAndLocationsAreNormalised() {
        val e = eventsOf(listOf(row(from, from + 1.hours, title = " ", location = "")), from, until, paris).single()
        assertEquals(NO_TITLE, e.title)
        assertEquals(null, e.location)
        val named = eventsOf(listOf(row(from, from + 1.hours, location = "Room 2")), from, until, paris).single()
        assertEquals("Room 2", named.location)
    }

    @Test
    fun theQueryIsWidenedByADayOnEachSide() {
        assertEquals((from - 1.days) to (until + 1.days), queryWindow(from, until))
    }
}
