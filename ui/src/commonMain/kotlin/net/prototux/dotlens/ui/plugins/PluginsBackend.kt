package net.prototux.nothingeven.ui.plugins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.features.plugins.PluginHost
import net.prototux.nothingeven.core.features.plugins.PluginIcon
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.ui.graph.Outcome

/** One plugin as the Plugins screen lists it; [state] is null while no glasses session runs. */
data class PluginRow(val id: String, val name: String, val icon: PluginIcon, val state: PluginState?)

/** What the Plugins screen needs from the app graph. */
interface PluginsBackend {
    val plugins: StateFlow<List<PluginRow>>

    fun start(id: String): Outcome

    fun stop(): Outcome
}

/** A build without plugins: nothing listed, nothing to start. */
object NoPlugins : PluginsBackend {
    override val plugins: StateFlow<List<PluginRow>> = MutableStateFlow(emptyList())

    override fun start(id: String): Outcome = Outcome.Unsupported("this build has no plugins")

    override fun stop(): Outcome = Outcome.Ok()
}

/**
 * [PluginsBackend] on the [PluginHost] of the running glasses session ([hosts] is null between sessions). The
 * registry lists the plugins even when no session runs, so the screen always shows what this build has.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LivePlugins(
    private val registry: PluginRegistry,
    private val hosts: StateFlow<PluginHost?>,
    scope: CoroutineScope,
) : PluginsBackend {
    override val plugins: StateFlow<List<PluginRow>> = hosts
        .flatMapLatest { host -> host?.states ?: flowOf(null) }
        .map { states -> registry.entries.map { e -> PluginRow(e.plugin.id, e.plugin.name, e.plugin.icon, states?.get(e.plugin.id)) } }
        .stateIn(scope, SharingStarted.Eagerly, registry.entries.map { PluginRow(it.plugin.id, it.plugin.name, it.plugin.icon, null) })

    override fun start(id: String): Outcome {
        val host = hosts.value ?: return Outcome.Unsupported(NOT_CONNECTED)
        host.start(id)
        return Outcome.Ok("Opening it on the glasses")
    }

    override fun stop(): Outcome {
        val host = hosts.value ?: return Outcome.Ok()
        host.stop()
        return Outcome.Ok("Stopped")
    }

    companion object {
        const val NOT_CONNECTED = "connect the glasses first"
    }
}
