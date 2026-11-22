package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.ui.plugins.LivePlugins

/**
 * The Plugins screen on whichever glasses session runs now. [registry] is the one the sessions were built with
 * (`featureSession(plugins = registry)`), so the screen and the glasses menu list the same plugins.
 */
fun livePlugins(registry: PluginRegistry, session: StateFlow<GlassesSession?>, scope: CoroutineScope): LivePlugins =
    LivePlugins(registry, session.map { it?.plugins }.stateIn(scope, SharingStarted.Eagerly, null), scope)
