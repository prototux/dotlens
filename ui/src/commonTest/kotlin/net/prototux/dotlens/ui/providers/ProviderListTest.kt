package net.prototux.dotlens.ui.providers

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.ui.model.AppSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderListTest {
    private fun ProvidersModel.groups() = providerGroups(state.value)

    private fun ProvidersModel.expandedKinds() = groups().flatMap { it.rows }.filter { it.expanded }.map { it.kind }

    @Test
    fun kindsAreGroupedInTheCatalogOrderWithWhatUsesThem() = runTest {
        val model = ProvidersModel(StatusGraph(), backgroundScope)
        runCurrent()
        val groups = model.groups()
        assertEquals(listOf("AI and language", "Dashboard", "Maps and routing", "Accounts and servers"), groups.map { it.title })
        assertEquals(listOf("geocoder", "router", "map_tiles"), groups.single { it.title == "Maps and routing" }.rows.map { it.kind })
        assertEquals(listOf("caldav_account", "terminal"), groups.last().rows.map { it.kind })

        val llm = groups.first().rows.single()
        assertEquals("Language model (LLM)", llm.label)
        assertEquals("Used by Even AI, Conversate, Live brief, Translate", llm.usedBy)
        val caldav = groups.last().rows.first()
        assertNull(caldav.form, "not in this build")
        assertEquals(ProviderStatus(ProviderHealth.NotConfigured, NOT_IN_THIS_VERSION), caldav.status)
    }

    @Test
    fun anUnknownKindGoesToOtherAndListedKindsKeepTheCatalogOrder() {
        val groups = providerGroups(ProvidersUi(missing = listOf("telepathy", "map_tiles", "geocoder")))
        assertEquals(listOf("Maps and routing", ProviderCatalog.OTHER), groups.map { it.title })
        assertEquals(listOf("geocoder", "map_tiles"), groups.first().rows.map { it.kind })
        assertEquals("Telepathy", groups.last().rows.single().label)
        assertNull(groups.last().rows.single().usedBy)
    }

    @Test
    fun rowsStartCollapsedAndOnlyOneIsOpenAtATime() = runTest {
        val model = ProvidersModel(StatusGraph(), backgroundScope)
        runCurrent()
        assertTrue(model.expandedKinds().isEmpty())

        model.toggle("llm")
        runCurrent()
        assertEquals(listOf("llm"), model.expandedKinds())

        model.toggle("weather")
        runCurrent()
        assertEquals(listOf("weather"), model.expandedKinds(), "opening one closes the other")

        model.toggle("weather")
        runCurrent()
        assertTrue(model.expandedKinds().isEmpty())
    }

    @Test
    fun aLinkFromAnAppScreenOpensItsProviderOnce() = runTest {
        ProviderFocus.request("caldav_account")
        val kind = ProviderFocus.take()
        assertEquals("caldav_account", kind)
        assertNull(ProviderFocus.take(), "a later plain visit opens collapsed")

        val model = ProvidersModel(StatusGraph(), backgroundScope)
        model.toggle("llm")
        model.focus(kind!!)
        runCurrent()
        assertEquals(listOf("caldav_account"), model.expandedKinds())
    }

    @Test
    fun theLinkTargetsTheFirstKindStillNeedingSetup() = runTest {
        val graph = StatusGraph().saved(AppSettings().withServer())
        val model = ProvidersModel(graph, backgroundScope, listOf("llm", "weather"))
        runCurrent()
        assertEquals("weather", linkTarget(summaries(model.state.value)), "llm is set up, weather has no location")

        assertEquals("llm", linkTarget(summaries(ProvidersModel(graph, backgroundScope, listOf("llm")).also { runCurrent() }.state.value)))
        assertNull(linkTarget(emptyList()))
    }
}
