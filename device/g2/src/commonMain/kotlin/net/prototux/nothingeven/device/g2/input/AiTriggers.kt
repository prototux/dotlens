package net.prototux.nothingeven.device.g2.input

import g2.even_ai.EvenAIDataPackage
import g2.even_ai.eEvenAIEvent
import g2.even_ai.eEvenAILongPressDuration
import g2.even_ai.eEvenAIStatus
import g2.even_ai.eEvenAITriggerSource
import net.prototux.nothingeven.core.device.AiTrigger

/**
 * Even AI triggers on SID 7 (`even_ai.proto` 2.4.1). The firmware opens its own Even AI page and sends
 * CTRL WAKE_UP (`PROTOCOL_NATIVE.md` §1.4, verified by v1); 2.4.1 adds `triggerInfo.source` (voice, long-press,
 * menu) and, when a long press ends, EVENT LONG_PRESS with a short/long duration (`EvenAILongPressInfo`,
 * the app's `EvenAiInputMode` shortLongPress/longLongPress). The 2.4.1 fields are unverified on hardware.
 */
object AiTriggers {
    /** Null when [p] is no trigger (replies, heartbeats, VAD, other events). */
    fun decode(p: EvenAIDataPackage): AiTrigger? {
        p.ctrl?.takeIf { it.status == eEvenAIStatus.EVEN_AI_WAKE_UP }?.let { return AiTrigger(kindOf(it.triggerInfo?.source)) }
        val event = p.event?.takeIf { it.event == eEvenAIEvent.LONG_PRESS } ?: return null
        return when (event.longPressInfo?.durationType) {
            eEvenAILongPressDuration.LONG_PRESS_DURATION_SHORT -> AiTrigger(AiTrigger.Kind.ShortLongPress)
            eEvenAILongPressDuration.LONG_PRESS_DURATION_LONG -> AiTrigger(AiTrigger.Kind.LongLongPress)
            // A release without a duration says nothing the WAKE_UP did not already.
            eEvenAILongPressDuration.LONG_PRESS_DURATION_UNKNOWN, null -> null
        }
    }

    /** Firmware before 2.4.1 sends no trigger info; its WAKE_UP stays a wake-up, as v1 handled it. */
    private fun kindOf(source: eEvenAITriggerSource?): AiTrigger.Kind = when (source) {
        eEvenAITriggerSource.TRIGGER_SOURCE_LONG_PRESS -> AiTrigger.Kind.LongPress
        eEvenAITriggerSource.TRIGGER_SOURCE_MENU -> AiTrigger.Kind.Menu
        eEvenAITriggerSource.TRIGGER_SOURCE_VOICE, eEvenAITriggerSource.TRIGGER_SOURCE_UNKNOWN, null -> AiTrigger.Kind.WakeUp
    }
}
