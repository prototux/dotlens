package net.prototux.nothingeven.core.features.evenai

import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Wall time as the wearer reads it, from the platform's UTC offset (no time-zone library in :core:features).
 * Days to civil date: H. Hinnant's `civil_from_days` (public domain).
 */
class LocalTime(private val utcOffset: (Instant) -> Duration) {
    data class Civil(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int)

    fun civil(at: Instant): Civil {
        val local = at.epochSeconds + utcOffset(at).inWholeSeconds
        val days = local.floorDiv(SECONDS_PER_DAY)
        val secs = local.mod(SECONDS_PER_DAY)
        val z = days + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
        return Civil(year, month, day, (secs / 3_600).toInt(), (secs % 3_600 / 60).toInt())
    }

    fun hour(at: Instant): Int = civil(at).hour

    /** `14:05` */
    fun clock(at: Instant): String = civil(at).let { "${two(it.hour)}:${two(it.minute)}" }

    /** `2026-11-22 14:05` */
    fun stamp(at: Instant): String = civil(at).let { "${it.year}-${two(it.month)}-${two(it.day)} ${two(it.hour)}:${two(it.minute)}" }

    /** True when [a] and [b] fall on the same local day. */
    fun sameDay(a: Instant, b: Instant): Boolean {
        val x = civil(a)
        val y = civil(b)
        return x.year == y.year && x.month == y.month && x.day == y.day
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private companion object {
        const val SECONDS_PER_DAY = 86_400L
    }
}
