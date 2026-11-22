package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.model.WeatherLocation
import net.prototux.nothingeven.ui.providers.ProviderKinds
import net.prototux.nothingeven.ui.providers.ProvidersModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProvidersModelTest {
    private val llm = ProviderRef("llm", "openai")
    private val key = SecretRef(llm, "api_key")

    @Test
    fun oneFormPerKindFromTheSchemaWithEvenCloudHiddenWhileOff() = runTest {
        val model = ProvidersModel(FakeGraph(), backgroundScope)
        runCurrent()
        val forms = model.state.value.forms
        assertEquals(listOf("llm", "weather"), forms.map { it.kind })

        val llmForm = forms.first()
        assertEquals(listOf("openai"), llmForm.options.map { it.id }, "the Even-cloud implementation is hidden")
        assertEquals(listOf("base_url", "model", "temperature", "api_key"), llmForm.fields.map { it.key })
        assertEquals("small", llmForm.fields.single { it.key == "model" }.placeholder)
        assertTrue(llmForm.fields.single { it.key == "api_key" }.secret)
        assertEquals(listOf("Server is required"), llmForm.problems)
    }

    @Test
    fun problemsShowOnlyOnceTheFormWasTouchedAndTheD44KindsAreAlwaysListed() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.forms.first().touched, "a fresh form: no red text yet")
        assertEquals(ProviderKinds.ALWAYS_LISTED, model.state.value.missing, "kinds the fake registry lacks still get a card")

        model.edit(llm, "model", "big")
        runCurrent()
        assertTrue(model.state.value.forms.first().touched)
        model.discard(llm)
        graph.settings.settings.value = AppSettings().copy(
            providers = AppSettings().providers.withValues(llm, mapOf("model" to SettingValue.Text("big"))),
        )
        runCurrent()
        assertTrue(model.state.value.forms.first().touched, "saved before")
    }

    @Test
    fun theDashboardPicksAndOwnsTheWeatherLocation() = runTest {
        val model = ProvidersModel(FakeGraph(), backgroundScope)
        runCurrent()
        val weather = model.state.value.forms.single { it.kind == "weather" }
        assertTrue(weather.pickedOnDashboard)
        assertEquals("open_meteo", weather.selected?.id, "the widget's default provider")
        assertTrue(weather.dashboardOwned)
        assertEquals(listOf("base_url"), weather.fields.map { it.key }, "latitude, longitude and place name are the Dashboard's")
        assertEquals(listOf("Latitude is required", "Longitude is required"), weather.problems)
    }

    @Test
    fun secretsGoToTheSecretStoreAndNeverIntoTheSettings() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        model.edit(llm, "base_url", "https://llm.example/v1")
        model.edit(llm, "api_key", "  sk-123  ")
        runCurrent()
        assertTrue(model.state.value.forms.first().edited)

        model.save(llm)
        runCurrent()

        assertEquals(mapOf("base_url" to SettingValue.Text("https://llm.example/v1")), graph.settings.settings.value.providers.values(llm))
        assertEquals<List<Pair<SecretRef, String?>>>(listOf(key to "sk-123"), graph.providers.secretWrites)
        val field = model.state.value.forms.first().fields.single { it.key == "api_key" }
        assertEquals("", field.text, "the stored value is never shown")
        assertTrue(field.secretStored)
        assertFalse(model.state.value.forms.first().edited)
        assertEquals(Outcome.Ok("Saved"), model.state.value.actions.last?.outcome)
    }

    @Test
    fun aRefusedSecretKeepsItsDraftAndSaysSo() = runTest {
        val graph = FakeGraph()
        graph.providers.refuseSecrets = true
        val model = ProvidersModel(graph, backgroundScope)
        model.edit(llm, "base_url", "https://llm.example/v1")
        model.edit(llm, "api_key", "sk-123")
        model.save(llm)
        runCurrent()

        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        val form = model.state.value.forms.first()
        assertEquals("sk-123", form.fields.single { it.key == "api_key" }.text, "kept so the user can retry")
        assertEquals("https://llm.example/v1", form.fields.single { it.key == "base_url" }.text, "the rest was saved")
    }

    @Test
    fun aFieldThatDoesNotParseBlocksSaveAndTest() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        model.edit(llm, "base_url", "https://llm.example/v1")
        model.edit(llm, "temperature", "warm")
        runCurrent()
        assertEquals("Temperature must be a number", model.state.value.forms.first().fields.single { it.key == "temperature" }.error)

        model.save(llm)
        model.test(llm)
        runCurrent()
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)
        assertEquals(AppSettings().providers, graph.settings.settings.value.providers)
        assertTrue(graph.providers.tested.isEmpty())
        assertTrue(model.state.value.forms.first().test.result is Outcome.Failed)
    }

    @Test
    fun aMissingRequiredFieldIsReportedWithoutARequest() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        model.test(llm)
        runCurrent()
        assertTrue(graph.providers.tested.isEmpty())
        assertEquals(Outcome.Failed("Server is required"), model.state.value.forms.first().test.result)
    }

    @Test
    fun testUsesWhatIsTypedWithoutSavingIt() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        model.edit(llm, "base_url", "http://llm.lan:8080/v1")
        model.edit(llm, "temperature", "0,5")
        model.edit(llm, "api_key", "sk-typed")
        runCurrent()
        assertNotNull(model.state.value.forms.first().fields.single { it.key == "base_url" }.warning, "cleartext warning (D9)")

        model.test(llm)
        runCurrent()
        val (ref, values, secrets) = graph.providers.tested.single()
        assertEquals(llm, ref)
        assertEquals(SettingValue.Text("http://llm.lan:8080/v1"), values["base_url"])
        assertEquals(SettingValue.Real(0.5), values["temperature"])
        assertEquals(mapOf("api_key" to "sk-typed"), secrets)
        assertEquals(Outcome.Ok("3 models"), model.state.value.forms.first().test.result)
        assertTrue(graph.settings.settings.value.providers.values.isEmpty(), "testing does not save")
        assertTrue(graph.providers.secretWrites.isEmpty())
    }

    @Test
    fun theWeatherTestGetsTheDashboardLocation() = runTest {
        val graph = FakeGraph()
        graph.settings.settings.value = AppSettings().let { it.copy(dashboard = it.dashboard.copy(weather = WeatherLocation(48.85, 2.35, "Paris"))) }
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        val weather = ProviderRef("weather", "open_meteo")
        assertTrue(model.state.value.forms.single { it.kind == "weather" }.problems.isEmpty())

        model.test(weather)
        runCurrent()
        val values = graph.providers.tested.single().second
        assertEquals(SettingValue.Real(48.85), values["latitude"])
        assertEquals(SettingValue.Text("Paris"), values["location_name"])
    }

    @Test
    fun anEvenCloudImplementationNeedsBothSwitches() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        model.select("llm", "even")
        runCurrent()
        assertNull(graph.settings.settings.value.providers.selected["llm"])

        graph.settings.settings.value = AppSettings().withEvenCloud(true).withFeature(Feature.EvenAi) { it.copy(evenCloud = true) }
        model.select("llm", "even")
        runCurrent()
        assertEquals("even", graph.settings.settings.value.providers.selected["llm"])
        assertEquals("even", model.state.value.forms.first().selected?.id)

        graph.settings.settings.value = graph.settings.settings.value.withEvenCloud(false)
        runCurrent()
        assertEquals("openai", model.state.value.forms.first().selected?.id, "falls back once Even cloud is off")
    }

    @Test
    fun removingASecretDeletesItFromTheStore() = runTest {
        val graph = FakeGraph()
        graph.providers.storedSecrets.value = setOf(key)
        val model = ProvidersModel(graph, backgroundScope)
        model.removeSecret(llm, "api_key")
        runCurrent()
        assertEquals<List<Pair<SecretRef, String?>>>(listOf(key to null), graph.providers.secretWrites)
        assertFalse(model.state.value.forms.first().fields.single { it.key == "api_key" }.secretStored)
    }

    @Test
    fun discardDropsTheDrafts() = runTest {
        val graph = FakeGraph()
        val model = ProvidersModel(graph, backgroundScope)
        model.edit(llm, "base_url", "https://x.example")
        model.discard(llm)
        runCurrent()
        assertFalse(model.state.value.forms.first().edited)
        assertEquals("", model.state.value.forms.first().fields.first().text)
    }
}
