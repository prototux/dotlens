package net.prototux.dotlens.core.providers.calendar

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A small ICS (RFC 5545) reader for a glance calendar. Ported from evenapp v1 python `backends/info.py`
 * (parse_ics, _expand) and extended: VEVENT with DTSTART, DTEND or DURATION, SUMMARY, LOCATION, STATUS;
 * TZID through the platform zone database (unknown ids fall back to [localZone], as v1 did); RRULE with
 * FREQ DAILY/WEEKLY/MONTHLY/YEARLY, INTERVAL, COUNT, UNTIL and WEEKLY BYDAY; EXDATE; RECURRENCE-ID overrides.
 * Other BY* parts (e.g. "second Tuesday") are not expanded: such an event shows its first occurrence only.
 */
internal class IcsParser(private val localZone: TimeZone) {
    data class Parsed(val events: List<CalendarEvent>, val skipped: Int)

    fun parse(text: String, from: Instant, until: Instant): Parsed {
        val vevents = components(text)
        var skipped = 0
        // A RECURRENCE-ID event replaces one occurrence of the series with the same UID.
        val overrides = mutableMapOf<String, MutableSet<Instant>>()
        for (ev in vevents) {
            val uid = ev.one("UID")?.value ?: continue
            val rid = ev.one("RECURRENCE-ID") ?: continue
            try {
                overrides.getOrPut(uid) { mutableSetOf() } += time(rid).instant
            } catch (_: IllegalArgumentException) {
                skipped++
            }
        }
        val events = vevents.flatMap { ev ->
            try {
                expand(ev, from, until, overrides)
            } catch (_: IllegalArgumentException) {
                skipped++
                emptyList()
            }
        }
        return Parsed(events.sortedBy { it.start }, skipped)
    }

    private class Prop(val params: Map<String, String>, val value: String)

    private class Event(val props: Map<String, List<Prop>>) {
        fun one(name: String): Prop? = props[name]?.firstOrNull()
        fun all(name: String): List<Prop> = props[name].orEmpty()
    }

    private data class IcsTime(val local: LocalDateTime, val zone: TimeZone, val allDay: Boolean) {
        val instant: Instant get() = local.toInstant(zone)
    }

    private fun components(text: String): List<Event> {
        val out = mutableListOf<Event>()
        var current: MutableMap<String, MutableList<Prop>>? = null
        var depth = 0 // components nested in the VEVENT (VALARM), whose properties are not the event's
        for (line in unfold(text)) {
            val upper = line.uppercase()
            if (upper == "BEGIN:VEVENT") {
                current = mutableMapOf()
                depth = 0
                continue
            }
            val ev = current ?: continue
            when {
                upper == "END:VEVENT" && depth == 0 -> { out += Event(ev); current = null }
                upper.startsWith("BEGIN:") -> depth++
                upper.startsWith("END:") -> depth--
                depth == 0 -> property(line)?.let { (name, prop) -> ev.getOrPut(name) { mutableListOf() } += prop }
            }
        }
        return out
    }

    /** RFC 5545 §3.1: a line starting with a space or tab continues the previous one. */
    private fun unfold(text: String): List<String> {
        val lines = mutableListOf<StringBuilder>()
        for (raw in text.lineSequence()) {
            val line = raw.removeSuffix("\r")
            if ((line.startsWith(' ') || line.startsWith('\t')) && lines.isNotEmpty()) {
                // Appended in place: an inline attachment is folded into tens of thousands of lines.
                lines.last().append(line, 1, line.length)
            } else if (line.isNotEmpty()) {
                lines += StringBuilder(line)
            }
        }
        return lines.map { it.toString() }
    }

    /** `NAME;PARAM=a;PARAM="b:c":value`; the first colon outside quotes ends the parameters. */
    private fun property(line: String): Pair<String, Prop>? {
        var quoted = false
        val colon = line.indices.firstOrNull { i ->
            if (line[i] == '"') quoted = !quoted
            line[i] == ':' && !quoted
        } ?: return null
        val head = line.substring(0, colon).split(';')
        val params = head.drop(1).associate { p ->
            p.substringBefore('=').uppercase() to p.substringAfter('=', "").trim('"')
        }
        return head[0].uppercase() to Prop(params, line.substring(colon + 1))
    }

    private fun expand(ev: Event, from: Instant, until: Instant, overrides: Map<String, Set<Instant>>): List<CalendarEvent> {
        if (ev.one("STATUS")?.value.equals("CANCELLED", ignoreCase = true)) return emptyList()
        val start = time(ev.one("DTSTART") ?: throw IllegalArgumentException("no DTSTART"))
        val end = ev.one("DTEND")?.let(::time)
        val length = Length.of(start, end, ev.one("DURATION")?.value?.let(::duration))
        val title = unescape(ev.one("SUMMARY")?.value.orEmpty())
        val location = ev.one("LOCATION")?.value?.let(::unescape)?.takeIf { it.isNotBlank() }

        val isOverride = ev.one("RECURRENCE-ID") != null
        val rule = if (isOverride) null else ev.one("RRULE")?.value?.let { Rule.parse(it, start) }
        val excluded = buildSet {
            ev.all("EXDATE").forEach { p -> p.value.split(',').forEach { add(time(Prop(p.params, it)).instant) } }
            if (!isOverride) ev.one("UID")?.value?.let { overrides[it] }?.let { addAll(it) }
        }
        val starts = if (rule == null) sequenceOf(start) else rule.occurrences(start)
        val ruleEnd = rule?.untilExclusive
        return starts
            .takeWhile { it.instant <= until && (ruleEnd == null || it.instant < ruleEnd) }
            .filter { it.instant !in excluded }
            .map { CalendarEvent(title, it.instant, length.endOf(it), location, start.allDay) }
            .filter { (it.end ?: it.start) >= from }
            .toList()
    }

    /** DATE (`20261122`, all-day, in [localZone]), UTC (`...Z`), TZID or floating DATE-TIME. */
    private fun time(prop: Prop): IcsTime {
        val v = prop.value.trim()
        require(v.length >= 8) { "bad DATE $v" }
        if (prop.params["VALUE"] == "DATE" || v.length == 8) {
            return IcsTime(LocalDateTime(date(v), LocalTime(0, 0)), localZone, allDay = true)
        }
        require(v.length >= 15 && v[8] == 'T') { "bad DATE-TIME $v" }
        val local = LocalDateTime(date(v), LocalTime(v.digits(9, 11), v.digits(11, 13), v.digits(13, 15)))
        val zone = when {
            v.endsWith("Z") -> TimeZone.UTC
            else -> prop.params["TZID"]?.let(::zoneOrNull) ?: localZone
        }
        return IcsTime(local, zone, allDay = false)
    }

    private fun zoneOrNull(id: String): TimeZone? = try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        null
    }

    /** How long each occurrence lasts: whole days for all-day events (DST-safe), a duration otherwise. */
    private sealed interface Length {
        fun endOf(occurrence: IcsTime): Instant?

        data class Days(val days: Long) : Length {
            override fun endOf(occurrence: IcsTime) =
                occurrence.local.date.plus(days, DateTimeUnit.DAY).atStartOfDayIn(occurrence.zone)
        }

        data class Exact(val d: Duration) : Length {
            override fun endOf(occurrence: IcsTime) = occurrence.instant + d
        }

        data object Open : Length {
            override fun endOf(occurrence: IcsTime): Instant? = null
        }

        companion object {
            fun of(start: IcsTime, end: IcsTime?, duration: Duration?): Length = when {
                start.allDay && end != null -> Days((end.local.date.toEpochDays() - start.local.date.toEpochDays()).coerceAtLeast(1L))
                start.allDay -> Days(duration?.inWholeDays?.coerceAtLeast(1L) ?: 1L) // RFC 5545 §3.6.1: one day
                end != null -> Exact(end.instant - start.instant)
                duration != null -> Exact(duration)
                else -> Open
            }
        }
    }

    private enum class Freq { Daily, Weekly, Monthly, Yearly }

    private class Rule(
        val freq: Freq,
        val interval: Long,
        val count: Int?,
        val untilExclusive: Instant?,
        val byDay: List<Int>, // ISO day numbers, WEEKLY only
    ) {
        fun occurrences(start: IcsTime): Sequence<IcsTime> = sequence {
            val first = start.local.date
            var emitted = 0
            for (k in 0L until MAX_STEPS) {
                for (date in candidates(first, k)) {
                    if (date < first) continue
                    yield(start.copy(local = LocalDateTime(date, start.local.time)))
                    emitted++
                    if (count != null && emitted >= count) return@sequence
                }
            }
        }

        private fun candidates(first: LocalDate, k: Long): List<LocalDate> = when (freq) {
            Freq.Daily -> listOf(first.plus(k * interval, DateTimeUnit.DAY))
            Freq.Weekly -> if (byDay.isEmpty()) {
                listOf(first.plus(k * interval * 7, DateTimeUnit.DAY))
            } else {
                val monday = first.minus(first.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
                val week = monday.plus(k * interval * 7, DateTimeUnit.DAY)
                byDay.map { week.plus(it - 1, DateTimeUnit.DAY) }
            }
            // A month without the start's day (the 31st) has no occurrence (RFC 5545 §3.3.10).
            Freq.Monthly -> listOfNotNull(first.plus(k * interval, DateTimeUnit.MONTH).takeIf { it.day == first.day })
            Freq.Yearly -> listOfNotNull(
                first.plus(k * interval, DateTimeUnit.YEAR).takeIf { it.day == first.day && it.month == first.month },
            )
        }

        companion object {
            /** Safety stop for rules whose occurrences never reach the window; ~270 years of daily events. */
            const val MAX_STEPS = 100_000L

            /** Null when the rule uses parts we do not expand (then only DTSTART is shown). */
            fun parse(value: String, start: IcsTime): Rule? {
                val parts = value.split(';').filter { '=' in it }
                    .associate { it.substringBefore('=').uppercase() to it.substringAfter('=') }
                val freq = when (parts["FREQ"]?.uppercase()) {
                    "DAILY" -> Freq.Daily
                    "WEEKLY" -> Freq.Weekly
                    "MONTHLY" -> Freq.Monthly
                    "YEARLY" -> Freq.Yearly
                    else -> return null
                }
                val byDay = parts["BYDAY"]?.let { days ->
                    if (freq != Freq.Weekly) return null
                    days.split(',').map { WEEKDAYS.indexOf(it.uppercase()).takeIf { i -> i >= 0 }?.plus(1) ?: return null }.sorted()
                }.orEmpty()
                if (parts.keys.any { it.startsWith("BY") && it != "BYDAY" }) return null
                val untilExclusive = parts["UNTIL"]?.let { u ->
                    if (u.length == 8) {
                        date(u).plus(1, DateTimeUnit.DAY).atStartOfDayIn(start.zone)
                    } else {
                        require(u.length >= 15 && u[8] == 'T') { "bad UNTIL $u" }
                        val zone = if (u.endsWith("Z")) TimeZone.UTC else start.zone
                        LocalDateTime(date(u), LocalTime(u.digits(9, 11), u.digits(11, 13), u.digits(13, 15)))
                            .toInstant(zone) + 1.nanoseconds
                    }
                }
                return Rule(
                    freq = freq,
                    interval = parts["INTERVAL"]?.toLongOrNull()?.coerceIn(1, MAX_INTERVAL) ?: 1,
                    count = parts["COUNT"]?.toIntOrNull()?.coerceAtLeast(1),
                    untilExclusive = untilExclusive,
                    byDay = byDay,
                )
            }

            private const val MAX_INTERVAL = 1000L
            private val WEEKDAYS = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
        }
    }

    private companion object {
        val DURATION = Regex("""^([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$""")

        fun date(v: String) = LocalDate(v.digits(0, 4), v.digits(4, 6), v.digits(6, 8))

        /** Throws NumberFormatException (an IllegalArgumentException) on non-digits. */
        fun String.digits(from: Int, to: Int): Int = substring(from, to).toInt()

        /** RFC 5545 §3.3.6 DURATION; negative durations are ignored. */
        fun duration(v: String): Duration? {
            val m = DURATION.matchEntire(v.trim()) ?: return null
            if (m.groupValues[1] == "-") return null
            fun n(i: Int) = m.groupValues[i].toLongOrNull() ?: 0
            return (n(2) * 7 + n(3)).days + n(4).hours + n(5).minutes + n(6).seconds
        }

        /** RFC 5545 §3.3.11 TEXT escapes; line breaks become spaces for a one-line display. */
        fun unescape(s: String): String {
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    out.append(
                        when (val n = s[i + 1]) {
                            'n', 'N' -> ' '
                            else -> n
                        },
                    )
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString().trim()
        }
    }
}
