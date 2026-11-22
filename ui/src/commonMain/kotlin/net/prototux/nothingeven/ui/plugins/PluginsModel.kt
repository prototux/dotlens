package net.prototux.nothingeven.ui.plugins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.features.plugins.PluginIcon
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import kotlin.math.roundToInt

/** A plugin as shown: plain status words, the measured frame rate while it runs, and which button applies. */
data class PluginRowUi(
    val id: String,
    val name: String,
    val icon: PluginIcon,
    val status: String,
    /** "4.8 frames a second, 120 drawn" while running, else null. */
    val frames: String? = null,
    val running: Boolean = false,
    val problem: Boolean = false,
)

data class PluginsUi(
    val rows: List<PluginRowUi> = emptyList(),
    /** The plugin whose settings sheet is open. */
    val settingsFor: PluginRowUi? = null,
    val actions: ActionStatus = ActionStatus(),
)

/** Plugins: the list, start and stop on the glasses, and a settings placeholder per plugin. */
class PluginsModel(private val backend: PluginsBackend, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val settingsFor = MutableStateFlow<String?>(null)

    val state: StateFlow<PluginsUi> = combine(backend.plugins, settingsFor, actions.status) { plugins, open, a ->
        val rows = plugins.map(::row)
        PluginsUi(rows, rows.firstOrNull { it.id == open }, a)
    }.stateIn(scope, SharingStarted.Eagerly, PluginsUi(backend.plugins.value.map(::row)))

    fun start(id: String) = actions.run(START) { backend.start(id) }

    fun stop() = actions.run(STOP) { backend.stop() }

    fun openSettings(id: String) {
        settingsFor.value = id
    }

    fun closeSettings() {
        settingsFor.value = null
    }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val START = "Start on the glasses"
        const val STOP = "Stop"

        fun row(p: PluginRow): PluginRowUi {
            val base = PluginRowUi(p.id, p.name, p.icon, status(p.state))
            return when (val s = p.state) {
                is PluginState.Running -> base.copy(running = true, frames = frames(s))
                PluginState.Starting -> base.copy(running = true)
                is PluginState.Failed, is PluginState.Unsupported -> base.copy(problem = true)
                else -> base
            }
        }

        fun status(state: PluginState?): String = when (state) {
            null -> "Connect the glasses to start it."
            PluginState.Stopped -> "Not running."
            PluginState.Starting -> "Opening on the glasses…"
            is PluginState.Running -> "Running on the glasses."
            PluginState.ClosedOnGlasses -> "Closed on the glasses."
            is PluginState.Unsupported -> state.reason
            is PluginState.Failed -> state.reason
        }

        private fun frames(s: PluginState.Running): String {
            val tenths = (s.frames.fps * 10).roundToInt()
            val rate = "${tenths / 10}.${tenths % 10} frames a second, ${s.frames.frames} drawn"
            return if (s.frames.failed == 0L) rate else "$rate, ${s.frames.failed} not delivered"
        }
    }
}
