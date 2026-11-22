package net.prototux.nothingeven.core.features

import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.providers.settings.SettingError

/** What the host is doing with one feature, for the UI. */
sealed interface FeatureState {
    /** The glasses are not ready (connecting, recovering, reviving). */
    data object Waiting : FeatureState

    /** Stopped while firmware is being written (D47); starts again after. */
    data object Paused : FeatureState
    data object Disabled : FeatureState
    data class Unsupported(val missing: Set<PortKey<*>>) : FeatureState
    data class Misconfigured(val errors: List<SettingError>) : FeatureState
    data object Running : FeatureState

    /** [Feature.run] returned by itself. */
    data object Finished : FeatureState

    /** [Feature.run] threw; the host restarts it after its restart delay. */
    data class Failed(val message: String) : FeatureState
}
