package net.prototux.nothingeven.device.g2.input

import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutPattern

/** How the 2.4.1 firmware lets the phone set one cell of the shortcut matrix. */
enum class CellSetting {
    /** `APP_Send_Shortcut_Setting` (g2_setting f13): any [ShortcutAction]. */
    LongPressShortcut,

    /** No 2.4.1 setting message: the firmware's own default ("Default gestures"); only [ShortcutAction.None] fits. */
    Fixed,

    /** The pattern names a side that is not this source (press & hold left on the ring). */
    NotApplicable,
}

/** Whether the phone hears about a gesture (`e0-01`, `G2_BLE_PROTOCOL.md` §6.6). */
enum class Forwarding {
    /** Forwarded on a Hub page by stock firmware (§6.6 breadcrumb ground truth: CLICK 0, DOUBLE_CLICK 3). */
    Stock,

    /**
     * 2.4.1 has an event code (`OsEventTypeList` LONG_PRESS 9, LONG_PRESS_RELEASE 10), but stock firmware may
     * not send it: expectbugs §5 reports a "quit?" prompt instead, forwarded only by custom firmware.
     */
    Unverified,

    /** No 2.4.1 event code (custom firmware uses a private type 11 for tap-then-long-press, expectbugs §5). */
    None,
}

/** One cell of the G2 matrix. Every pattern on every source has one ([G2Gestures.cells]). */
data class GestureCell(
    val source: InputSource,
    val pattern: ShortcutPattern,
    val setting: CellSetting,
    val forwarding: Forwarding,
) {
    /**
     * The firmware handles the gesture itself and the phone may never see it: it can be configured, but no
     * feature may depend on receiving it.
     */
    val configureOnly: Boolean get() = forwarding != Forwarding.Stock

    fun accepts(action: ShortcutAction): Boolean = when (setting) {
        CellSetting.LongPressShortcut -> true
        CellSetting.Fixed, CellSetting.NotApplicable -> action == ShortcutAction.None
    }
}

/**
 * The G2 2.4.1 input matrix, from the app strings ("Default gestures": single tap select, double tap return;
 * "Long-press customization"; "Tap then long-press" opens the menu) and the 2.4.1 schema. All unverified on
 * hardware until capture C6 (PLAN §5 P3).
 */
object G2Gestures {
    val cells: List<GestureCell> = InputSource.entries.flatMap { source ->
        ShortcutPattern.entries.map { pattern -> GestureCell(source, pattern, setting(source, pattern), forwarding(pattern)) }
    }

    private val bySlot = cells.associateBy { it.source to it.pattern }

    fun cell(source: InputSource, pattern: ShortcutPattern): GestureCell = bySlot.getValue(source to pattern)

    private fun setting(source: InputSource, pattern: ShortcutPattern): CellSetting = when (pattern) {
        ShortcutPattern.LongPress -> CellSetting.LongPressShortcut
        ShortcutPattern.PressHoldLeft -> if (source == InputSource.LeftTouchpad) CellSetting.Fixed else CellSetting.NotApplicable
        ShortcutPattern.PressHoldRight -> if (source == InputSource.RightTouchpad) CellSetting.Fixed else CellSetting.NotApplicable
        // Tap-then-long-press is fixed to the menu ("New customization features coming soon"); the older
        // APP_Send_Gesture_Control_List (f10) has an unknown operationType numbering and is not sent.
        ShortcutPattern.SingleTap, ShortcutPattern.DoubleTap, ShortcutPattern.TripleTap,
        ShortcutPattern.TapThenLongPress -> CellSetting.Fixed
    }

    private fun forwarding(pattern: ShortcutPattern): Forwarding = when (pattern) {
        ShortcutPattern.SingleTap, ShortcutPattern.DoubleTap -> Forwarding.Stock
        // "Press & hold" is a long press held on one temple: the same LONG_PRESS / RELEASE codes.
        ShortcutPattern.LongPress, ShortcutPattern.PressHoldLeft, ShortcutPattern.PressHoldRight -> Forwarding.Unverified
        ShortcutPattern.TripleTap, ShortcutPattern.TapThenLongPress -> Forwarding.None
    }
}
