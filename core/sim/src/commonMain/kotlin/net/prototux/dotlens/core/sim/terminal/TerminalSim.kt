package net.prototux.nothingeven.core.sim.terminal

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_DISPLAY
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_EXIT
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_INTERRUPT
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_NEW_SESSION
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_NEW_SESSION_CANCEL
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_QUERY_REPLY
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_START
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_SWITCH
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.CMD_VOICE
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_DISPLAY
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_EXIT
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_INTERRUPT
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_NEW_SESSION
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_NEW_SESSION_CANCEL
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_QUERY_REPLY
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_START
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_SWITCH
import net.prototux.nothingeven.core.sim.terminal.TerminalService.Companion.F_VOICE

/**
 * The wearer in the Terminal app of a [net.prototux.nothingeven.core.sim.GlassesSim]: open and leave it, pick a
 * session, start one, speak, answer the overlay, interrupt. Each call returns false when nobody is connected to
 * the right lens (or, for [answer], when no query is up). [view] is what the app shows.
 */
class TerminalSim internal constructor(private val env: SimEnv, private val service: TerminalService) {
    val view: StateFlow<TerminalView> = service.view.asStateFlow()

    suspend fun start(): Boolean = env.locked { service.notify(CMD_START, F_START, PbWriter()) }

    suspend fun exit(): Boolean = env.locked {
        service.view.update { it.copy(open = false, query = null) }
        service.notify(CMD_EXIT, F_EXIT, PbWriter())
    }

    suspend fun switchTo(session: Int, fromNotification: Boolean = false): Boolean = env.locked {
        val body = PbWriter().varint(1, session).apply { if (fromNotification) varint(2, 1) }
        service.notify(CMD_SWITCH, F_SWITCH, body)
    }

    suspend fun newSession(agent: Int): Boolean = env.locked { service.notify(CMD_NEW_SESSION, F_NEW_SESSION, PbWriter().varint(1, agent)) }

    suspend fun cancelNewSession(): Boolean = env.locked {
        service.view.update { it.copy(newSessionAgent = null) }
        service.notify(CMD_NEW_SESSION_CANCEL, F_NEW_SESSION_CANCEL, PbWriter())
    }

    /** `TerminalVoiceCmd`: 1 start, 2 stop (manual), 3 stop (timeout), 4 confirm, 5 cancel. */
    suspend fun voice(cmd: Int): Boolean = env.locked { service.notify(CMD_VOICE, F_VOICE, PbWriter().varint(1, cmd)) }

    /** Picks option [index] (from 0) of the query on screen and clears the overlay. */
    suspend fun answer(index: Int): Boolean = env.locked {
        val q = service.view.value.query ?: return@locked false
        val option = q.options.getOrNull(index)?.first ?: return@locked false
        service.view.update { it.copy(query = null) }
        service.notify(CMD_QUERY_REPLY, F_QUERY_REPLY, PbWriter().varint(1, q.id).varint(2, option))
    }

    suspend fun interrupt(session: Int = service.view.value.current): Boolean =
        env.locked { service.notify(CMD_INTERRUPT, F_INTERRUPT, PbWriter().varint(1, session)) }

    /** `TerminalDisplayStateNotify` [state] and `TerminalOverlayKind` [overlay] for [session]. */
    suspend fun display(state: Int, session: Int, overlay: Int = 0): Boolean = env.locked {
        service.notify(CMD_DISPLAY, F_DISPLAY, PbWriter().varint(1, state).varint(2, session).varint(3, overlay))
    }

    companion object {
        const val VOICE_START = 1
        const val VOICE_STOP_MANUAL = 2
        const val VOICE_STOP_TIMEOUT = 3
        const val VOICE_CONFIRM = 4
        const val VOICE_CANCEL = 5

        /** `TerminalSessionState` wire values. */
        const val IDLE = 1
        const val THINKING = 2
        const val TOOL = 3
        const val RESPONDING = 4
        const val AWAIT_USER = 5

        /** `TerminalContentKind` wire values. */
        const val USER_INPUT = 1
        const val AGENT_RESULT = 2
        const val TOOL_ACTIVITY = 3
        const val QUERY = 4
        const val ANSWER = 5
    }
}
