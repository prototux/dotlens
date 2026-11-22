package net.prototux.nothingeven.core.features.dashboard

import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.providers.ProviderError
import kotlin.time.Instant

sealed interface WidgetStatus {
    data object Pending : WidgetStatus

    /** No provider of this kind is configured. */
    data object NoProvider : WidgetStatus

    /** Last pushed and acknowledged at [at]; later refreshes with the same data push nothing. */
    data class Shown(val at: Instant) : WidgetStatus
    data class FetchFailed(val error: ProviderError) : WidgetStatus
    data class PushFailed(val result: PortResult) : WidgetStatus

    /** The glasses (or driver) lack this widget; not fetched again until the next connect. */
    data object Unsupported : WidgetStatus
    data class Placeholder(val reason: String) : WidgetStatus
}

/** For the UI. [problems] are sources that failed while others answered (a dead feed, a broken ICS event). */
data class DashboardStatus(
    val cleared: PortResult? = null,
    val widgets: Map<WidgetKind, WidgetStatus> = emptyMap(),
    val problems: Map<WidgetKind, List<ProviderError>> = emptyMap(),
    val lastRefresh: Instant? = null,
)
