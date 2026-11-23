package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.NetworkConfig
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.netSettings
import net.prototux.nothingeven.ui.graph.live.toSettings
import net.prototux.nothingeven.ui.graph.live.withSettings
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Cleartext
import net.prototux.nothingeven.ui.model.CleartextHost
import net.prototux.nothingeven.ui.model.CleartextState
import net.prototux.nothingeven.ui.model.NetworkSettings
import net.prototux.nothingeven.ui.model.cleartextHosts
import net.prototux.nothingeven.ui.model.cleartextState
import net.prototux.nothingeven.ui.settings.SettingsModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D52: plain HTTP is explicit on the provider fields and in Settings > Network, and never a dead end. */
@OptIn(ExperimentalCoroutinesApi::class)
class CleartextAllowTest {
    @Test
    fun hostsAreReadFromHttpAndWsUrlsOnly() {
        assertEquals("nas.lan", Cleartext.hostOf("http://NAS.lan:8080/v1"))
        assertEquals("fd00::2", Cleartext.hostOf("ws://user@[fd00::2]:9000/ws"))
        assertNull(Cleartext.hostOf("https://nas.lan/v1"))
        assertNull(Cleartext.hostOf("nas.lan"))
    }

    @Test
    fun aListedHostMustBeABareHostNameOrAddress() {
        assertNull(Cleartext.problem("nas.lan"))
        assertNull(Cleartext.problem("192.168.1.20"))
        assertNull(Cleartext.problem("fd00::2"))
        assertNotNull(Cleartext.problem(""))
        assertNotNull(Cleartext.problem("http://nas.lan"))
        assertNotNull(Cleartext.problem("nas.lan/v1"))
        assertNotNull(Cleartext.problem("nas lan"))
    }

    @Test
    fun aFieldSaysWhichRuleAllowsItsHost() {
        val entered = AppSettings().withServer(url = "http://llm.lan/v1")
        assertEquals(CleartextState.Entered, entered.cleartextState("llm.lan", saved = true))
        assertEquals(CleartextState.Unsaved, AppSettings().cleartextState("llm.lan", saved = false))
        assertEquals(CleartextState.NotAllowed, AppSettings().cleartextState("llm.lan", saved = true))
        val listed = AppSettings(network = NetworkSettings(listOf("LLM.lan")))
        assertEquals(CleartextState.Listed, listed.cleartextState("llm.lan", saved = false), "the list wins, any case")
    }

    @Test
    fun settingsNetworkListsEnteredAndListedHostsOnce() {
        val s = AppSettings(network = NetworkSettings(listOf("nas.lan", "llm.lan"))).withServer(url = "http://llm.lan/v1")
        assertEquals(
            listOf(CleartextHost("llm.lan", listed = true, entered = true), CleartextHost("nas.lan", listed = true, entered = false)),
            s.cleartextHosts(),
        )
    }

    @Test
    fun theListRoundTripsThroughConfigAndReachesTheNetPolicy() {
        val config = AppConfig(network = NetworkConfig(cleartextHosts = listOf("nas.lan"), offline = true))
        val s = config.toSettings()
        assertEquals(listOf("nas.lan"), s.network.cleartextHosts)
        val back = config.withSettings(s.copy(network = s.network.withHost("printer.lan")))
        assertEquals(listOf("nas.lan", "printer.lan"), back.network.cleartextHosts)
        assertTrue(back.network.offline, "offline mode is kept")
        assertTrue("printer.lan" in back.netSettings().cleartextHosts)
    }

    @Test
    fun aDraftHttpUrlIsMarkedAndAllowedOnceSaved() = runTest {
        val graph = StatusGraph()
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        model.edit(LLM, "base_url", "http://llm.lan/v1")
        runCurrent()
        assertEquals(FieldCleartext("llm.lan", CleartextState.Unsaved), baseUrl(model).cleartext)
        model.save(LLM)
        runCurrent()
        assertEquals(CleartextState.Entered, baseUrl(model).cleartext?.state)
    }

    @Test
    fun aTestRefusedForPlainHttpOffersAllowWhichListsTheHost() = runTest {
        val graph = StatusGraph()
        graph.providers.answer = Outcome.Failed("models: blocked by the network policy (BlockedCleartext)")
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        model.edit(LLM, "base_url", "http://llm.lan/v1")
        model.test(LLM)
        runCurrent()
        val form = model.state.value.forms.single { it.kind == "llm" }
        assertEquals("llm.lan", form.blockedHost)

        model.allowCleartext("llm.lan")
        runCurrent()
        assertEquals(listOf("llm.lan"), graph.base.settings.settings.value.network.cleartextHosts)
        val after = model.state.value.forms.single { it.kind == "llm" }
        assertNull(after.blockedHost, "the refused result is cleared")
        assertEquals(CleartextState.Listed, baseUrl(model).cleartext?.state)

        model.removeCleartext("llm.lan")
        runCurrent()
        assertEquals(emptyList(), graph.base.settings.settings.value.network.cleartextHosts)
    }

    @Test
    fun anOtherFailureOffersNoAllow() = runTest {
        val graph = StatusGraph()
        graph.providers.answer = Outcome.Failed("Connection refused by llm.lan")
        val model = ProvidersModel(graph, backgroundScope)
        runCurrent()
        model.edit(LLM, "base_url", "http://llm.lan/v1")
        model.test(LLM)
        runCurrent()
        assertNull(model.state.value.forms.single { it.kind == "llm" }.blockedHost)
    }

    @Test
    fun settingsNetworkAddsValidHostsAndExplainsBadOnes() = runTest {
        val graph = FakeGraph()
        val model = SettingsModel(graph, backgroundScope)
        runCurrent()
        model.editHost("http://nas.lan:8080")
        model.addCleartextHost()
        runCurrent()
        assertNotNull(model.state.value.hostProblem)
        assertEquals(emptyList(), graph.settings.settings.value.network.cleartextHosts)

        model.editHost(" nas.lan ")
        model.addCleartextHost()
        runCurrent()
        assertNull(model.state.value.hostProblem)
        assertEquals("", model.state.value.hostDraft)
        assertEquals(listOf("nas.lan"), graph.settings.settings.value.network.cleartextHosts)
        assertEquals(listOf(CleartextHost("nas.lan", listed = true, entered = false)), model.state.value.cleartextHosts)

        model.removeCleartextHost("nas.lan")
        runCurrent()
        assertEquals(emptyList(), graph.settings.settings.value.network.cleartextHosts)
    }

    private fun baseUrl(model: ProvidersModel): FieldUi = model.state.value.forms.single { it.kind == "llm" }.fields.single { it.key == "base_url" }
}
