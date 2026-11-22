package net.prototux.nothingeven.device.g2.protocol

import g2.g2_setting.APP_Send_Shortcut_Setting
import g2.g2_setting.ShortcutApplicationType
import g2.g2_setting.Shortcut_Glasses_Setting
import g2.g2_setting.Shortcut_Glasses_Target
import g2.g2_setting.Shortcut_Ring_Setting
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern

/**
 * A shortcut list as the 2.4.1 firmware takes it: one long-press action for one touchpad and one for the ring
 * (`APP_Send_Shortcut_Setting`). The app strings say so: "You can only customize one of your TouchPads",
 * "Choose a shortcut when outside of features", "Ring: During features". The other patterns are the fixed
 * "Default gestures" (single tap scroll, double tap select/return); tap-then-long-press has no message yet.
 *
 * The older `APP_Send_Gesture_Control_List` (f10) is not used: its `operationType`/`screenOn` numbering is
 * unknown and 2.4.1 configures long-press through f13.
 */
class ShortcutPlan private constructor(val setting: APP_Send_Shortcut_Setting, val dominantHand: Hand?) {
    companion object {
        /**
         * `displayOffEnable` ("Enable while display is off?") is not in [ShortcutConfig]; the ring shortcut is
         * sent with it off, the schema default. Unverified on hardware.
         */
        const val RING_WHILE_DISPLAY_OFF = false

        /**
         * Null when the firmware cannot express [configs]: a pattern other than long-press, both touchpads,
         * two entries for one source, or entries that disagree on the dominant hand. An empty list resets both
         * shortcuts to none ("Reset all long-press settings").
         */
        fun of(configs: List<ShortcutConfig>): ShortcutPlan? {
            if (configs.any { it.pattern != ShortcutPattern.LongPress }) return null
            val (ring, pads) = configs.partition { it.source == InputSource.Ring }
            if (ring.size > 1 || pads.size > 1) return null
            val hands = configs.map { it.dominantHand }.toSet()
            if (hands.size > 1) return null
            val pad = pads.singleOrNull()
            val setting = APP_Send_Shortcut_Setting(
                glasses = Shortcut_Glasses_Setting(
                    target = pad?.takeIf { it.action != ShortcutAction.None }?.let { target(it.source) }
                        ?: Shortcut_Glasses_Target.SHORTCUT_GLASSES_NONE,
                    application = applicationType(pad?.action ?: ShortcutAction.None),
                ),
                ring = Shortcut_Ring_Setting(
                    application = applicationType(ring.singleOrNull()?.action ?: ShortcutAction.None),
                    displayOffEnable = RING_WHILE_DISPLAY_OFF,
                ),
            )
            return ShortcutPlan(setting, hands.singleOrNull())
        }

        private fun target(source: InputSource): Shortcut_Glasses_Target = when (source) {
            InputSource.LeftTouchpad -> Shortcut_Glasses_Target.SHORTCUT_GLASSES_LEFT
            InputSource.RightTouchpad -> Shortcut_Glasses_Target.SHORTCUT_GLASSES_RIGHT
            InputSource.Ring -> error("the ring has no glasses target")
        }

        /** [ShortcutAction] mirrors 2.4.1 `ShortcutApplicationType` (SHORTCUT_APP_NOTE has no action yet). */
        fun applicationType(action: ShortcutAction): ShortcutApplicationType = when (action) {
            ShortcutAction.None -> ShortcutApplicationType.SHORTCUT_APP_NONE
            ShortcutAction.EvenAi -> ShortcutApplicationType.SHORTCUT_APP_EVEN_AI
            ShortcutAction.Menu -> ShortcutApplicationType.SHORTCUT_APP_MENU
            ShortcutAction.QuickNote -> ShortcutApplicationType.SHORTCUT_APP_QUICK_NOTE
            ShortcutAction.QuickList -> ShortcutApplicationType.SHORTCUT_APP_QUICKLIST
            ShortcutAction.Notification -> ShortcutApplicationType.SHORTCUT_APP_NOTIFICATION
            ShortcutAction.Conversate -> ShortcutApplicationType.SHORTCUT_APP_CONVERSATE
            ShortcutAction.Translate -> ShortcutApplicationType.SHORTCUT_APP_TRANSLATE
            ShortcutAction.Teleprompt -> ShortcutApplicationType.SHORTCUT_APP_TELEPROMPT
            ShortcutAction.Navigate -> ShortcutApplicationType.SHORTCUT_APP_NAVIGATE
            ShortcutAction.Terminal -> ShortcutApplicationType.SHORTCUT_APP_TERMINAL
        }
    }
}
