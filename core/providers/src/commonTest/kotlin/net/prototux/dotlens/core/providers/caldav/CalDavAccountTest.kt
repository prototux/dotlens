package net.prototux.dotlens.core.providers.caldav

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.providers.BuildResult
import net.prototux.dotlens.core.providers.MockHttp
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderInstances
import net.prototux.dotlens.core.providers.builtinProviders
import net.prototux.dotlens.core.providers.calendar.CalDavCalendarFactory
import net.prototux.dotlens.core.providers.calendar.CalendarProvider
import net.prototux.dotlens.core.providers.failed
import net.prototux.dotlens.core.providers.ok
import net.prototux.dotlens.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** One CalDAV sign-in for Calendar, Notes and QuickList (D44). */
class CalDavAccountTest {
    private val values = mapOf(
        "url" to SettingValue.Text("https://dav.lan/remote.php/dav/"),
        "username" to SettingValue.Text("me"),
        "password" to SettingValue.Text("app-pass"),
    )

    private fun account(http: MockHttp): CalDavAccount =
        assertIs<BuildResult.Built<CalDavAccount>>(CalDavAccountFactory.build(values, http)).provider

    @Test
    fun eachAppGetsTheLoginAtItsOwnCollection() {
        val a = account(MockHttp { error("no request") })
        assertEquals("https://dav.lan/remote.php/dav/", a.at("").url, "empty: the account URL")
        assertEquals("https://dav.lan/remote.php/dav/calendars/me/tasks/", a.at("calendars/me/tasks/").url)
        assertEquals("https://dav.lan/other/journal/", a.at("/other/journal/").url)
        assertEquals("https://elsewhere.lan/j/", a.at("https://elsewhere.lan/j/").url)
        for (other in listOf("https://elsewhere.lan/j/", "http://dav.lan/j/", "https://dav.lan:8443/j/", "https://dav.lan@elsewhere.lan/j/")) {
            assertEquals(null to null, a.at(other).let { it.username to it.password }, "$other must not get the login")
        }
        assertEquals("app-pass", a.at("https://DAV.lan/j/").password, "the same server, written out")
        assertEquals("me", a.at("x/").username)
        assertEquals("app-pass", a.at("x/").password)
        assertTrue("app-pass" !in a.login.toString())
    }

    @Test
    fun theTestSignsInWithOnePropfind() = runTest {
        val http = MockHttp { req ->
            if (req.headers[HttpHeaders.Authorization] == null) return@MockHttp respond("", HttpStatusCode.Unauthorized)
            respond(
                """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/remote.php/dav/</d:href></d:response></d:multistatus>""",
                HttpStatusCode.MultiStatus,
                headersOf(HttpHeaders.ContentType, "application/xml"),
            )
        }
        assertEquals("https://dav.lan: signed in as me", account(http).testConnection().ok().value)
        assertEquals("PROPFIND", http.requests.single().method.value)
        assertEquals("0", http.requests.single().headers["Depth"])

        val anonymous = assertIs<BuildResult.Built<CalDavAccount>>(CalDavAccountFactory.build(values - "username", http)).provider
        assertEquals(401, assertIs<ProviderError.Http>(anonymous.testConnection().failed()).status)
    }

    @Test
    fun theCalendarNeedsAnAccountAndUsesItsLogin() {
        val http = MockHttp { error("no request") }
        val factory = CalDavCalendarFactory()
        val raw = mapOf("url" to SettingValue.Text("calendars/me/"))
        assertTrue(assertIs<BuildResult.Invalid>(factory.build(raw, http)).errors.any { it.key == CalDavAccountUser.ACCOUNT })
        assertIs<BuildResult.Built<CalendarProvider>>(factory.build(raw, account(http), http))
        assertEquals("caldav-2", CalDavAccountUser.accountId(mapOf("account" to SettingValue.Text(" caldav-2 "))))
        assertEquals(CalDavAccount.DEFAULT_ID, CalDavAccountUser.accountId(emptyMap()))
    }

    @Test
    fun furtherAccountsAreInstancesOfTheOneFactory() {
        val registry = builtinProviders()
        assertSame(CalDavAccountFactory, registry.find(CalDavAccount, "caldav-2", evenCloudEnabled = false))
        assertEquals("caldav", ProviderInstances.factoryId("caldav-3"))
        assertEquals("caldav-2", ProviderInstances.next("caldav", listOf("caldav")))
        assertEquals("caldav", ProviderInstances.next("caldav", emptyList()))
    }
}
