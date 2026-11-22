package net.prototux.nothingeven.core.providers.calendar

import io.ktor.client.HttpClient
import kotlinx.datetime.TimeZone
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.http.fetchText
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.map
import net.prototux.nothingeven.core.providers.mergeSources
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.settings.isHttpUrl
import kotlin.time.Instant

data class IcsConfig(val urls: List<String>)

/**
 * Events from ICS links (Nextcloud/CalDAV exports, published calendars), v1 `calendar.ics_urls`. A dead link
 * or unreadable events are reported as problems; the other calendars still show.
 */
class IcsCalendar(
    private val cfg: IcsConfig,
    private val http: HttpClient,
    private val localZone: () -> TimeZone,
) : CalendarProvider {
    override suspend fun events(from: Instant, until: Instant): ProviderResult<List<CalendarEvent>> {
        val parser = IcsParser(localZone())
        val perUrl = cfg.urls.map { url ->
            when (val r = http.fetchText(url)) {
                is ProviderResult.Failed -> r
                is ProviderResult.Ok -> {
                    val parsed = parser.parse(r.value, from, until)
                    val problems = if (parsed.skipped > 0) {
                        listOf(ProviderError.BadResponse("${redact(url)}: ${parsed.skipped} unreadable event(s) skipped"))
                    } else {
                        emptyList()
                    }
                    ProviderResult.Ok(parsed.events, problems)
                }
            }
        }
        return mergeSources(perUrl).map { events -> events.sortedBy { it.start } }
    }
}

/** [localZone] places floating times and all-day dates; it is read on every fetch so a travel zone change applies. */
class IcsCalendarFactory(
    private val localZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ProviderFactory<IcsConfig, CalendarProvider> {
    override val kind: ProviderKind<CalendarProvider> = CalendarProvider
    override val id = "ics"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(SettingField("ics_urls", SettingType.TextList, "ICS links", required = true)),
        checks = listOf(::urlsAreHttp),
    )

    override fun config(values: SettingValues) = IcsConfig(values.list("ics_urls"))

    override fun create(cfg: IcsConfig, http: HttpFactory): CalendarProvider =
        IcsCalendar(cfg, http.client(FeatureId("provider:calendar/$id")), localZone)

    private fun urlsAreHttp(v: SettingValues): SettingError? =
        v.list("ics_urls").firstOrNull { !isHttpUrl(it) }?.let { SettingError("ics_urls", "Not an http(s) URL: ${redact(it)}") }
}
