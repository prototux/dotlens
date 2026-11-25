package net.prototux.nothingeven.core.providers.tasks.caldav

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * An iCalendar object (RFC 5545) as unfolded content lines, edited in place: only the properties we change are
 * rewritten, everything else (alarms, X- properties, other clients' data) goes back to the server as it came.
 * Property access is on the first [component] (`VTODO`, `VJOURNAL`) and ignores nested ones (`VALARM`).
 */
internal class ICalText private constructor(private val lines: MutableList<String>, private val component: String) {
    /** True when the object holds a [component]. */
    val valid: Boolean get() = span() != null

    /** The unescaped value of the first [name] property of the component, null when absent. */
    fun text(name: String): String? = raw(name)?.let(::unescape)

    /** The value as written, without parameters. */
    fun raw(name: String): String? = prop(name)?.second

    /** The `;KEY=VALUE` parameters of [name] (keys upper-case). */
    fun params(name: String): Map<String, String> = prop(name)?.first.orEmpty()

    fun has(name: String): Boolean = prop(name) != null

    /** Replaces every [name] property with one carrying [rawValue] (already escaped for TEXT values). */
    fun set(name: String, rawValue: String, params: String = "") {
        remove(name)
        val (_, end) = span() ?: return
        lines.add(end, "$name$params:$rawValue")
    }

    fun setText(name: String, value: String) = set(name, escape(value))

    fun remove(name: String) {
        val (start, end) = span() ?: return
        for (i in ownLines(start, end).reversed()) if (nameOf(lines[i]) == name) lines.removeAt(i)
    }

    /** Folded at 75 octets with CRLF, as RFC 5545 §3.1 asks. */
    fun render(): String = lines.joinToString("") { fold(it) + "\r\n" }

    /** The time of [name] (`…Z`, `TZID=`, floating in [zone], or a date at local midnight); null when absent or unreadable. */
    fun instant(name: String, zone: TimeZone): Instant? {
        val v = raw(name) ?: return null
        val tz = params(name)["TZID"]?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: zone
        return runCatching {
            when {
                v.length == DATE_LENGTH -> LocalDate(v.digits(0, 4), v.digits(4, 6), v.digits(6, 8)).atStartOfDayIn(tz)
                v.endsWith("Z") -> local(v).toInstant(TimeZone.UTC)
                else -> local(v).toInstant(tz)
            }
        }.getOrNull()
    }

    private fun prop(name: String): Pair<Map<String, String>, String>? {
        val (start, end) = span() ?: return null
        val line = ownLines(start, end).map { lines[it] }.firstOrNull { nameOf(it) == name } ?: return null
        val colon = valueColon(line)
        val head = line.substring(0, colon).split(';')
        val params = head.drop(1).mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].uppercase() to it[1].trim('"') } }
        return params.toMap() to line.substring(colon + 1)
    }

    /** Line indexes between BEGIN and END of the first component, skipping nested components. */
    private fun ownLines(start: Int, end: Int): List<Int> = buildList {
        var depth = 0
        for (i in start + 1 until end) {
            val l = lines[i]
            when {
                l.startsWith("BEGIN:", ignoreCase = true) -> depth++
                l.startsWith("END:", ignoreCase = true) -> depth--
                depth == 0 -> add(i)
            }
        }
    }

    private fun span(): Pair<Int, Int>? {
        val start = lines.indexOfFirst { it.equals("BEGIN:$component", ignoreCase = true) }.takeIf { it >= 0 } ?: return null
        val end = (start + 1 until lines.size).firstOrNull { lines[it].equals("END:$component", ignoreCase = true) } ?: return null
        return start to end
    }

    companion object {
        private const val DATE_LENGTH = 8
        private const val FOLD_OCTETS = 75

        fun parse(text: String, component: String): ICalText = ICalText(unfold(text).toMutableList(), component)

        /** A new calendar object holding one [component] with [props] (`NAME[;PARAMS]:value` lines). */
        fun create(component: String, props: List<String>, prodId: String = PRODID): ICalText = ICalText(
            (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:$prodId", "BEGIN:$component") + props + listOf("END:$component", "END:VCALENDAR"))
                .toMutableList(),
            component,
        )

        const val PRODID = "-//NothingEven//NothingEven//EN"

        /** `20261122T090000Z`, the UTC DATE-TIME form. */
        fun utc(t: Instant): String {
            val d = t.toLocalDateTime(TimeZone.UTC)
            fun p(v: Int, n: Int = 2) = v.toString().padStart(n, '0')
            return "${p(d.year, 4)}${p(d.month.ordinal + 1)}${p(d.day)}T${p(d.hour)}${p(d.minute)}${p(d.second)}Z"
        }

        fun escape(s: String): String =
            s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n")

        fun unescape(s: String): String = buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    append(if (s[i + 1] == 'n' || s[i + 1] == 'N') '\n' else s[i + 1])
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }

        private fun unfold(text: String): List<String> {
            val out = mutableListOf<String>()
            for (line in text.replace("\r\n", "\n").split('\n')) {
                if ((line.startsWith(' ') || line.startsWith('\t')) && out.isNotEmpty()) {
                    out[out.lastIndex] = out.last() + line.substring(1)
                } else if (line.isNotEmpty()) {
                    out += line
                }
            }
            return out
        }

        /**
         * Folds by whole code points: RFC 5545 §3.1 forbids splitting a multi-octet sequence, and splitting a
         * surrogate pair (emoji) would turn both halves into `?` once the line is sent as UTF-8.
         */
        private fun fold(line: String): String {
            if (line.encodeToByteArray().size <= FOLD_OCTETS) return line
            val sb = StringBuilder()
            var octets = 0
            var i = 0
            while (i < line.length) {
                val pair = line[i].isHighSurrogate() && i + 1 < line.length && line[i + 1].isLowSurrogate()
                val cp = line.substring(i, if (pair) i + 2 else i + 1)
                val n = cp.encodeToByteArray().size
                if (octets + n > FOLD_OCTETS) {
                    sb.append("\r\n ")
                    octets = 1
                }
                sb.append(cp)
                octets += n
                i += cp.length
            }
            return sb.toString()
        }

        private fun nameOf(line: String): String = line.substring(0, line.indexOfAny(charArrayOf(';', ':')).let { if (it < 0) line.length else it }).uppercase()

        /** The colon that ends the name and parameters; colons inside quoted parameter values do not count. */
        private fun valueColon(line: String): Int {
            var quoted = false
            for ((i, c) in line.withIndex()) {
                if (c == '"') quoted = !quoted
                if (c == ':' && !quoted) return i
            }
            return line.length - 1
        }

        private fun local(v: String) = LocalDateTime(v.digits(0, 4), v.digits(4, 6), v.digits(6, 8), v.digits(9, 11), v.digits(11, 13), v.digits(13, 15))

        private fun String.digits(from: Int, to: Int): Int = substring(from, to).toInt()
    }
}
