package net.prototux.dotlens.core.providers.calendar

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.util.encodeBase64
import kotlinx.datetime.TimeZone
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.net.HttpFactory
import net.prototux.dotlens.core.providers.BuildResult
import net.prototux.dotlens.core.providers.ConnectionTest
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderFactory
import net.prototux.dotlens.core.providers.ProviderKind
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.http.guarded
import net.prototux.dotlens.core.providers.http.httpError
import net.prototux.dotlens.core.providers.http.redact
import net.prototux.dotlens.core.providers.http.sameOrigin
import net.prototux.dotlens.core.providers.map
import net.prototux.dotlens.core.providers.mergeSources
import net.prototux.dotlens.core.providers.caldav.CalDavAccount
import net.prototux.dotlens.core.providers.caldav.CalDavAccountUser
import net.prototux.dotlens.core.providers.news.XmlException
import net.prototux.dotlens.core.providers.settings.SchemaResult
import net.prototux.dotlens.core.providers.settings.SettingError
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** [url] is one calendar's collection URL, or a calendar home that lists several. */
data class CalDavConfig(val url: String, val username: String?, val password: String?, val timeout: Duration) {
    // Never print the password (P4 review: the generated toString did).
    override fun toString(): String = "CalDavConfig(${redact(url)}, user=${username != null}, password=${if (password == null) "none" else "set"}, timeout=$timeout)"
}

/**
 * CalDAV over plain Ktor (PLAN §3: no library): `PROPFIND` (Depth 1) finds the calendars at [CalDavConfig.url],
 * a `REPORT calendar-query` per calendar fetches the events in the window, and the ICS parser expands them.
 * Principal discovery (`current-user-principal`, `calendar-home-set`) is not done: the user gives the calendar
 * or calendar-home URL that Nextcloud, Radicale and Baïkal show.
 */
class CalDavCalendar(
    private val cfg: CalDavConfig,
    private val http: HttpClient,
    private val localZone: () -> TimeZone,
) : CalendarProvider, ConnectionTest {
    private val host = redact(cfg.url)

    override suspend fun events(from: Instant, until: Instant): ProviderResult<List<CalendarEvent>> {
        val calendars = when (val r = calendars()) {
            is ProviderResult.Failed -> return r
            is ProviderResult.Ok -> r.value
        }
        val parser = IcsParser(localZone())
        val perCalendar = calendars.map { calendar -> query(calendar, from, until, parser) }
        return mergeSources(perCalendar).map { events -> events.sortedBy { it.start } }
    }

    override suspend fun testConnection(): ProviderResult<String> = calendars().map { found ->
        val names = found.map { it.name ?: it.href.trimEnd('/').substringAfterLast('/') }
        "$host: ${found.size} calendar(s): ${names.joinToString()}"
    }

    private suspend fun calendars(): ProviderResult<List<CalDavXml.Response>> = dav("PROPFIND", cfg.url, CalDavXml.PROPFIND) {
        val found = it.filter { r -> r.calendar }
        if (found.isEmpty()) {
            ProviderResult.Failed(ProviderError.BadResponse("$host: no calendar here; give the URL of a calendar or of a calendar home"))
        } else {
            ProviderResult.Ok(found)
        }
    }

    private suspend fun query(
        calendar: CalDavXml.Response,
        from: Instant,
        until: Instant,
        parser: IcsParser,
    ): ProviderResult<List<CalendarEvent>> {
        val url = resolve(calendar.href)
            ?: return ProviderResult.Failed(ProviderError.BadResponse("$host: named a calendar on another server; not followed (the login stays with $host)"))
        return dav("REPORT", url, CalDavXml.calendarQuery(from, until)) { responses -> read(calendar, responses, from, until, parser) }
    }

    private fun read(
        calendar: CalDavXml.Response,
        responses: List<CalDavXml.Response>,
        from: Instant,
        until: Instant,
        parser: IcsParser,
    ): ProviderResult<List<CalendarEvent>> {
        val parsed = responses.mapNotNull { it.data }.map { parser.parse(it, from, until) }
        val skipped = parsed.sumOf { it.skipped }
        val problems = if (skipped > 0) {
            listOf(ProviderError.BadResponse("${calendar.name ?: host}: $skipped unreadable event(s) skipped"))
        } else {
            emptyList()
        }
        return ProviderResult.Ok(parsed.flatMap { it.events }, problems)
    }

    /** One Depth-1 WebDAV request whose 207 answer [read] turns into a result. */
    private suspend fun <T> dav(
        method: String,
        url: String,
        body: String,
        read: (List<CalDavXml.Response>) -> ProviderResult<T>,
    ): ProviderResult<T> = guarded(host) {
        val response = http.request(url) {
            this.method = HttpMethod(method)
            header("Depth", "1")
            authorization()?.let { header(HttpHeaders.Authorization, it) }
            timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
            setBody(TextContent(body, ContentType.parse(CalDavXml.CONTENT_TYPE)))
        }
        if (!response.status.isSuccess()) return@guarded response.httpError()
        try {
            read(CalDavXml.multistatus(response.bodyAsText()))
        } catch (e: XmlException) {
            ProviderResult.Failed(ProviderError.BadResponse("$host: unreadable $method answer"))
        }
    }

    private fun authorization(): String? {
        val user = cfg.username ?: return null
        return "Basic " + "$user:${cfg.password.orEmpty()}".encodeBase64()
    }

    /** Hrefs are usually absolute paths on the same server; null for one on another server, which must not get the login. */
    private fun resolve(href: String): String? {
        if (href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true)) {
            return href.takeIf { sameOrigin(cfg.url, it) }
        }
        val afterScheme = cfg.url.indexOf("://") + 3
        val origin = cfg.url.indexOf('/', afterScheme).let { if (it < 0) cfg.url else cfg.url.substring(0, it) }
        return if (href.startsWith("/")) origin + href else cfg.url.trimEnd('/') + "/" + href
    }
}

/**
 * The Calendar's CalDAV provider. It signs in with a CalDAV account (D44: `account`, a `caldav_account` id) and
 * reads `url` (a calendar or a calendar home; empty: the account's URL). [localZone] places floating times and
 * all-day dates (as for ICS links).
 */
class CalDavCalendarFactory(
    private val localZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ProviderFactory<CalDavConfig, CalendarProvider>, CalDavAccountUser<CalendarProvider> {
    override val kind: ProviderKind<CalendarProvider> = CalendarProvider
    override val id = "caldav"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                CalDavAccountUser.ACCOUNT, SettingType.Text, "CalDAV account",
                help = "The account set up under CalDAV accounts; empty: the first",
            ),
            SettingField(
                "url", SettingType.Text, "Calendar",
                help = "A calendar or calendar-home URL, or a path on the account's server; empty: the account's URL",
            ),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(30.0), range = 1.0..300.0),
        ),
    )

    /** Without its account's login: only for [create] after [build] with a login. */
    override fun config(values: SettingValues) = CalDavConfig(
        url = values.textOrNull("url").orEmpty().trim(),
        username = null,
        password = null,
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: CalDavConfig, http: HttpFactory): CalendarProvider =
        CalDavCalendar(cfg, http.client(FeatureId("provider:calendar/$id")) { install(HttpTimeout) }, localZone)

    /** Built without an account, it is incomplete: the app graph builds it with [build] and the picked account. */
    override fun build(raw: Map<String, SettingValue>, http: HttpFactory): BuildResult<CalendarProvider> = build(raw, null, http)

    override fun build(raw: Map<String, SettingValue>, login: CalDavAccount?, http: HttpFactory): BuildResult<CalendarProvider> {
        val values = when (val r = schema.resolve(raw)) {
            is SchemaResult.Invalid -> return BuildResult.Invalid(r.errors)
            is SchemaResult.Valid -> r.values
        }
        if (login == null) {
            return BuildResult.Invalid(listOf(SettingError(CalDavAccountUser.ACCOUNT, "a CalDAV account set up in Providers")))
        }
        val dav = login.at(values.textOrNull("url").orEmpty())
        return BuildResult.Built(create(CalDavConfig(dav.url, dav.username, dav.password, values.real("timeout").seconds), http))
    }
}
