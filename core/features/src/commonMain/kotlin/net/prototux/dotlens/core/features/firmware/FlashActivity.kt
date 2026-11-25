package net.prototux.nothingeven.core.features.firmware

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Whether firmware is being written anywhere in the app (D47): one per app, shared by every [FirmwareFeature] run
 * (the simulator rehearsal included, so the user sees the same pause before a real update) and by the session's
 * `FeatureHost`, which pauses every other feature while [active] is true and starts them again after.
 *
 * Several runs may overlap (the glasses and the ring); the pause lasts until the last one ends.
 */
class FlashActivity {
    private val running = MutableStateFlow(0)

    /** True while at least one followed run is flashing. */
    val active: Flow<Boolean> = running.map { it > 0 }.distinctUntilChanged()

    /** The current value of [active]. */
    val isActive: Boolean get() = running.value > 0

    /**
     * Mirrors [flashing] (a [FirmwareFeature.flashing]) into [active] until cancelled. Its share is always released
     * when this returns or is cancelled, so a run that fails or is stopped cannot leave the features paused.
     */
    suspend fun follow(flashing: Flow<Boolean>) {
        var held = false
        try {
            flashing.distinctUntilChanged().collect { on ->
                if (on != held) {
                    held = on
                    running.update { if (on) it + 1 else it - 1 }
                }
            }
        } finally {
            if (held) running.update { it - 1 }
        }
    }
}
