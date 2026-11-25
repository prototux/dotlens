package net.prototux.nothingeven.core.features.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.device.surface.FrameScheduler
import net.prototux.nothingeven.core.device.surface.FrameStats
import net.prototux.nothingeven.core.providers.Providers
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/** What the host is doing with one plugin, for the Plugins screen. */
sealed interface PluginState {
    data object Stopped : PluginState

    data object Starting : PluginState

    data class Running(val frames: FrameStats = FrameStats()) : PluginState

    /** The wearer left the page on the glasses, or another app took the display. */
    data object ClosedOnGlasses : PluginState

    /** [reason] is a plain sentence for the user. */
    data class Unsupported(val reason: String) : PluginState

    data class Failed(val reason: String) : PluginState
}

/**
 * Runs plugins on one pair of glasses, one at a time: the G2 has a single phone-drawn page. A plugin starts from
 * the phone ([start]) or from its glasses-menu entry ([GlassesEvent.HubAppOpened]); starting one stops the one
 * that runs. The host opens the plugin's page, runs its [FrameScheduler], relays the page's input and closes the
 * page when the plugin ends, is stopped or fails. A plugin is never restarted by itself.
 *
 * While [paused] is true (a firmware update or its simulator run, D47: `firmware.FlashActivity`) the running plugin
 * is stopped and a start is refused with a plain reason; nothing restarts by itself afterwards.
 */
class PluginHost(
    private val driver: GlassesDriver,
    val registry: PluginRegistry,
    private val providers: Providers,
    private val store: PluginStore = MemoryPluginStore(),
    private val clock: Clock = Clock.System,
    private val utcOffset: (Instant) -> Duration = { Duration.ZERO },
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val log: (String) -> Unit = {},
    private val paused: Flow<Boolean> = flowOf(false),
) {
    private sealed interface Command {
        data class Start(val id: String) : Command

        data object Stop : Command

        data class Pause(val on: Boolean) : Command
    }

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val stateFlow = MutableStateFlow<Map<String, PluginState>>(registry.entries.associate { it.plugin.id to PluginState.Stopped })
    val states: StateFlow<Map<String, PluginState>> = stateFlow.asStateFlow()

    /** Starts [id], stopping the plugin that runs; acted on while [run] runs. */
    fun start(id: String) {
        commands.trySend(Command.Start(id))
    }

    fun stop() {
        commands.trySend(Command.Stop)
    }

    /** Runs until cancelled, alongside the glasses session; cancelling it stops the plugin and closes its page. */
    suspend fun run(): Unit = coroutineScope {
        launch {
            driver.events.filterIsInstance<GlassesEvent.HubAppOpened>().collect { e ->
                val entry = registry.byToken(e.token)
                if (entry == null) log("plugins: no plugin has glasses-menu token ${e.token}") else start(entry.plugin.id)
            }
        }
        launch { paused.distinctUntilChanged().collect { commands.send(Command.Pause(it)) } }
        var current: Job? = null
        var isPaused = false
        for (command in commands) {
            if (command is Command.Pause) {
                isPaused = command.on
                if (!isPaused) continue
                log("plugins: stopped while firmware is being written")
            }
            current?.cancelAndJoin()
            current = when (command) {
                is Command.Start -> {
                    val entry = registry.byId(command.id)
                    if (entry == null) log("plugins: no plugin '${command.id}'")
                    when {
                        entry == null -> null
                        isPaused -> null.also { set(entry.plugin, PluginState.Unsupported(PAUSED)) }
                        else -> launch { runOne(entry) }
                    }
                }
                Command.Stop, is Command.Pause -> null
            }
        }
    }

    private suspend fun runOne(entry: PluginRegistry.Entry) {
        val p = entry.plugin
        unsupported(p)?.let {
            set(p, PluginState.Unsupported(it))
            return
        }
        set(p, PluginState.Starting)
        val surface = when (val r = driver.openSurface(SurfaceSpec(p.name, p.page, entry.token))) {
            is OpenResult.Opened -> r.surface
            is OpenResult.Failed -> {
                log("plugins: ${p.id} not started: ${r.result}")
                set(p, PluginState.Failed(describe(r.result)))
                return
            }
        }
        log("plugins: ${p.id} started")
        var end: PluginState = PluginState.Stopped
        try {
            end = session(p, surface)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("plugins: ${p.id} failed: $e")
            end = PluginState.Failed("The plugin stopped with an error: ${e.message ?: e::class.simpleName ?: "unknown"}")
        } finally {
            withContext(NonCancellable) { surface.close() }
            set(p, end)
            log("plugins: ${p.id} ended ($end)")
        }
    }

    /** Runs [p] on its open page; returns how it ended. */
    private suspend fun session(p: GlassesPlugin, surface: ContainerSurface): PluginState = coroutineScope {
        val frames = FrameScheduler(surface, timeSource, log = log)
        val input = Channel<ForwardedInput>(Channel.UNLIMITED)
        val context = PluginContext(clock, utcOffset, timeSource, providers, store.scoped(p.id), input.receiveAsFlow(), driver.status, frames, log)
        set(p, PluginState.Running())
        launch { frames.run() }
        launch { frames.stats.collect { s -> set(p, PluginState.Running(s)) } }
        val plugin = launch { p.run(surface, context) }
        var closedOnGlasses = false
        launch {
            surface.input.collect { input.send(it) }
            input.close()
            // The page is gone: give the plugin a moment to save its state, then end it.
            closedOnGlasses = true
            if (withTimeoutOrNull(EXIT_GRACE) { plugin.join() } == null) plugin.cancel()
        }
        plugin.join()
        coroutineContext.cancelChildren()
        if (closedOnGlasses) PluginState.ClosedOnGlasses else PluginState.Stopped
    }

    private fun unsupported(p: GlassesPlugin): String? {
        val caps = driver.caps.value
        if (!caps.surfaces) return "These glasses cannot show plugin pages."
        val missing = p.requires.filterNot { caps.supports(it) }
        return if (missing.isEmpty()) null else "These glasses lack what ${p.name} needs: ${missing.joinToString { it.name }}."
    }

    private fun set(p: GlassesPlugin, state: PluginState) = stateFlow.update { it + (p.id to state) }

    companion object {
        /** How long a plugin may take to finish once the glasses closed its page. */
        val EXIT_GRACE: Duration = 1.seconds

        /** Why a start is refused while [paused]. */
        const val PAUSED = "Plugins wait until the firmware update has finished."

        fun describe(r: PortResult): String = when (r) {
            PortResult.Ok -> "OK"
            PortResult.NotConnected -> "The glasses are not connected."
            PortResult.Unsupported -> "These glasses cannot show plugin pages."
            PortResult.Cancelled -> "Cancelled."
            is PortResult.Rejected -> "The glasses refused the page: ${r.detail}"
        }
    }
}
