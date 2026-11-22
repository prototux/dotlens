package net.prototux.nothingeven.device.g2.protocol

import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Wall-clock fields of an instant at a given UTC offset. The G2 wants local time in several places
 * (notification `date`, schedule timestamps, time sync); common code has no time-zone database, so the
 * platform supplies the offset and this does the calendar arithmetic (H. Hinnant's civil_from_days).
 */
internal class CivilTime(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    /** 1 = Monday .. 7 = Sunday. */
    val dayOfWeek: Int,
    /** Days since 1970-01-01 in local time; equal values mean the same local date. */
    val epochDay: Long,
) {
    /** `YYYYMMDDTHHMMSS`, the notification date format (`PROTOCOL_NATIVE.md` §10). */
    fun compact(): String = "${year.pad(4)}${month.pad(2)}${day.pad(2)}T${hour.pad(2)}${minute.pad(2)}${second.pad(2)}"

    fun hhmm(): String = "${hour.pad(2)}:${minute.pad(2)}"

    fun weekdayShort(): String = WEEKDAYS[dayOfWeek - 1]

    companion object {
        private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        fun of(at: Instant, offset: Duration): CivilTime {
            val local = at.epochSeconds + offset.inWholeSeconds
            val days = local.floorDiv(86_400L)
            val secs = local.mod(86_400L).toInt()
            val z = days + 719_468L
            val era = z.floorDiv(146_097L)
            val doe = z - era * 146_097L
            val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
            val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
            val year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
            // 1970-01-01 was a Thursday (4).
            val dow = ((days.mod(7L) + 3) % 7 + 1).toInt()
            return CivilTime(year, month, day, secs / 3600, secs / 60 % 60, secs % 60, dow, days)
        }

        private fun Int.pad(n: Int) = toString().padStart(n, '0')
    }
}
