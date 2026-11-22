package net.prototux.nothingeven.core.providers.news

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/** Feed timestamps: RFC 822/1123 (`pubDate`) and RFC 3339 (Atom, `dc:date`). Unreadable dates are null. */
internal object FeedDates {
    fun parse(s: String): Instant? {
        val t = s.trim()
        if (t.isEmpty()) return null
        return rfc3339(t) ?: rfc822(t)
    }

    private fun rfc3339(t: String): Instant? = try {
        Instant.parse(t)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** `[Sat, ]22 Nov 2026 10:00[:00] +0100|GMT|EST...`; two-digit years are 20xx. */
    private fun rfc822(t: String): Instant? {
        val parts = t.substringAfter(',', t).trim().split(WHITESPACE)
        if (parts.size < 4) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = MONTHS.indexOf(parts[1].take(3).lowercase()).takeIf { it >= 0 }?.plus(1) ?: return null
        val year = parts[2].toIntOrNull()?.let { if (it < 100) it + 2000 else it } ?: return null
        val hms = parts[3].split(':').map { it.toIntOrNull() ?: return null }
        if (hms.size !in 2..3) return null
        val offset = zone(parts.getOrNull(4) ?: "GMT") ?: return null
        return try {
            LocalDateTime(year, month, day, hms[0], hms[1], hms.getOrElse(2) { 0 }).toInstant(offset)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun zone(z: String): UtcOffset? {
        NAMED_ZONES[z.uppercase()]?.let { return UtcOffset(hours = it) }
        if (z.length != 5 || (z[0] != '+' && z[0] != '-')) return null
        val hours = z.substring(1, 3).toIntOrNull() ?: return null
        val minutes = z.substring(3, 5).toIntOrNull() ?: return null
        val sign = if (z[0] == '-') -1 else 1
        return try {
            UtcOffset(hours = sign * hours, minutes = sign * minutes)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private val WHITESPACE = Regex("\\s+")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** RFC 822 §5.1 zone names. */
    private val NAMED_ZONES = mapOf(
        "GMT" to 0, "UT" to 0, "UTC" to 0, "Z" to 0,
        "EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6, "PST" to -8, "PDT" to -7,
    )
}
