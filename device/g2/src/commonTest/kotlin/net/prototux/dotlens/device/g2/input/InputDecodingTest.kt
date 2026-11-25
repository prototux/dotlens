package net.prototux.nothingeven.device.g2.input

import g2.even_ai.EvenAIControl
import g2.even_ai.EvenAIDataPackage
import g2.even_ai.EvenAIEvent
import g2.even_ai.EvenAILongPressInfo
import g2.even_ai.EvenAITriggerInfo
import g2.even_ai.eEvenAICommandId
import g2.even_ai.eEvenAIEvent
import g2.even_ai.eEvenAILongPressDuration
import g2.even_ai.eEvenAIStatus
import g2.even_ai.eEvenAITriggerSource
import g2.evenhub.EventSourceType
import g2.evenhub.List_ItemEvent
import g2.evenhub.OsEventTypeList
import g2.evenhub.SendDeviceEvent
import g2.evenhub.Sys_ItemEvent
import g2.evenhub.Text_ItemEvent
import g2.onboarding.OnboardingDataPackage
import g2.onboarding.OnboardingEvent
import g2.onboarding.eOnboardingCommandId
import g2.onboarding.eOnboardingEvent
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InputDecodingTest {
    private fun sys(type: OsEventTypeList, source: EventSourceType = EventSourceType.TOUCH_EVENT_FORM_DUMMY_NULL) =
        SendDeviceEvent(SysEvent = Sys_ItemEvent(EventType = type, EventSource = source))

    @Test
    fun everySystemCodeOf241Decodes() {
        val expected = mapOf(
            OsEventTypeList.CLICK_EVENT to ForwardedInput.Click,
            OsEventTypeList.SCROLL_TOP_EVENT to ForwardedInput.ScrollTop,
            OsEventTypeList.SCROLL_BOTTOM_EVENT to ForwardedInput.ScrollBottom,
            OsEventTypeList.DOUBLE_CLICK_EVENT to ForwardedInput.DoubleClick,
            OsEventTypeList.FOREGROUND_ENTER_EVENT to ForwardedInput.FgEnter,
            OsEventTypeList.FOREGROUND_EXIT_EVENT to ForwardedInput.FgExit,
            OsEventTypeList.ABNORMAL_EXIT_EVENT to ForwardedInput.Other(6),
            OsEventTypeList.SYSTEM_EXIT_EVENT to ForwardedInput.SystemExit,
            OsEventTypeList.IMU_DATA_REPORT to ForwardedInput.Other(8),
            OsEventTypeList.LONG_PRESS_EVENT to ForwardedInput.Other(9),
            OsEventTypeList.LONG_PRESS_RELEASE_EVENT to ForwardedInput.Other(10),
        )
        assertEquals(OsEventTypeList.entries.toSet(), expected.keys, "a new 2.4.1 code needs a row here")
        // Through the wire, as the glasses send it (proto3 omits CLICK = 0).
        for ((type, input) in expected) {
            assertEquals(input, ForwardedInputs.decode(SendDeviceEvent.ADAPTER.decode(sys(type).encode())), "$type")
        }
    }

    @Test
    fun aCodeThe241SchemaLacksIsNotATap() {
        // Wire decodes an unknown enum value as the default (CLICK); custom firmware sends 11 for tap-then-long-press.
        val raw = PbWriter().message(3, PbWriter().varint(1, 11).varint(2, 2)).encode()
        val event = SendDeviceEvent.ADAPTER.decode(raw)
        assertEquals(ForwardedInput.Other(11), ForwardedInputs.decode(event))
        assertEquals(InputSource.Ring, ForwardedInputs.sourceOf(event))
    }

    @Test
    fun systemEventsCarryTheirSourceListAndTextEventsDoNot() {
        assertEquals(InputSource.RightTouchpad, ForwardedInputs.sourceOf(sys(OsEventTypeList.CLICK_EVENT, EventSourceType.TOUCH_EVENT_FROM_GLASSES_R)))
        assertEquals(InputSource.LeftTouchpad, ForwardedInputs.sourceOf(sys(OsEventTypeList.CLICK_EVENT, EventSourceType.TOUCH_EVENT_FROM_GLASSES_L)))
        assertNull(ForwardedInputs.sourceOf(sys(OsEventTypeList.CLICK_EVENT)))
        assertNull(ForwardedInputs.sourceOf(SendDeviceEvent(ListEvent = List_ItemEvent(ContainerID = 2))))
    }

    @Test
    fun listAndTextEvents() {
        assertEquals(
            ForwardedInput.ListSelect(2, 4),
            ForwardedInputs.decode(SendDeviceEvent(ListEvent = List_ItemEvent(ContainerID = 2, ContainerName = "menu", CurrentSelectItemIndex = 4))),
        )
        assertEquals(
            ForwardedInput.DoubleClick,
            ForwardedInputs.decode(SendDeviceEvent(ListEvent = List_ItemEvent(ContainerID = 2, EventType = OsEventTypeList.DOUBLE_CLICK_EVENT))),
        )
        assertEquals(
            ForwardedInput.TextEvent(1, GestureKind.ScrollTop),
            ForwardedInputs.decode(SendDeviceEvent(TextEvent = Text_ItemEvent(ContainerID = 1, ContainerName = "nav", EventType = OsEventTypeList.SCROLL_TOP_EVENT))),
        )
        assertEquals(
            ForwardedInput.Other(9),
            ForwardedInputs.decode(SendDeviceEvent(TextEvent = Text_ItemEvent(ContainerID = 1, EventType = OsEventTypeList.LONG_PRESS_EVENT))),
        )
        assertNull(ForwardedInputs.decode(SendDeviceEvent()))
    }

    private fun wake(source: eEvenAITriggerSource?) = EvenAIDataPackage(
        commandId = eEvenAICommandId.CTRL,
        ctrl = EvenAIControl(status = eEvenAIStatus.EVEN_AI_WAKE_UP, triggerInfo = source?.let { EvenAITriggerInfo(source = it) }),
    )

    private fun release(duration: eEvenAILongPressDuration?) = EvenAIDataPackage(
        commandId = eEvenAICommandId.EVENT,
        event = EvenAIEvent(event = eEvenAIEvent.LONG_PRESS, longPressInfo = duration?.let { EvenAILongPressInfo(durationType = it) }),
    )

    @Test
    fun evenAiTriggersFollowThe241TriggerSource() {
        assertEquals(AiTrigger(AiTrigger.Kind.WakeUp), AiTriggers.decode(wake(eEvenAITriggerSource.TRIGGER_SOURCE_VOICE)))
        assertEquals(AiTrigger(AiTrigger.Kind.LongPress), AiTriggers.decode(wake(eEvenAITriggerSource.TRIGGER_SOURCE_LONG_PRESS)))
        assertEquals(AiTrigger(AiTrigger.Kind.Menu), AiTriggers.decode(wake(eEvenAITriggerSource.TRIGGER_SOURCE_MENU)))
        assertEquals(AiTrigger(AiTrigger.Kind.WakeUp), AiTriggers.decode(wake(null)), "older firmware: no trigger info")
        val roundTripped = EvenAIDataPackage.ADAPTER.decode(wake(eEvenAITriggerSource.TRIGGER_SOURCE_MENU).encode())
        assertEquals(AiTrigger(AiTrigger.Kind.Menu), AiTriggers.decode(roundTripped))
    }

    @Test
    fun aLongPressReleaseSaysShortOrLong() {
        assertEquals(AiTrigger(AiTrigger.Kind.ShortLongPress), AiTriggers.decode(release(eEvenAILongPressDuration.LONG_PRESS_DURATION_SHORT)))
        assertEquals(AiTrigger(AiTrigger.Kind.LongLongPress), AiTriggers.decode(release(eEvenAILongPressDuration.LONG_PRESS_DURATION_LONG)))
        assertNull(AiTriggers.decode(release(null)))
    }

    @Test
    fun otherEvenAiTrafficIsNoTrigger() {
        assertNull(AiTriggers.decode(EvenAIDataPackage(commandId = eEvenAICommandId.CTRL, ctrl = EvenAIControl(status = eEvenAIStatus.EVEN_AI_EXIT))))
        assertNull(AiTriggers.decode(EvenAIDataPackage(commandId = eEvenAICommandId.EVENT, event = EvenAIEvent(event = eEvenAIEvent.SINGLE_CLICK))))
        assertNull(AiTriggers.decode(EvenAIDataPackage(commandId = eEvenAICommandId.HEARTBEAT)))
    }

    private fun wear(event: eOnboardingEvent, param: Int) =
        OnboardingDataPackage(commandId = eOnboardingCommandId.EVENT, event = OnboardingEvent(event = event, eventParam = param))

    @Test
    fun wearReports() {
        assertEquals(true, WearEvents.decode(wear(eOnboardingEvent.GLS_WEAR_STATUS, 1)))
        assertEquals(false, WearEvents.decode(wear(eOnboardingEvent.GLS_WEAR_STATUS, 0)))
        assertNull(WearEvents.decode(wear(eOnboardingEvent.UNKNOWN_EVENT, 1)))
        assertNull(WearEvents.decode(OnboardingDataPackage(commandId = eOnboardingCommandId.EVENT)))
    }
}
