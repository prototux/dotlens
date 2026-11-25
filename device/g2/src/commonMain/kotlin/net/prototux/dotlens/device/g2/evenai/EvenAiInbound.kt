package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAIDataPackage
import g2.even_ai.EvenAIEvent
import g2.even_ai.EvenAIHistory
import g2.even_ai.eEvenAIEvent
import g2.even_ai.eEvenAIHistoryPacketType
import g2.even_ai.eEvenAIStatus
import g2.even_ai.eEvenAIVADStatus
import net.prototux.nothingeven.core.device.EvenAiRequest

/**
 * Glasses -> phone Even AI notifies (`07-01`, `PROTOCOL_NATIVE.md` §1.1: CTRL, VAD_INFO and EVENT on 2.3.2;
 * 2.4.1 adds HISTORY requests). Wake-ups and long-press releases are decoded by `input/AiTriggers` as AiTrigger
 * events, not here.
 */
internal object EvenAiInbound {
    /** Null for frames the port does not act on (wake-ups, heartbeats, events with no meaning yet). */
    fun request(p: EvenAIDataPackage): EvenAiRequest? {
        p.ctrl?.let { return if (it.status == eEvenAIStatus.EVEN_AI_EXIT) EvenAiRequest.Closed else null }
        p.vadInfo?.let {
            return when (it.vadStatus) {
                eEvenAIVADStatus.VAD_END -> EvenAiRequest.SpeechEnded(timedOut = false)
                eEvenAIVADStatus.VAD_TIMEOUT -> EvenAiRequest.SpeechEnded(timedOut = true)
                eEvenAIVADStatus.VAD_START, eEvenAIVADStatus.VAD_STATUS_UNKNOWN -> null
            }
        }
        p.event?.let { return event(it) }
        p.history?.let { return history(it) }
        return null
    }

    /**
     * True when [p] carries something only 2.4.1 firmware sends: a session id, trigger info, a 2.4.1 event or
     * event payload, history or home. 2.3.2 firmware sends none of these.
     */
    fun isV241(p: EvenAIDataPackage): Boolean =
        p.sessionId != 0 || p.ctrl?.triggerInfo != null || p.history != null || p.homeInfo != null ||
            p.event?.let { it.event.value >= FIRST_241_EVENT || hasPayload(it) } == true

    private fun event(e: EvenAIEvent): EvenAiRequest? = when (e.event) {
        eEvenAIEvent.SCROLL, eEvenAIEvent.STREAM_COMPLETE, eEvenAIEvent.SINGLE_CLICK, eEvenAIEvent.DOUBLE_CLICK ->
            EvenAiRequest.Activity
        eEvenAIEvent.SKILL_ACTION_CONFIRM -> e.skillActionInfo?.let {
            EvenAiRequest.SkillConfirm(it.skillInstanceId, it.selectedActionIds)
        }
        eEvenAIEvent.SKILL_ACTION_CONFIRM_TIMEOUT -> e.skillActionConfirmTimeoutInfo?.let {
            EvenAiRequest.SkillTimeout(it.skillInstanceId)
        }
        eEvenAIEvent.SKILL_ACTION_CANCEL -> e.skillActionCancelInfo?.let { EvenAiRequest.SkillCancel(it.skillInstanceId) }
        eEvenAIEvent.SUGGESTION_CONFIRM -> e.suggestionConfirmInfo?.let { EvenAiRequest.SuggestionConfirm(it.suggestionId) }
        eEvenAIEvent.HOME_REQUEST -> EvenAiRequest.HomeRequested
        // LONG_PRESS is an AiTrigger (input/AiTriggers).
        eEvenAIEvent.LONG_PRESS, eEvenAIEvent.EVENT_NONE -> null
    }

    private fun history(h: EvenAIHistory): EvenAiRequest? = when (h.packetType) {
        eEvenAIHistoryPacketType.HISTORY_PAGE_REQUEST -> h.pageRequest?.let { EvenAiRequest.History(EvenAiHistoryWire.query(it)) }
        eEvenAIHistoryPacketType.HISTORY_DELETE_RECORD -> h.deleteRecord?.let { EvenAiRequest.DeleteRecord(it.id) }
        eEvenAIHistoryPacketType.HISTORY_DELETE_TOPIC -> h.deleteTopic?.let { EvenAiRequest.DeleteTopic(it.topicId) }
        // Items, ends and topic upserts are what the phone sends.
        eEvenAIHistoryPacketType.HISTORY_PAGE_ITEM, eEvenAIHistoryPacketType.HISTORY_PAGE_END,
        eEvenAIHistoryPacketType.HISTORY_TOPIC_UPSERT, eEvenAIHistoryPacketType.HISTORY_PACKET_UNKNOWN -> null
    }

    private fun hasPayload(e: EvenAIEvent): Boolean =
        e.longPressInfo != null || e.skillActionInfo != null || e.skillActionConfirmTimeoutInfo != null ||
            e.skillActionCancelInfo != null || e.suggestionConfirmInfo != null

    /** `SINGLE_CLICK = 3` is the first event added in 2.4.1 (`even_ai.proto`). */
    private const val FIRST_241_EVENT = 3
}
