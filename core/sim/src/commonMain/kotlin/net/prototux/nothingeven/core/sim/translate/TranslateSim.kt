package net.prototux.nothingeven.core.sim.translate

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer in the Translate app of a [net.prototux.nothingeven.core.sim.GlassesSim]: open it from the menu, pause,
 * resume, pick a language, close it. Each call returns false when nobody is connected to the right lens. [view] is
 * what the app shows and which rules the phone broke.
 */
class TranslateSim internal constructor(private val env: SimEnv, private val service: TranslateService) {
    val view: StateFlow<TranslateView> = service.view.asStateFlow()

    suspend fun open(): Boolean = env.locked { service.notify(TranslateService.CMD_OPEN) }

    suspend fun pause(): Boolean = env.locked { service.notify(TranslateService.CMD_PAUSE) }

    suspend fun resume(): Boolean = env.locked { service.notify(TranslateService.CMD_RESUME) }

    suspend fun close(): Boolean = env.locked { service.notify(TranslateService.CMD_CLOSE) }

    /** LANG_SWITCH_REQ with the picked entry's key. */
    suspend fun pickLanguage(key: String): Boolean = env.locked { service.pickLanguage(key) }

    /** The next [count] OPENs are refused with `MAGIC_DUPLICATE` (66). */
    suspend fun refuseOpens(count: Int) = env.locked { service.refusals = count }
}
