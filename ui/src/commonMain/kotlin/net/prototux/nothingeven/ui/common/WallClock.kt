package net.prototux.nothingeven.ui.common

import kotlin.time.Instant

/** A moment in the device's time zone, as the dashboard preview shows it. */
data class WallClock(val hour: Int, val minute: Int, val weekday: String, val day: Int, val month: Int) {
    val time: String get() = "${two(hour)}:${two(minute)}"
    val date: String get() = "$weekday ${two(day)}/${two(month)}"

    private fun two(v: Int) = v.toString().padStart(2, '0')
}

/** [at] in the device's time zone and language (java.time on both targets). */
expect fun wallClock(at: Instant): WallClock
