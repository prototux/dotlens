package net.prototux.nothingeven.core.providers.tasks

import kotlinx.datetime.TimeZone
import net.prototux.nothingeven.core.providers.tasks.caldav.ICalText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ICalTextTest {
    private val todo = listOf(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Other//EN", "BEGIN:VTODO", "UID:1",
        "SUMMARY:Buy milk\\, eggs",
        "DUE;TZID=Europe/Paris:20261123T090000",
        "BEGIN:VALARM", "ACTION:DISPLAY", "SUMMARY:alarm text", "END:VALARM",
        "X-OTHER-CLIENT:keep me", "END:VTODO", "END:VCALENDAR",
    ).joinToString("\r\n", postfix = "\r\n")

    @Test
    fun editsTouchOnlyTheTopComponentAndKeepEverythingElse() {
        val ics = ICalText.parse(todo, "VTODO")
        assertEquals("Buy milk, eggs", ics.text("SUMMARY"))
        ics.setText("SUMMARY", "Buy bread; jam")
        ics.set("STATUS", "COMPLETED")
        val out = ics.render()
        assertTrue("SUMMARY:Buy bread\\; jam\r\n" in out)
        assertTrue("SUMMARY:alarm text" in out, "the alarm's SUMMARY is not ours")
        assertTrue("X-OTHER-CLIENT:keep me" in out)
        assertTrue(out.indexOf("STATUS:COMPLETED") < out.indexOf("END:VTODO"))
        assertEquals(1, Regex("SUMMARY:Buy").findAll(out).count())
    }

    @Test
    fun longLinesFoldAt75OctetsAndUnfoldBack() {
        val long = "word ".repeat(40).trim() + " é"
        val ics = ICalText.create("VJOURNAL", listOf("DESCRIPTION:${ICalText.escape(long)}"))
        val text = ics.render()
        assertTrue(text.split("\r\n").all { it.encodeToByteArray().size <= 75 })
        assertEquals(long, ICalText.parse(text, "VJOURNAL").text("DESCRIPTION"))
    }

    @Test
    fun foldingNeverSplitsASurrogatePair() {
        // "DESCRIPTION:" is 12 units, so a per-UTF-16-unit fold would cut the 32nd emoji in half.
        val emoji = "\uD83D\uDE00".repeat(50) + " done \uD83C\uDF89"
        val ics = ICalText.create("VJOURNAL", listOf("DESCRIPTION:${ICalText.escape(emoji)}"))
        val wire = ics.render().encodeToByteArray().decodeToString()
        assertTrue(wire.split("\r\n").all { it.encodeToByteArray().size <= 75 })
        assertEquals(emoji, ICalText.parse(wire, "VJOURNAL").text("DESCRIPTION"))
    }

    @Test
    fun timesReadUtcZonedAndDateForms() {
        val ics = ICalText.parse(todo, "VTODO")
        assertEquals(Instant.parse("2026-11-23T08:00:00Z"), ics.instant("DUE", TimeZone.UTC))
        val utc = ICalText.create("VTODO", listOf("DUE:20261123T090000Z", "DTSTART;VALUE=DATE:20261124"))
        assertEquals(Instant.parse("2026-11-23T09:00:00Z"), utc.instant("DUE", TimeZone.UTC))
        assertEquals(Instant.parse("2026-11-24T00:00:00Z"), utc.instant("DTSTART", TimeZone.UTC))
    }

    @Test
    fun escapesRoundTrip() {
        val s = "a\\b;c,d\nnext"
        assertEquals(s, ICalText.unescape(ICalText.escape(s)))
        assertFalse(ICalText.parse("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n", "VTODO").valid)
    }
}
