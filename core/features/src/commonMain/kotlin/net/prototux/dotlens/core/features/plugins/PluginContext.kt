package net.prototux.nothingeven.core.features.plugins

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.surface.FrameScheduler
import net.prototux.nothingeven.core.providers.Providers
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * What a running plugin may use, and nothing else: no driver, wire, BLE or HTTP types. [providers] are the
 * configured ones (servers, models and keys live only there, D41); network access goes through them.
 */
class PluginContext(
    /** Wall time for what the glasses display. */
    val clock: Clock,
    /** The platform's UTC offset at an instant, for local times on the glasses. */
    val utcOffset: (Instant) -> Duration,
    /** Monotonic (virtual in tests): game ticks and timeouts. */
    val timeSource: TimeSource.WithComparableMarks,
    val providers: Providers,
    /** This plugin's own keys only. */
    val storage: PluginStorage,
    /** The page's gestures, ending with [ForwardedInput.SystemExit] when the glasses close the page. One collector. */
    val input: Flow<ForwardedInput>,
    /** Battery, wear and links of the glasses, for status lines. */
    val status: StateFlow<GlassesStatus>,
    /** Coalesces drawing into frames and measures the frame rate; the host runs it. */
    val frames: FrameScheduler,
    val log: (String) -> Unit,
)
