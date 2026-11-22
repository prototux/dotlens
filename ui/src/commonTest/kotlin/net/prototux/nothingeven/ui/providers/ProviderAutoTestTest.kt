package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeLlm
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderAutoTestTest {
    @Test
    fun aConfiguredProviderGoesFromUntestedThroughTestingToOk() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        graph.providers.held = true
        val model = ProvidersModel(graph, backgroundScope, clock = FixedClock)
        runCurrent()
        assertEquals(ProviderStatus(ProviderHealth.Untested, StatusRules.NOT_TESTED_YET), model.status("llm"))
        assertEquals(ProviderHealth.NotConfigured, model.status("weather").health, "no location yet")

        model.opened()
        runCurrent()
        assertEquals(ProviderHealth.Testing, model.status("llm").health)

        graph.providers.release(Outcome.Ok("3 models"))
        runCurrent()
        assertEquals(ProviderStatus(ProviderHealth.Ok, "3 models", NOW), model.status("llm"))
        assertEquals(listOf(LLM), graph.providers.tested, "only the configured provider")
        assertNull(model.state.value.actions.last, "an automatic test leaves no notice")
    }

    @Test
    fun aFailedTestKeepsItsPlainReason() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        graph.providers.answer = Outcome.Failed("Connection refused by llm.example")
        val model = ProvidersModel(graph, backgroundScope, clock = FixedClock)
        model.opened()
        runCurrent()
        assertEquals(ProviderStatus(ProviderHealth.Failed, "Connection refused by llm.example", NOW), model.status("llm"))
        val text = statusText(model.status("llm"), NOW)
        assertTrue(text.startsWith("Connection test failed at ") && text.endsWith(": Connection refused by llm.example"), text)
    }

    @Test
    fun aTestWithNoAnswerFailsAfterTheTimeout() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        graph.providers.held = true
        val model = ProvidersModel(graph, backgroundScope, clock = FixedClock)
        model.opened()
        advanceTimeBy(AutoTest.TIMEOUT + 1.seconds)
        runCurrent()
        assertEquals(ProviderStatus(ProviderHealth.Failed, "No answer within 15 s", NOW), model.status("llm"))
    }

    @Test
    fun theScreenTestsOncePerVisit() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        val model = ProvidersModel(graph, backgroundScope)
        model.opened()
        model.opened()
        runCurrent()
        assertEquals(1, graph.providers.tested.size, "a second call in the same visit does nothing")

        model.closed()
        model.opened()
        runCurrent()
        assertEquals(2, graph.providers.tested.size, "the next visit tests again")
    }

    @Test
    fun aSaveTestsTheSavedProvider() = runTest {
        val graph = StatusGraph()
        val model = ProvidersModel(graph, backgroundScope, clock = FixedClock)
        model.edit(LLM, "base_url", "https://llm.example/v1")
        model.save(LLM)
        runCurrent()
        assertEquals(listOf(LLM), graph.providers.tested)
        assertEquals(ProviderHealth.Ok, model.status("llm").health)
    }

    @Test
    fun unsavedChangesAreNotTestedAndAnEditDropsAStaleResult() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        graph.providers.held = true
        val model = ProvidersModel(graph, backgroundScope)
        model.opened()
        runCurrent()
        model.edit(LLM, "model", "big")
        graph.providers.release(Outcome.Ok("3 models"))
        runCurrent()
        assertEquals(ProviderStatus(ProviderHealth.Untested, StatusRules.UNSAVED), model.status("llm"), "the result was for the old values")

        model.closed()
        model.opened()
        runCurrent()
        assertEquals(1, graph.providers.tested.size, "a form with a draft is not tested on its own")
    }

    @Test
    fun anEvenCloudProviderOrAnEvenHostIsNeverTestedAutomatically() = runTest {
        val cloudOn = AppSettings().withEvenCloud(true).withFeature(Feature.EvenAi) { it.copy(evenCloud = true) }
        val graph = StatusGraph().saved(cloudOn.copy(providers = cloudOn.withServer(EVEN_LLM).providers.withSelected("llm", "even")))
        val model = ProvidersModel(graph, backgroundScope)
        model.opened()
        runCurrent()
        assertTrue(graph.providers.tested.isEmpty())
        assertEquals(ProviderStatus(ProviderHealth.Untested, AutoTest.EVEN_SERVERS), model.status("llm"))

        model.test(EVEN_LLM)
        runCurrent()
        assertEquals(listOf(EVEN_LLM), graph.providers.tested, "the button still tests it")

        val own = StatusGraph().saved(AppSettings().withServer(url = "https://api.evenrealities.com/v1"))
        ProvidersModel(own, backgroundScope).opened()
        runCurrent()
        assertTrue(own.providers.tested.isEmpty(), "an Even host typed into an own-server provider")
    }

    @Test
    fun aProviderTheNetworkPolicyRefusesIsNotTested() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        graph.providers.refusal = "offline mode is on"
        val model = ProvidersModel(graph, backgroundScope)
        model.opened()
        runCurrent()
        assertTrue(graph.providers.tested.isEmpty())
        assertEquals("Not tested automatically: offline mode is on", model.status("llm").detail)
    }

    @Test
    fun aKindWithOnlyEvenCloudImplementationsIsBlockedWhileTheSwitchIsOff() = runTest {
        val graph = StatusGraph(GatedConfig(listOf(FakeLlm.factory("even", cloud = true))))
        val model = ProvidersModel(graph, backgroundScope)
        model.opened()
        runCurrent()
        val status = model.status("llm")
        assertEquals(ProviderHealth.Blocked, status.health)
        assertTrue(status.detail.orEmpty().contains("Even AI"), status.detail)
        assertTrue(graph.providers.tested.isEmpty())
    }
}
