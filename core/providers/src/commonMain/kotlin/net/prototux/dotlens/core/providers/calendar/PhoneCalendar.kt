package net.prototux.nothingeven.core.providers.calendar

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/**
 * The phone's own calendars, implemented by :platform:android over `CalendarContract.Instances` (which already
 * expands recurrences). It may throw, e.g. a `SecurityException` when the permission was revoked.
 */
fun interface PhoneCalendarSource {
    suspend fun events(from: Instant, until: Instant): List<CalendarEvent>
}

class PhoneCalendar(private val source: PhoneCalendarSource) : CalendarProvider {
    override suspend fun events(from: Instant, until: Instant): ProviderResult<List<CalendarEvent>> = try {
        ProviderResult.Ok(source.events(from, until).sortedBy { it.start })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProviderResult.Failed(ProviderError.Source("phone calendar: ${e.message ?: e::class.simpleName}"))
    }
}

/** Registered only where a [PhoneCalendarSource] exists (Android). No settings, no network. */
class PhoneCalendarFactory(private val source: PhoneCalendarSource) : ProviderFactory<Unit, CalendarProvider> {
    override val kind: ProviderKind<CalendarProvider> = CalendarProvider
    override val id = "phone"
    override val evenCloud = false
    override val schema = SettingsSchema.Empty

    override fun config(values: SettingValues) = Unit
    override fun create(cfg: Unit, http: HttpFactory): CalendarProvider = PhoneCalendar(source)
}
