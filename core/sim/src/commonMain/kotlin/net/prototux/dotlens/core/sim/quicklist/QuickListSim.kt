package net.prototux.nothingeven.core.sim.quicklist

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer on the QuickList of a [net.prototux.nothingeven.core.sim.GlassesSim]: tick rows and scroll. Each
 * call returns false when the row is not shown or nobody is connected to the right lens.
 */
class QuickListSim internal constructor(private val env: SimEnv, private val service: QuickListService) {
    val view: StateFlow<QuickListView> = service.view.asStateFlow()

    suspend fun tick(uid: Int): Boolean = env.locked { service.tick(uid) }

    suspend fun scroll(uid: Int, down: Boolean = true): Boolean = env.locked { service.scroll(uid, down) }
}
