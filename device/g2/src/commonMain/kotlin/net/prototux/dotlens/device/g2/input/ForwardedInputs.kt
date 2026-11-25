package net.prototux.nothingeven.device.g2.input

import g2.evenhub.EventSourceType
import g2.evenhub.OsEventTypeList
import g2.evenhub.SendDeviceEvent
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import okio.ByteString

/**
 * Decodes the `e0-01 f1=2` input event (`G2_BLE_PROTOCOL.md` §6.6; 2.4.1 `SendDeviceEvent`) into [ForwardedInput].
 * List and text events carry no source; system events do ([sourceOf]), but [ForwardedInput] has no field for it.
 */
object ForwardedInputs {
    /** Null when the event carries no sub-message. */
    fun decode(event: SendDeviceEvent): ForwardedInput? {
        event.ListEvent?.let { list ->
            // 2.4.1 added EventType to list events; v1 only saw selects (type omitted, i.e. CLICK).
            return when (val code = eventCode(list.EventType, list.unknownFields, LIST_EVENT_TYPE)) {
                CLICK -> ForwardedInput.ListSelect(list.ContainerID, list.CurrentSelectItemIndex)
                else -> system(code)
            }
        }
        event.TextEvent?.let { text ->
            val code = eventCode(text.EventType, text.unknownFields, TEXT_EVENT_TYPE)
            val gesture = gestureOf(code) ?: return ForwardedInput.Other(code)
            return ForwardedInput.TextEvent(text.ContainerID, gesture)
        }
        val sys = event.SysEvent ?: return null
        return system(eventCode(sys.EventType, sys.unknownFields, SYS_EVENT_TYPE))
    }

    /** `EventSourceType`: 1 right temple, 2 ring, 3 left temple; null when the event does not say. */
    fun sourceOf(event: SendDeviceEvent): InputSource? = when (event.SysEvent?.EventSource) {
        EventSourceType.TOUCH_EVENT_FROM_GLASSES_R -> InputSource.RightTouchpad
        EventSourceType.TOUCH_EVENT_FROM_RING -> InputSource.Ring
        EventSourceType.TOUCH_EVENT_FROM_GLASSES_L -> InputSource.LeftTouchpad
        EventSourceType.TOUCH_EVENT_FORM_DUMMY_NULL, null -> null
    }

    /**
     * The raw `OsEventTypeList` code. Wire turns a value the schema lacks into the enum default (CLICK) and keeps
     * the number in the unknown fields; without this a custom-firmware code such as 11 would decode as a tap.
     */
    private fun eventCode(type: OsEventTypeList, unknown: ByteString, field: Int): Int {
        if (unknown.size == 0) return type.value
        val raw = ProtoPeek.topLevelVarints(unknown.toByteArray())?.get(field)
        return raw?.toInt() ?: type.value
    }

    private fun system(code: Int): ForwardedInput = when (OsEventTypeList.fromValue(code)) {
        OsEventTypeList.CLICK_EVENT -> ForwardedInput.Click
        OsEventTypeList.SCROLL_TOP_EVENT -> ForwardedInput.ScrollTop
        OsEventTypeList.SCROLL_BOTTOM_EVENT -> ForwardedInput.ScrollBottom
        OsEventTypeList.DOUBLE_CLICK_EVENT -> ForwardedInput.DoubleClick
        OsEventTypeList.FOREGROUND_ENTER_EVENT -> ForwardedInput.FgEnter
        OsEventTypeList.FOREGROUND_EXIT_EVENT -> ForwardedInput.FgExit
        OsEventTypeList.SYSTEM_EXIT_EVENT -> ForwardedInput.SystemExit
        // ABNORMAL_EXIT 6, IMU 8, LONG_PRESS 9, LONG_PRESS_RELEASE 10 and unknown codes: no ForwardedInput yet.
        else -> ForwardedInput.Other(code)
    }

    private fun gestureOf(code: Int): GestureKind? = when (OsEventTypeList.fromValue(code)) {
        OsEventTypeList.CLICK_EVENT -> GestureKind.Click
        OsEventTypeList.SCROLL_TOP_EVENT -> GestureKind.ScrollTop
        OsEventTypeList.SCROLL_BOTTOM_EVENT -> GestureKind.ScrollBottom
        OsEventTypeList.DOUBLE_CLICK_EVENT -> GestureKind.DoubleClick
        else -> null
    }

    /** `OsEventTypeList.ABNORMAL_EXIT_EVENT`: the page ended abnormally; like SYSTEM_EXIT it ends the page. */
    const val ABNORMAL_EXIT = 6

    private const val CLICK = 0
    private const val SYS_EVENT_TYPE = 1
    private const val TEXT_EVENT_TYPE = 3
    private const val LIST_EVENT_TYPE = 5
}
