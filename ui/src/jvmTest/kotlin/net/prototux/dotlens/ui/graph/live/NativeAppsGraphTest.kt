package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.builtinProviders
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.nav.ValhallaRouter
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Script
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.time.Duration

/** The P5 apps as both app graphs wire them: registered per session, on the database and config.toml. */
class NativeAppsGraphTest {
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
    fun aSessionRegistersEveryNativeAppNextToTheBuiltIns() {
        val session = featureSession(IdleDriver, ProviderSet.Empty, SettingsFeatureConfig(config), evenAi = EvenAiDeps(), apps = graph())
        val apps = assertNotNull(session.apps)
        assertEquals(
            listOf("conversate", "translate", "transcribe", "teleprompt", "navigate", "quick_list", "notes", "terminal"),
            apps.all.map { it.id.value },
        )
        assertNotNull(session.evenAi)
    }

    @Test
    fun quickListTitlesReachTheLocalDatabaseWithoutGlasses() = runTest {
        val quickList = graph().features().quickList
        assertIs<ProviderResult.Ok<Int>>(quickList.addTitles(listOf("Buy milk")))
        assertEquals(listOf("Buy milk"), db.quickList.all().map { it.title })
    }

    @Test
    fun navigateServersFollowTheirProviders() {
        val g = graph()
        val first = assertNotNull(g.providers.first(RouterProvider))
        assertSame(first, g.providers.first(RouterProvider), "kept while the router provider is unchanged")
        config.value = config.value.copy(navigation = config.value.navigation.copy(favorites = listOf("Home=1,2")))
        assertSame(first, g.providers.first(RouterProvider), "Navigate's own settings do not rebuild the servers")
        config.value = config.value.copy(providers = config.value.providers.copy(selected = listOf("router=valhalla")))
        assertIs<ValhallaRouter>(g.providers.first(RouterProvider))
    }

    @Test
    fun teleprompterScriptsAreSavedAndStartNeedsTheGlasses() = runTest {
        val tp = LiveTeleprompt(db.scripts, MutableStateFlow(null), backgroundScope)
        assertEquals(Outcome.Ok(), tp.save(Script(null, "Talk", "Hello everyone.")))
        runCurrent()
        val saved = tp.scripts.first { it.isNotEmpty() }.single()
        assertEquals("Talk", saved.title)
        assertIs<Outcome.Failed>(tp.start(saved.id!!))
    }

    private object IdleDriver : GlassesDriver {
        override val model = GlassesModel.G2
        override val caps = MutableStateFlow(Capabilities(GlassesModel.G2))
        override val status = MutableStateFlow(GlassesStatus())
        override val events = MutableSharedFlow<GlassesEvent>()

        override suspend fun run() = Unit

        override fun <P : Port> port(key: PortKey<P>): P? = null

        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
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
