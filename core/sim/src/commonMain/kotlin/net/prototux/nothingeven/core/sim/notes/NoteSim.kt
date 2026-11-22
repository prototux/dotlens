package net.prototux.nothingeven.core.sim.notes

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.SimEnv

/**
 * The wearer in the notes app of a [net.prototux.nothingeven.core.sim.GlassesSim]: open it, page the list, open a
 * note and its pages, dictate a QuickNote. Requests return their requestId, or null when nobody is connected to
 * the right lens; [view] shows what the phone answered.
 */
class NoteSim internal constructor(private val env: SimEnv, private val service: NoteService) {
    val view: StateFlow<NoteView> = service.view.asStateFlow()

    suspend fun open(background: Boolean = false): Boolean = env.locked { service.status(open = true, background) }

    suspend fun close(): Boolean = env.locked { service.status(open = false) }

    suspend fun requestList(): Int? = env.locked { service.requestList(DIR_INIT, null) }

    /** The next batch below the last row shown. */
    suspend fun scrollDown(): Int? = env.locked { service.requestList(DIR_DOWN, service.view.value.rows.lastOrNull()?.id) }

    suspend fun openNote(id: String): Int? = env.locked { service.requestDetail(id) }

    suspend fun requestPage(id: String, page: Int): Int? = env.locked { service.requestPage(id, page) }

    suspend fun newDraft(): Boolean = env.locked { service.draftControl(1) }

    suspend fun undo(): Boolean = env.locked { service.draftControl(2) }

    suspend fun saveDraft(): Boolean = env.locked { service.draftControl(3) }

    suspend fun discardDraft(): Boolean = env.locked { service.draftControl(4) }

    suspend fun startVoice(): Boolean = env.locked { service.voiceControl(1) }

    suspend fun stopVoice(timeout: Boolean = false): Boolean = env.locked { service.voiceControl(if (timeout) 3 else 2) }

    private companion object {
        const val DIR_INIT = 0
        const val DIR_DOWN = 2
    }
}
