package net.prototux.nothingeven.core.features

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.Providers
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValues
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Runs the registry's features against one pair of glasses. Every feature starts when the primary lens is ready
 * ([isReady]), is cancelled when it drops and starts again from scratch after the reconnect and revive (PLAN §2.2
 * fix 15: the firmware may have lost what a feature pushed); the left lens coming and going restarts nothing. A feature also waits for valid settings and its
 * `enabled` flag, and one that throws is restarted after [restartDelay].
 *
 * While [paused] is true (a firmware update or its simulator run, D47: `firmware.FlashActivity`) every feature is
 * stopped and shows [FeatureState.Paused]; they start again from scratch when it turns false, as after a reconnect.
 */
class FeatureHost(
    private val driver: GlassesDriver,
    private val registry: FeatureRegistry,
    private val providers: Providers,
    private val config: FeatureConfigSource,
    private val phoneNotifications: Flow<GlassesNotification> = emptyFlow(),
    private val clock: Clock = Clock.System,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val restartDelay: Duration = RESTART_DELAY,
    private val log: (String) -> Unit = {},
    private val paused: Flow<Boolean> = flowOf(false),
) {
    private val stateFlow = MutableStateFlow<Map<FeatureId, FeatureState>>(
        registry.features.associate { it.id to FeatureState.Waiting },
    )
    val states: StateFlow<Map<FeatureId, FeatureState>> = stateFlow.asStateFlow()

    /** Runs until cancelled. */
    suspend fun run() {
        val ready = driver.status.map { it.isReady() }.distinctUntilChanged()
        combine(ready, paused.distinctUntilChanged()) { r, p -> r to p }.distinctUntilChanged().collectLatest { (isReady, isPaused) ->
            when {
                !isReady -> registry.features.forEach { set(it, FeatureState.Waiting) }
                isPaused -> {
                    log("features: paused while firmware is being written")
                    registry.features.forEach { set(it, FeatureState.Paused) }
                }
                else -> {
                    log("features: glasses ready, starting ${registry.features.map { it.id }}")
                    coroutineScope { registry.features.forEach { f -> launch { supervise(f) } } }
                }
            }
        }
    }

    private suspend fun supervise(f: Feature): Unit = coroutineScope {
        val caps = driver.caps.value
        val missing = f.requires.filterNot { caps.supports(it) }.toSet()
        if (missing.isNotEmpty()) {
            set(f, FeatureState.Unsupported(missing))
            return@coroutineScope
        }
        val valid = MutableStateFlow<SettingValues?>(null)
        launch {
            config.settings(f.id).collect { raw ->
                when (val r = f.settings.resolve(raw)) {
                    is SchemaResult.Valid -> valid.value = r.values
                    // Errors carry keys and messages only, never values (which may be secrets).
                    is SchemaResult.Invalid -> if (valid.value == null) {
                        set(f, FeatureState.Misconfigured(r.errors))
                    } else {
                        log("${f.id}: new settings rejected, keeping the previous ones: ${r.errors}")
                    }
                }
            }
        }
        val settings = valid.filterNotNull().stateIn(this)
        settings.map { it.flag(Feature.ENABLED) }.distinctUntilChanged().collectLatest { on ->
            if (on) runWithRestarts(f, contextFor(settings)) else set(f, FeatureState.Disabled)
        }
    }

    private suspend fun runWithRestarts(f: Feature, ctx: FeatureContext) {
        while (true) {
            set(f, FeatureState.Running)
            try {
                f.run(ctx)
                set(f, FeatureState.Finished)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("${f.id} failed, restarting in $restartDelay: $e")
                set(f, FeatureState.Failed(e.message ?: e::class.simpleName ?: "error"))
                delay(restartDelay)
            }
        }
    }

    private fun contextFor(settings: StateFlow<SettingValues>) =
        FeatureContext(driver, providers, settings, clock, timeSource, phoneNotifications, log)

    private fun set(f: Feature, state: FeatureState) = stateFlow.update { it + (f.id to state) }

    companion object {
        val RESTART_DELAY: Duration = 30.seconds
    }
}

/**
 * The primary (right) lens is up: it carries all display, input and settings traffic (`G2_BLE_PROTOCOL.md`
 * §1.1), so only its revive is a glasses-level revive that restarts features. A left-lens drop and reconnect only
 * changes that lens's status (I110): on the first hardware run every left reconnect restarted all 14 features and
 * re-pushed the right lens's state. Probing counts as ready: writes still flow while the watchdog's probe is out
 * (`LinkState.Probing`), so a probe must not restart every feature either.
 */
internal fun GlassesStatus.isReady(): Boolean =
    links[Lens.Right] == LinkState.Ready || links[Lens.Right] == LinkState.Probing
