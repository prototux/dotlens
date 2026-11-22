package net.prototux.nothingeven.device.g2.input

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
 * A shortcut matrix as the 2.4.1 firmware takes it: one long-press action for one touchpad and one for the ring
 * (`APP_Send_Shortcut_Setting`). The app strings say so: "You can only customize one of your TouchPads",
 * "Choose a shortcut when outside of features", "Ring: During features". Every other cell is fixed ([G2Gestures]).
 *
 * [ShortcutAction.None] is the firmware default in every cell: SHORTCUT_APP_NONE is what "Reset all long-press
 * settings" sends ("Long-press settings will return to their default actions"), so a cell left out and a cell set
 * to None mean the same. An empty matrix resets both long-press shortcuts.
 */
class ShortcutPlan private constructor(val setting: APP_Send_Shortcut_Setting, val dominantHand: Hand?) {
    companion object {
        /**
         * `displayOffEnable` ("Enable while display is off?") is not in [ShortcutConfig]; the ring shortcut is
         * sent with it off, the schema default. Unverified on hardware.
         */
        const val RING_WHILE_DISPLAY_OFF = false

        /** Null when the firmware cannot express [configs]; [problem] says why. */
        fun of(configs: List<ShortcutConfig>): ShortcutPlan? {
            if (problem(configs) != null) return null
            val longPress = configs.filter { it.pattern == ShortcutPattern.LongPress && it.action != ShortcutAction.None }
            val pad = longPress.firstOrNull { it.source != InputSource.Ring }
            val ring = longPress.firstOrNull { it.source == InputSource.Ring }
            val setting = APP_Send_Shortcut_Setting(
                glasses = Shortcut_Glasses_Setting(
                    target = pad?.let { target(it.source) } ?: Shortcut_Glasses_Target.SHORTCUT_GLASSES_NONE,
                    application = applicationType(pad?.action ?: ShortcutAction.None),
                ),
                ring = Shortcut_Ring_Setting(
                    application = applicationType(ring?.action ?: ShortcutAction.None),
                    displayOffEnable = RING_WHILE_DISPLAY_OFF,
                ),
            )
            return ShortcutPlan(setting, configs.firstOrNull()?.dominantHand)
        }

        /** Why the firmware cannot express [configs], or null when it can. */
        fun problem(configs: List<ShortcutConfig>): String? {
            val twice = configs.groupBy { it.source to it.pattern }.filterValues { it.size > 1 }.keys.firstOrNull()
            if (twice != null) return "${twice.first} ${twice.second} is set twice"
            configs.firstOrNull { !G2Gestures.cell(it.source, it.pattern).accepts(it.action) }?.let {
                return "${it.source} ${it.pattern} is fixed by the firmware and cannot run ${it.action}"
            }
            val pads = configs.filter {
                it.pattern == ShortcutPattern.LongPress && it.source != InputSource.Ring && it.action != ShortcutAction.None
            }
            if (pads.size > 1) return "only one touchpad can have a long-press shortcut"
            if (configs.map { it.dominantHand }.toSet().size > 1) return "the cells disagree on the dominant hand"
            return null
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
