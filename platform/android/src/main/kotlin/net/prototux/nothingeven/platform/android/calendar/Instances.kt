package net.prototux.nothingeven.platform.android.calendar

import net.prototux.nothingeven.core.providers.calendar.CalendarEvent
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** One `CalendarContract.Instances` row, in plain types so the mapping runs on the JVM. */
internal data class InstanceRow(
    val title: String?,
    val beginMs: Long,
    val endMs: Long?,
    val location: String?,
    val allDay: Boolean,
)

/**
 * The provider's query range: one day wider on each side, because all-day instances are stored at UTC midnight
 * (`CalendarContract.Events.ALL_DAY`) and can fall outside a local window that still overlaps their day.
 */
internal fun queryWindow(from: Instant, until: Instant): Pair<Instant, Instant> = (from - 1.days) to (until + 1.days)

/**
 * The rows as [CalendarEvent]s overlapping [from]..[until], sorted by start. An all-day event moves from its UTC
 * dates to local midnights in [zone] (`CalendarEvent`: local midnight to the next local midnight after its last
 * day); an event without an end is treated as a point in time.
 */
internal fun eventsOf(rows: List<InstanceRow>, from: Instant, until: Instant, zone: ZoneId): List<CalendarEvent> =
    rows.map { it.toEvent(zone) }.filter { it.overlaps(from, until) }.sortedBy { it.start }

/** Half-open [start, end) against [from, until); an event without an end counts as its start instant. */
private fun CalendarEvent.overlaps(from: Instant, until: Instant): Boolean =
    start < until && (start >= from || end.let { it != null && it > from })

private fun InstanceRow.toEvent(zone: ZoneId): CalendarEvent {
    val start = if (allDay) localMidnight(beginMs, zone) else Instant.fromEpochMilliseconds(beginMs)
    val end = endMs?.let { if (allDay) localMidnight(it, zone) else Instant.fromEpochMilliseconds(it) }
    return CalendarEvent(
        title = title?.takeIf { it.isNotBlank() } ?: NO_TITLE,
        start = start,
        end = end,
        location = location?.takeIf { it.isNotBlank() },
        allDay = allDay,
    )
}

/** The UTC date of [utcMs] (an all-day boundary), as local midnight in [zone]. */
private fun localMidnight(utcMs: Long, zone: ZoneId): Instant {
    val date = java.time.Instant.ofEpochMilli(utcMs).atOffset(ZoneOffset.UTC).toLocalDate()
    return Instant.fromEpochSeconds(date.atStartOfDay(zone).toEpochSecond())
}

/** What calendar apps show for an event without a title. English only until the UI brings string resources. */
internal const val NO_TITLE = "(no title)"
