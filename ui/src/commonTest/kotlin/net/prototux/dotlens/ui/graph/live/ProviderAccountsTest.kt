package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.util.encodeBase64
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.ProvidersConfig
import net.prototux.nothingeven.core.data.config.ProvidersMigration
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** D44 in the app graph: shared CalDAV accounts, their instances and the secrets a migration moved. */
class ProviderAccountsTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val http = Mock { req ->
        requests += req
        respond("", HttpStatusCode.Unauthorized)
    }
    private val secrets = Secrets()
    private val builder = ProviderBuilder(builtinProviders(), secrets, http)
    private val calendar = ProviderRef("calendar", "caldav")

    private fun config(vararg values: String, moves: List<String> = emptyList()) =
        AppConfig(providers = ProvidersConfig(values = values.toList(), secretMoves = moves))

    @Test
    fun theCalendarSignsInWithThePickedAccountAtItsCollection() = runTest {
        val c = config(
            "caldav_account.caldav-2.url=\"https://dav.lan/bob/\"",
            "caldav_account.caldav-2.username=\"bob\"",
            "calendar.caldav.account=\"caldav-2\"",
            "calendar.caldav.url=\"work/\"",
        )
        secrets.values["providers.caldav_account.caldav-2.password"] = "pw"
        val built = assertIs<ProviderBuild.Ok<*>>(builder.fromConfig(c, calendar, FeatureId("dashboard")))
        val provider = assertIs<CalendarProvider>(built.provider)
        (provider as ConnectionTest).testConnection()
        val req = requests.single()
        assertEquals("https://dav.lan/bob/work/", req.url.toString())
        assertEquals("Basic " + "bob:pw".encodeBase64(), req.headers[HttpHeaders.Authorization])
    }

    @Test
    fun withoutItsAccountTheCalendarSaysWhatIsMissing() = runTest {
        val missing = assertIs<ProviderBuild.Missing>(builder.fromConfig(config("calendar.caldav.url=\"work/\""), calendar, FeatureId("dashboard")))
        assertTrue("account" in missing.why, missing.why)
    }

    @Test
    fun aPasswordStillAtItsOldKeyIsUsedUntilItsMoveIsDone() = runTest {
        val c = config(
            "caldav_account.caldav.url=\"https://dav.lan/me/journal/\"",
            "caldav_account.caldav.username=\"me\"",
            moves = listOf("notes.caldav_password=providers.caldav_account.caldav.password"),
        )
        secrets.values["notes.caldav_password"] = "old-pw"
        val account = builder.account("caldav", FeatureId("notes"), c.savedProviders())
        assertEquals("old-pw", account?.login?.password)
        assertEquals("https://dav.lan/me/journal/", account?.at("")?.url)
        assertEquals("https://dav.lan/other/", account?.at("/other/")?.url)
    }

    @Test
    fun navigateServersAreReadFromTheirProviders() {
        val c = config("router.valhalla.base_url=\"http://valhalla.lan:8002\"", "map_tiles.raster.url=\"https://t.lan/{z}/{x}/{y}.png\"")
            .let { it.copy(providers = it.providers.copy(selected = listOf("router=valhalla"))) }
        val servers = c.navServers()
        assertEquals("valhalla", servers.routerId)
        assertEquals(SettingValue.Text("http://valhalla.lan:8002"), servers.router["base_url"])
        assertEquals(SettingValue.Text("https://t.lan/{z}/{x}/{y}.png"), servers.tiles["url"])
        assertEquals("http://valhalla.lan:8002", c.appsSettings().navigate.routerUrl)
        assertTrue("valhalla.lan" in c.netSettings().cleartextHosts)
    }

    @Test
    fun aSaveFromTheScreensKeepsThePendingSecretMoves() {
        val c = config(moves = listOf("notes.caldav_password=providers.caldav_account.caldav.password"))
        assertEquals(c.providers.secretMoves, c.withSettings(c.toSettings()).providers.secretMoves)
    }

    @Test
    fun theMigrationWritesToProvidersThisBuildHas() {
        val m = ProvidersMigration
        val built = builtinProviders().factories.map { it.kind.name to it.id }
        listOf(
            m.ACCOUNT_KIND to m.ACCOUNT_FACTORY, m.CALENDAR_KIND to m.CALENDAR_CALDAV, m.GEOCODER_KIND to m.GEOCODER_ID,
            m.ROUTER_KIND to m.DEFAULT_ROUTER, m.ROUTER_KIND to "valhalla", m.TILES_KIND to m.TILES_ID,
        ).forEach { assertTrue(it in built, "$it in $built") }
    }

    @Test
    fun theDebugBundleMasksTheSecretsOfFurtherInstances() {
        val c = config("caldav_account.caldav-2.url=\"https://dav.lan/bob/\"")
        assertEquals(
            listOf(SecretRef(ProviderRef("caldav_account", "caldav-2"), "password")),
            builtinProviders().instanceSecretRefs(c),
        )
    }

    private class Secrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = values[key]
        override suspend fun put(key: String, value: String) {
            values[key] = value
        }
        override suspend fun delete(key: String) {
            values.remove(key)
        }
    }

    private class Mock(private val handler: MockRequestHandler) : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine(handler)) { configure() }
    }
}
