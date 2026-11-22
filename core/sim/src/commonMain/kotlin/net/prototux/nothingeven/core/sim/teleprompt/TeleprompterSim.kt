package net.prototux.nothingeven.core.sim.teleprompt

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer in the Teleprompt app of a [net.prototux.nothingeven.core.sim.GlassesSim]: open it from the menu,
 * pick a script, scroll, switch mode, close it. Each call returns false when nobody is connected to the right lens.
 */
class TeleprompterSim internal constructor(private val env: SimEnv, private val service: TeleprompterService) {
    val view: StateFlow<TeleprompterView> = service.view.asStateFlow()

    /** The app opened from the glasses menu: FILE_LIST_REQUEST. */
    suspend fun openFromMenu(): Boolean = env.locked { service.send(TeleprompterService.CMD_FILE_LIST_REQUEST, TeleprompterService.F_FILE_LIST_REQUEST, PbWriter()) }

    suspend fun select(fileId: String): Boolean = env.locked { service.send(TeleprompterService.CMD_FILE_SELECT, TeleprompterService.F_FILE_SELECT, PbWriter().string(1, fileId)) }

    /** A swipe of [lines] (negative: back) in manual mode. */
    suspend fun scroll(lines: Int): Boolean = env.locked { service.scroll(lines) }

    /** 2.4.1 OS_REQUEST_MODE_SWITCH; modes as [TeleprompterView.MODE_AI] and the others. */
    suspend fun requestMode(mode: Int): Boolean = env.locked { service.send(TeleprompterService.CMD_MODE_REQUEST, TeleprompterService.F_MODE_REQUEST, PbWriter().varint(1, mode)) }

    /** 2.4.1 OS_REQUEST_END_SESSION. */
    suspend fun endSession(): Boolean = env.locked { service.send(TeleprompterService.CMD_END_SESSION, TeleprompterService.F_END_SESSION, PbWriter()) }

    /** A double tap closes the app. */
    suspend fun close(): Boolean = env.locked { service.closeByWearer() }
}
