package net.prototux.nothingeven.core.sim.conversate

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer on the Conversate screen of a [net.prototux.nothingeven.core.sim.GlassesSim]: open it from the menu,
 * pick or skip a prep note, read or close cards, switch captions, cues or the language, end or close the session.
 * Each call returns false when nothing was sent (nobody connected to the right lens, no card to act on).
 * [view] is what the screen shows, the dwell reports pushed, and which rules the phone broke.
 */
class ConversateSim internal constructor(private val env: SimEnv, private val service: ConversateService) {
    val view: StateFlow<ConversateView> = service.view.asStateFlow()

    /** Conversate picked in the glasses menu: PREP_NOTE_LIST_REQUEST (the menu start is INFERRED, §3.3). */
    suspend fun openFromMenu(): Boolean = env.locked { service.wantNotes() }

    suspend fun selectNote(id: Int): Boolean = env.locked { service.select(id) }

    suspend fun skipNote(): Boolean = env.locked { service.select(null) }

    /** Opens the card waiting on screen (auto-pop off). */
    suspend fun openCue(): Boolean = env.locked { service.openCue() }

    /** Closes the card on screen early; the glasses report how long it was up. */
    suspend fun dismissCue(): Boolean = env.locked { service.dismissCue() }

    suspend fun switchInterface(captions: Boolean, cues: Boolean): Boolean = env.locked { service.switchInterface(captions, cues) }

    suspend fun switchLanguage(key: String): Boolean = env.locked { service.switchLanguage(key) }

    /** 2.4.1 END_SESSION request: the wearer wants to stop; the phone closes the session. */
    suspend fun endSession(): Boolean = env.locked { service.endSession() }

    /** The wearer leaves Conversate: STATUS_NOTIFY CLOSE. */
    suspend fun close(): Boolean = env.locked { service.close(byFirmware = false, why = "the wearer closed it") }
}
