package net.prototux.nothingeven.ui.plugins

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import net.prototux.nothingeven.core.features.plugins.PluginHost
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.GlassesSession
import net.prototux.nothingeven.ui.graph.live.featureSession
import net.prototux.nothingeven.ui.graph.live.livePlugins
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LivePluginsTest {
    /** Glasses that cannot open pages: the host reports the plugin unsupported. */
    private val driver = object : GlassesDriver {
        override val model = GlassesModel.G2
        override val caps = MutableStateFlow(Capabilities(GlassesModel.G2, surfaces = false))
        override val status = MutableStateFlow(GlassesStatus())
        override val events = MutableSharedFlow<GlassesEvent>()

        override suspend fun run(): Unit = awaitCancellation()

        override fun <P : Port> port(key: PortKey<P>): P? = null

        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
    }

    @Test
    fun theListFollowsTheSessionsHost() = runTest {
        val registry = PluginRegistry.builtIn()
        val hosts = MutableStateFlow<PluginHost?>(null)
        val live = LivePlugins(registry, hosts, backgroundScope)
        assertNull(live.plugins.value.single().state)
        assertIs<Outcome.Unsupported>(live.start("pong"))

        val host = PluginHost(driver, registry, ProviderSet.Empty)
        backgroundScope.launch { host.run() }
        hosts.value = host
        runCurrent()
        assertEquals(PluginState.Stopped, live.plugins.value.single().state)
        assertIs<Outcome.Ok>(live.start("pong"))
        live.plugins.first { it.single().state is PluginState.Unsupported }
        hosts.value = null
        runCurrent()
        assertNull(live.plugins.value.single().state)
    }

    @Test
    fun aSessionBuiltWithThePluginsRunsTheirHostAndTheScreenFollowsIt() = runTest {
        val registry = PluginRegistry.builtIn()
        val session = featureSession(driver, ProviderSet.Empty, { emptyFlow() }, plugins = registry)
        val host = assertNotNull(session.plugins, "the session has a plugin host")
        assertNull(featureSession(driver, ProviderSet.Empty, { emptyFlow() }).plugins, "none without a registry")
        val sessions = MutableStateFlow<GlassesSession?>(null)
        val live = livePlugins(registry, sessions, backgroundScope)

        backgroundScope.launch { session.runGlasses() }
        sessions.value = session
        runCurrent()
        assertEquals(PluginState.Stopped, live.plugins.value.single().state)
        assertIs<Outcome.Ok>(live.start("pong"))
        assertIs<PluginState.Unsupported>(host.states.first { it["pong"] is PluginState.Unsupported }["pong"])
    }
}
