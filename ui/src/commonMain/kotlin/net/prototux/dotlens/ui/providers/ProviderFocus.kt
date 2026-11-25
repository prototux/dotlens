package net.prototux.nothingeven.ui.providers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * The provider kind an app screen's "Set up in Providers" link asks the Providers screen to open on. Routes carry
 * no arguments, so the link leaves the kind here before navigating and the screen takes it (expands that row and
 * scrolls to it). Process-wide: there is one Providers screen.
 */
object ProviderFocus {
    private val pending = MutableStateFlow<String?>(null)
    val requests: StateFlow<String?> = pending.asStateFlow()

    fun request(kind: String) {
        pending.value = kind
    }

    /** The pending kind, cleared so a later plain visit opens collapsed. */
    fun take(): String? = pending.getAndUpdate { null }
}
