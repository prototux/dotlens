package net.prototux.nothingeven.core.sim.evenai

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.CMD_EVENT
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.CMD_HISTORY
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.CMD_VAD
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.F_EVENT
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.F_HISTORY
import net.prototux.nothingeven.core.sim.evenai.EvenAiService.Companion.F_VAD

/**
 * The wearer on the Even AI popup of a [net.prototux.nothingeven.core.sim.GlassesSim]: wake it, speak, pick
 * suggestions and card actions, page the history, close it. Each call returns false when nobody is connected
 * to the right lens. [view] is what the popup shows and which rules the phone broke.
 */
class EvenAiSim internal constructor(private val env: SimEnv, private val service: EvenAiService) {
    val view: StateFlow<EvenAiView> = service.view.asStateFlow()

    /** Before connecting: the schema the simulated firmware speaks. */
    suspend fun speak(schema: EvenAiSchema) = env.locked { service.schema = schema }

    /** Long press, "Hey Even" or the menu (`triggerInfo.source` 2, 1, 3; 2.3.2 sends no source). */
    suspend fun wake(source: Int = SOURCE_LONG_PRESS): Boolean = env.locked { service.wake(source) }

    /** The on-glasses VAD: end of speech, or nothing heard ([timedOut]). */
    suspend fun speechEnded(timedOut: Boolean = false): Boolean =
        env.locked { service.notify(CMD_VAD, F_VAD, PbWriter().varint(1, if (timedOut) VAD_TIMEOUT else VAD_END)) }

    /** A double tap or exit on the glasses: CTRL EXIT notify. */
    suspend fun close(): Boolean = env.locked {
        service.close(byFirmware = false, why = "the wearer closed it")
        true
    }

    suspend fun scroll(): Boolean = event(EvenAiService.EVENT_SCROLL)

    suspend fun requestHome(): Boolean = event(EvenAiService.EVENT_HOME_REQUEST)

    suspend fun pickSuggestion(id: Int): Boolean = event(EvenAiService.EVENT_SUGGESTION_CONFIRM, SUGGESTION_INFO, PbWriter().varint(1, id))

    /** Confirms the card on screen with [selected] action ids. */
    suspend fun confirmCard(vararg selected: Int): Boolean {
        val info = PbWriter().varint(1, cardInstance())
        selected.forEach { info.varint(2, it) }
        return event(EvenAiService.EVENT_SKILL_CONFIRM, SKILL_ACTION_INFO, info)
    }

    suspend fun cancelCard(): Boolean = event(EvenAiService.EVENT_SKILL_CANCEL, SKILL_CANCEL_INFO, PbWriter().varint(1, cardInstance()))

    suspend fun timeOutCard(): Boolean = event(EvenAiService.EVENT_SKILL_TIMEOUT, SKILL_TIMEOUT_INFO, PbWriter().varint(1, cardInstance()))

    /** HISTORY PAGE_REQUEST `{1 requestId, 2 direction (1 latest, 2 older, 3 newer), 3 anchorId, 4 maxRecords}`. */
    suspend fun requestHistory(requestId: Int, direction: Int = LATEST, anchor: Long = 0, max: Int = 10): Boolean {
        val request = PbWriter().varint(1, requestId).varint(2, direction).varint(3, anchor).varint(4, max)
        return history(EvenAiService.HISTORY_PAGE_REQUEST, 2, request)
    }

    suspend fun deleteRecord(id: Long): Boolean = history(EvenAiService.HISTORY_DELETE_RECORD, 6, PbWriter().varint(1, id))

    suspend fun deleteTopic(id: Long): Boolean = history(EvenAiService.HISTORY_DELETE_TOPIC, 8, PbWriter().varint(1, id))

    private fun cardInstance(): Int = service.view.value.card?.instance ?: 0

    private suspend fun event(type: Int, field: Int? = null, info: PbWriter? = null): Boolean = env.locked {
        val event = PbWriter().varint(1, type)
        if (field != null && info != null) event.msg(field, info)
        service.notify(CMD_EVENT, F_EVENT, event)
    }

    private suspend fun history(type: Int, field: Int, body: PbWriter): Boolean = env.locked {
        service.notify(CMD_HISTORY, F_HISTORY, PbWriter().varint(1, type).msg(field, body))
    }

    companion object {
        const val SOURCE_VOICE = 1
        const val SOURCE_LONG_PRESS = 2
        const val SOURCE_MENU = 3

        const val LATEST = 1
        const val OLDER = 2
        const val NEWER = 3

        private const val VAD_END = 2
        private const val VAD_TIMEOUT = 3

        /** `EvenAIEvent` payload fields (2.4.1). */
        private const val SKILL_ACTION_INFO = 4
        private const val SKILL_TIMEOUT_INFO = 5
        private const val SKILL_CANCEL_INFO = 6
        private const val SUGGESTION_INFO = 7
    }
}
