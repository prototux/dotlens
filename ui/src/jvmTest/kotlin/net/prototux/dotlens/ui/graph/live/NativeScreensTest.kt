package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.features.conversate.ActionItem
import net.prototux.nothingeven.core.features.conversate.SessionInsights
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.graph.PrepNote
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.QuickListBackendId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The app screens' backends both apps wire on [NativeAppsGraph]: QuickList, Navigate, Conversate, Terminal. */
class NativeScreensTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val config = MutableStateFlow(AppConfig())

    @AfterTest
    fun close() = db.close()

    private fun graph() = NativeAppsGraph(
        config = config,
        registry = builtinProviders(),
        secrets = NoSecrets,
        http = FailingHttp,
        db = db,
        platform = NativePlatform(),
        saveConfig = { transform -> config.value = transform(config.value) },
        utcOffset = { Duration.ZERO },
    )

    @Test
    fun quickListAddsTicksAndDeletesOnThisDevicesList() = runTest {
        val q = graph().quickListScreen(setOf(QuickListBackendId.Local, QuickListBackendId.CalDav))
        assertEquals(Outcome.Ok(), q.add("Buy milk"))
        val item = q.items.value.single()
        assertEquals("Buy milk", item.title)
        assertIs<Outcome.Ok>(q.setDone(item.id, true))
        assertTrue(q.items.value.single().done)
        assertIs<Outcome.Ok>(q.delete(item.id))
        assertEquals(emptyList(), q.items.value)
        assertIs<Outcome.Failed>(q.testAccount(net.prototux.nothingeven.ui.model.CalDavAccount(), null), "no URL typed")
    }

    @Test
    fun navigateKeepsFavouritesInTheConfigAndNeedsTheGlassesToStart() = runTest {
        val nav = graph().navigateScreen(MutableStateFlow(null), backgroundScope)
        val place = Place("Gare du Nord", "Gare du Nord, Paris, France", 48.8809, 2.3553)
        assertIs<Outcome.Ok>(nav.setFavorite(place, true))
        assertEquals(listOf("Gare du Nord=48.8809,2.3553"), config.value.navigation.favorites)
        runCurrent()
        assertEquals(listOf(Place("Gare du Nord", "", 48.8809, 2.3553)), nav.favorites.value)
        assertIs<Outcome.Ok>(nav.setFavorite(place, false))
        assertEquals(emptyList(), config.value.navigation.favorites)
        assertIs<Outcome.Failed>(nav.start(place))
        val own = assertNotNull(nav.sources.value[NavSource.Own])
        assertFalse(own.ready, "no router URL yet")
        assertFalse(assertNotNull(nav.sources.value[NavSource.OsmAnd]).available, "no hand-off app on this platform")
    }

    @Test
    fun conversateListsPrepNotesAndPastSessionsAndSendsActionItems() = runTest {
        val added = mutableListOf<String>()
        val g = graph()
        val c = g.conversateScreen({ added += it; Outcome.Ok() }, MutableStateFlow(Unit), backgroundScope)
        assertIs<Outcome.Ok>(c.savePrepNote(PrepNote(null, "Pricing", "Discount up to 10%")))
        assertEquals(listOf("Pricing"), c.prepNotes.value.map { it.title })

        val start = Instant.parse("2026-11-22T10:00:00Z")
        val id = db.conversate.start(start, "Standup", null, "rules")
        val insights = SessionInsights(actionItems = listOf(ActionItem("Send the deck"), ActionItem("Book the room")))
        db.conversate.finish(id, start + 90.seconds, "Standup", "[00:05] hello\n[01:10] Ana: bye", "Short.", insights.toJson(), """{"cues":2}""")

        val listed = c.sessions("", 10).first().single()
        assertEquals(90, listed.seconds)
        assertEquals(2, listed.cues)
        assertEquals(emptyList(), c.sessions("nothing like it", 10).first())
        val s = assertNotNull(c.session(id))
        assertEquals(listOf(start + 5.seconds to "hello", start + 70.seconds to "Ana: bye"), s.transcript.map { it.at to it.text })
        assertEquals(listOf("Send the deck", "Book the room"), s.insights?.actionItems)

        assertEquals(Outcome.Ok("2 items added to QuickList"), c.actionItemsToQuickList(id))
        assertEquals(listOf("Send the deck", "Book the room"), added)
        assertIs<Outcome.Ok>(c.deleteSession(id))
        assertEquals(null, c.session(id))
        runCurrent()
        assertTrue(c.readiness.value.getValue(DecisionBackendId.Rules).ready)
        assertFalse(c.readiness.value.getValue(DecisionBackendId.Jev).ready, "Jev needs its API key")
    }

    @Test
    fun terminalSaysWhatIsMissingWithoutItsServer() = runTest {
        assertIs<net.prototux.nothingeven.ui.graph.Loaded.Failed>(graph().terminalScreen().sessions())
    }

    private object NoSecrets : SecretStore {
        override suspend fun get(key: String): String? = null
        override suspend fun put(key: String, value: String) = Unit
        override suspend fun delete(key: String) = Unit
    }

    private object FailingHttp : HttpFactory {
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(MockEngine { respondError(HttpStatusCode.InternalServerError) }) { configure() }
    }
}
