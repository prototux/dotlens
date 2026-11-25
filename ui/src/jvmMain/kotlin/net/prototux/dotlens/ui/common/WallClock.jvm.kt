package net.prototux.nothingeven.ui.common

import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.time.Instant

actual fun wallClock(at: Instant): WallClock {
    val local = java.time.Instant.ofEpochMilli(at.toEpochMilliseconds()).atZone(ZoneId.systemDefault())
    return WallClock(local.hour, local.minute, local.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), local.dayOfMonth, local.monthValue, local.second)
}
