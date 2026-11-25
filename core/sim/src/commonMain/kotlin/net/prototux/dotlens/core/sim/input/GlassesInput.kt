package net.prototux.nothingeven.core.sim.input

import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.SimWorld

/** What one gesture did: the firmware's own action and what reached the phone. */
data class GestureResult(val action: FirmwareAction, val forwarded: List<ForwardedInput>, val aiTriggered: Boolean)

/**
 * The wearer's hands on [glasses]: gestures run through the [FirmwareGestures] matrix, the frames the firmware
 * would send go to the phone. [customFirmware] forwards long presses (`e0-01` codes 9 and 10) and
 * tap-then-long-press (private code 11) the way expectbugs §5 describes custom firmware; stock forwards only taps.
 * Wear events are [GlassesSim.setWorn].
 */
class GlassesInput(
    private val world: SimWorld,
    private val glasses: GlassesSim,
    private val customFirmware: Boolean = false,
) {
    fun action(source: InputSource, pattern: ShortcutPattern, context: InputContext = InputContext.Dashboard): FirmwareAction =
        FirmwareGestures.action(glasses.view.value, source, pattern, context)

    /**
     * Makes the gesture. On a Hub page the forwarded events go out as `e0-01` from the right lens (dropped when no
     * page is up, see [GlassesSim.input]), unless the gesture does nothing there (press & hold on the other side);
     * an Even AI shortcut sends CTRL WAKE_UP with a long-press trigger.
     */
    suspend fun gesture(source: InputSource, pattern: ShortcutPattern, context: InputContext = InputContext.Dashboard): GestureResult {
        val action = action(source, pattern, context)
        world.env.locked { glasses.firmware.note(null, "gesture $source $pattern in $context: $action") }
        val forwards = context == InputContext.HubPage && action != FirmwareAction.NoAction
        val forwarded = if (forwards) forwardedFor(pattern).filter { glasses.input(it, source) } else emptyList()
        val ai = action == FirmwareAction.Opens(ShortcutAction.EvenAi) && wakeEvenAi(TRIGGER_LONG_PRESS)
        return GestureResult(action, forwarded, ai)
    }

    /** "Hey Even": CTRL WAKE_UP with `triggerInfo.source` VOICE. */
    suspend fun sayHeyEven(): Boolean = wakeEvenAi(TRIGGER_VOICE)

    /** Even AI picked in the launcher: CTRL WAKE_UP with `triggerInfo.source` MENU. */
    suspend fun openEvenAiFromMenu(): Boolean = wakeEvenAi(TRIGGER_MENU)

    /** The long press that opened Even AI ends: EVENT LONG_PRESS with `longPressInfo.durationType` short or long. */
    suspend fun releaseLongPress(long: Boolean): Boolean {
        val info = PbWriter().varint(1, if (long) DURATION_LONG else DURATION_SHORT)
        return pushEvenAi(PbWriter().varint(1, CMD_EVENT), EVENT_FIELD, PbWriter().varint(1, EVENT_LONG_PRESS).msg(3, info))
    }

    private fun forwardedFor(pattern: ShortcutPattern): List<ForwardedInput> = when (pattern) {
        ShortcutPattern.SingleTap -> listOf(ForwardedInput.Click)
        ShortcutPattern.DoubleTap -> listOf(ForwardedInput.DoubleClick)
        ShortcutPattern.LongPress, ShortcutPattern.PressHoldLeft, ShortcutPattern.PressHoldRight ->
            if (customFirmware) listOf(ForwardedInput.Other(LONG_PRESS), ForwardedInput.Other(LONG_PRESS_RELEASE)) else emptyList()
        ShortcutPattern.TapThenLongPress -> if (customFirmware) listOf(ForwardedInput.Other(CFW_TAP_THEN_LONG_PRESS)) else emptyList()
        ShortcutPattern.TripleTap -> emptyList()
    }

    /** `EvenAIDataPackage{1 CTRL, 2 magic, 3 ctrl{1 status WAKE_UP, 3 triggerInfo{1 source}}}` (`even_ai.proto`). */
    private suspend fun wakeEvenAi(source: Int): Boolean {
        val ctrl = PbWriter().varint(1, STATUS_WAKE_UP).msg(3, PbWriter().varint(1, source))
        return pushEvenAi(PbWriter().varint(1, CMD_CTRL), CTRL_FIELD, ctrl)
    }

    private suspend fun pushEvenAi(head: PbWriter, field: Int, body: PbWriter): Boolean = world.env.locked {
        val frame = head.varint(2, glasses.firmware.nextDeviceMagic()).msg(field, body)
        glasses.right.push(G2Svc.notify(EVEN_AI), frame.toByteArray())
    }

    private companion object {
        const val EVEN_AI = 0x07 // service_id_def.proto UI_FOREGROUND_EVEN_AI_ID
        const val CMD_CTRL = 1
        const val CMD_EVENT = 8
        const val CTRL_FIELD = 3
        const val EVENT_FIELD = 10
        const val STATUS_WAKE_UP = 1
        const val EVENT_LONG_PRESS = 5
        const val TRIGGER_VOICE = 1
        const val TRIGGER_LONG_PRESS = 2
        const val TRIGGER_MENU = 3
        const val DURATION_SHORT = 1
        const val DURATION_LONG = 2

        /** `OsEventTypeList` 2.4.1. */
        const val LONG_PRESS = 9
        const val LONG_PRESS_RELEASE = 10

        /** expectbugs §5: custom firmware's private event type for tap-then-long-press. */
        const val CFW_TAP_THEN_LONG_PRESS = 11
    }
}
