package net.prototux.nothingeven.core.providers.calendar

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.time.Instant

/** An all-day event runs from local midnight to the next local midnight after its last day. */
data class CalendarEvent(
    val title: String,
    val start: Instant,
    val end: Instant?,
    val location: String?,
    val allDay: Boolean,
)

interface CalendarProvider : Provider {
    /** Events overlapping [from]..[until], sorted by start. */
    suspend fun events(from: Instant, until: Instant): ProviderResult<List<CalendarEvent>>

    companion object Kind : ProviderKind<CalendarProvider>("calendar")
}
