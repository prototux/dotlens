package net.prototux.nothingeven.ui.common

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A moment in the device's time zone, as the dashboard preview shows it. */
data class WallClock(val hour: Int, val minute: Int, val weekday: String, val day: Int, val month: Int, val second: Int = 0) {
    val time: String get() = "${two(hour)}:${two(minute)}"
    val timeWithSeconds: String get() = "$time:${two(second)}"
    val date: String get() = "$weekday ${two(day)}/${two(month)}"

    private fun two(v: Int) = v.toString().padStart(2, '0')
}

/** [at] in the device's time zone and language (java.time on both targets). */
expect fun wallClock(at: Instant): WallClock

/**
 * [at] as people read it, in the device's time zone: "14:05" when it is on [now]'s day, else "Tue 03/11 14:05".
 * The screens never show raw ISO instants.
 */
fun localTime(at: Instant, now: Instant): String {
    val c = wallClock(at)
    val n = wallClock(now)
    val sameDay = c.day == n.day && c.month == n.month && (now - at).absoluteValue < 1.days
    return if (sameDay) c.time else "${c.date} ${c.time}"
}
