package net.prototux.nothingeven.core.sim.navigate

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer on the native Navigate of a [net.prototux.nothingeven.core.sim.GlassesSim]: open it from the menu,
 * pick a destination, turn their head, leave. Each call returns false when it was not delivered (nobody connected
 * to the right lens, or no such list entry). [view] is what the screen shows and which rules the phone broke.
 */
class NavigateSim internal constructor(private val env: SimEnv, private val service: NavigationService) {
    val view: StateFlow<NavigateView> = service.view.asStateFlow()

    suspend fun openFromMenu(): Boolean = env.locked { service.openFromMenu() }

    suspend fun pick(index: Int): Boolean = env.locked { service.pick(index) }

    suspend fun exit(): Boolean = env.locked { service.exit() }

    /** OS_NOTIFY_COMPASS_CHANGED with a raw `compassIndex` (its unit is not decoded). */
    suspend fun compass(index: Int): Boolean = env.locked { service.compass(index) }
}
