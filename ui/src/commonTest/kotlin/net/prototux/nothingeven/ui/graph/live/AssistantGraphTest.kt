package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.config.EvenAiConfig
import net.prototux.nothingeven.core.data.config.NetworkConfig
import kotlin.test.assertNull
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.AskEvent
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AssistantBackendId
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.model.SuggestionSource
import net.prototux.nothingeven.ui.model.WeatherLocation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The P4 settings mapping (D25) and the graph pieces behind the Even AI and Providers screens. */
class AssistantGraphTest {
    private val llm = ProviderRef("llm", "openai")

    @Test
    fun providerFieldsWithATypedHomeLiveInTheirSectionAndTheRestInProviders() {
        val s = AppConfig().toSettings()
        val edited = s.copy(
            providers = s.providers.withSelected("translate", "libretranslate").withValues(
                llm,
                mapOf(
                    "base_url" to SettingValue.Text("http://llm.lan:8080/v1"),
                    "model" to SettingValue.Text("qwen3"),
                    "temperature" to SettingValue.Real(1.0),
                    "max_tokens" to SettingValue.Integer(800),
                ),
            ),
            evenAi = s.evenAi.copy(backend = AssistantBackendId.Lapin, autoExitSeconds = 60, searchEngineUrl = "https://search.lan/?q={q}")
                .withSource(SuggestionSource.Notifications, true),
            dashboard = s.dashboard.copy(weather = WeatherLocation(45.76, 4.84, "Lyon"), stockSymbols = listOf("AAPL")),
        )
        val c = AppConfig().withSettings(edited)

        assertEquals(EndpointConfig("http://llm.lan:8080/v1", "qwen3"), c.llm)
        assertEquals(listOf("llm.openai.max_tokens=800", "llm.openai.temperature=1.0"), c.providers.values)
        assertEquals(listOf("translate=libretranslate"), c.providers.selected)
        assertEquals("lapin", c.evenAi.backend)
        assertEquals(EvenAiConfig.SOURCES.toList(), c.evenAi.suggestionSources)
        assertEquals(45.76 to 4.84, c.weather.lat to c.weather.lon)
        assertEquals(listOf("AAPL"), c.stocks.symbols)
        // And back: every value keeps its type.
        val back = c.toSettings()
        assertEquals(edited.providers.values(llm), back.providers.values(llm))
        assertEquals(edited.evenAi, back.evenAi)
        assertEquals(edited.dashboard.weather, back.dashboard.weather)
        assertTrue("llm.lan" in c.netSettings().cleartextHosts, "a typed http:// provider URL is a user-listed host (D9)")
    }

    @Test
    fun anEditOnEitherTheEndpointsCardOrTheProvidersScreenWins() {
        val before = AppConfig(llm = EndpointConfig("https://old.example/v1", "m1"))
        val s = before.toSettings()
        val viaEndpoints = s.copy(endpoints = s.endpoints + (EndpointKind.Llm to Endpoint(EndpointKind.Llm, "https://new.example/v1", "m1")))
        assertEquals("https://new.example/v1", before.withSettings(viaEndpoints).llm.baseUrl)
        val viaProviders = s.copy(providers = s.providers.withValues(llm, s.providers.values(llm) + ("base_url" to SettingValue.Text("https://other.example/v1"))))
        assertEquals("https://other.example/v1", before.withSettings(viaProviders).llm.baseUrl)
    }

    @Test
    fun secretsKeepV1NamesForSectionKeysAndAreNamespacedOtherwise() {
        assertEquals("llm.api_key", secretKey(SecretRef(llm, "api_key")))
        assertEquals("weather.api_key", secretKey(SecretRef(ProviderRef("weather", "openweather"), "api_key")))
        assertEquals("providers.calendar.caldav.password", secretKey(SecretRef(ProviderRef("calendar", "caldav"), "password")))
    }

    @Test
    fun theProviderTestUsesTypedSecretsAndTheStoredOnesAndNeverKeepsTypedOnes() = runTest {
        val secrets = MapSecrets()
        var auth: String? = null
        val http = MockFactory { request ->
            auth = request.headers[HttpHeaders.Authorization]
            respond("""{"data":[{"id":"qwen3"},{"id":"llama"}]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        val builder = ProviderBuilder(builtinProviders(secrets = secrets), secrets, http)
        val config = LiveProviderConfig(builder, secrets) { FeatureId("even_ai") }
        val values = mapOf("base_url" to SettingValue.Text("https://llm.example/v1"), "model" to SettingValue.Text("qwen3"))

        assertIs<Outcome.Ok>(config.test(llm, values, mapOf("api_key" to "typed")))
        assertEquals("Bearer typed", auth)
        assertTrue(secrets.values.isEmpty(), "a typed secret is only used for the test")

        assertEquals(Outcome.Ok(), config.setSecret(SecretRef(llm, "api_key"), "stored"))
        assertEquals(mapOf("llm.api_key" to "stored"), secrets.values)
        assertEquals(setOf(SecretRef(llm, "api_key")), config.storedSecrets.value)
        config.test(llm, values, emptyMap())
        assertEquals("Bearer stored", auth)

        config.setSecret(SecretRef(llm, "api_key"), null)
        config.refresh()
        assertTrue(config.storedSecrets.value.isEmpty())
        builder.close()
    }

    @Test
    fun thePolicyRefusalNamesOfflineModeEvenHostsAndPlainHttpWithoutAnyLookup() {
        val secrets = MapSecrets()
        val builder = ProviderBuilder(builtinProviders(secrets = secrets), secrets, MockFactory { error("no request") })
        var config = AppConfig()
        val live = LiveProviderConfig(builder, secrets, { config }) { FeatureId("even_ai") }
        fun url(u: String) = mapOf("base_url" to SettingValue.Text(u))

        assertNull(live.policyRefusal(llm, url("https://llm.example/v1")))
        assertEquals("api.evenrealities.com is an Even server and the Even cloud is closed to this feature", live.policyRefusal(llm, url("https://api.evenrealities.com/v1")))
        assertEquals(
            "llm.example is reached over plain HTTP and is not allowed yet: Allow it on the field or in Settings > Network",
            live.policyRefusal(llm, url("http://llm.example/v1")),
        )
        // An IP literal is not reverse-resolved here (cheap: it runs on every screen update).
        assertNull(live.policyRefusal(llm, url("https://192.0.2.7/v1")))

        // A saved http:// URL is user-listed (D9), so its host may be reached in clear.
        config = AppConfig(llm = EndpointConfig("http://127.0.0.1:8080/v1", "m"), network = NetworkConfig(offline = true))
        assertEquals("offline mode is on", live.policyRefusal(llm, url("https://llm.example/v1")))
        assertNull(live.policyRefusal(llm, url("http://127.0.0.1:8080/v1")), "loopback stays reachable offline")
        assertEquals("offline mode is on", live.policyRefusal(llm, emptyMap()), "a default host is remote")
        builder.close()
    }

    @Test
    fun aTypedQuestionWithoutGlassesStreamsFromTheConfiguredModel() = runTest {
        val secrets = MapSecrets()
        val http = MockFactory { request ->
            val body = request.body.toByteArray().decodeToString()
            check("\"stream\":true" in body) { body }
            respond(
                "data: {\"choices\":[{\"delta\":{\"content\":\"Eight \"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"o'clock.\"}}]}\n\ndata: [DONE]\n\n",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
            )
        }
        val builder = ProviderBuilder(builtinProviders(secrets = secrets), secrets, http)
        val config = MutableStateFlow(AppConfig(llm = EndpointConfig("https://llm.example/v1", "qwen3")))
        val providers = AssistantProviders(config, builder, backgroundScope)
        val history = MemoryHistoryStore()
        val deps = EvenAiDeps(history = history, services = { providers.services() })
        val assistant = LiveAssistant(config, providers, deps, FakeAiHistory(), { null }, backgroundScope)

        val events = assistant.ask("What time is it?").toList()
        assertEquals(listOf(AskEvent.Reply("Eight "), AskEvent.Reply("o'clock."), AskEvent.Done(Outcome.Ok("here only: glasses off"))), events)
        assertEquals("Eight o'clock.", history.turns(history.sessions(limit = 1).single().id).single().answer)
        builder.close()
    }

    private class MapSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override suspend fun get(key: String): String? = values[key]
        override suspend fun put(key: String, value: String) {
            values[key] = value
        }
        override suspend fun delete(key: String) {
            values.remove(key)
        }
    }

    private class MockFactory(private val handler: io.ktor.client.engine.mock.MockRequestHandler) : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine(handler)) { configure() }
    }

    private class FakeAiHistory : net.prototux.nothingeven.ui.graph.AiHistory {
        override fun sessions(query: String, limit: Int) = kotlinx.coroutines.flow.flowOf(emptyList<net.prototux.nothingeven.ui.graph.AiSessionSummary>())
        override suspend fun turns(session: Long) = emptyList<net.prototux.nothingeven.ui.graph.AiTurnEntry>()
        override suspend fun delete(session: Long): Outcome = Outcome.Ok()
    }
}
