package net.prototux.nothingeven.core.sim.input

import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.sim.GlassesView
import net.prototux.nothingeven.core.sim.LongPressView

/** Where the wearer is when making a gesture; the 2.4.1 firmware acts differently in each. */
enum class InputContext { Dashboard, DisplayOff, Feature, HubPage }

/** What the simulated firmware does on a gesture. */
sealed interface FirmwareAction {
    /** A configured or default shortcut opens a native app. */
    data class Opens(val app: ShortcutAction) : FirmwareAction

    /** "Single tap: Select". */
    data object Select : FirmwareAction

    /** "Double tap: Return, Wake display". */
    data object Back : FirmwareAction

    /** The running feature handles it (Terminal "Tap & hold to input", Even AI hold to speak). */
    data object FeatureControl : FirmwareAction

    /** "Tap then long-press while a feature is running to access a contextual menu". */
    data object FeatureMenu : FirmwareAction

    /** Stock firmware on a Hub page: a long press opens a "quit?" prompt (expectbugs §5). */
    data object ExitPrompt : FirmwareAction

    /** Nothing documented happens. */
    data object NoAction : FirmwareAction
}

/**
 * The firmware's side of the shortcut matrix, from what the glasses were sent ([GlassesView.longPress]) and the
 * 2.4.1 app strings. Shortcut numbers are decoded here by hand from `g2_setting.proto`, not with :device:g2's
 * mapping (I13: the sim is an independent model). Everything here is unverified on hardware until capture C6.
 */
object FirmwareGestures {
    /**
     * What a long press does when no shortcut is set (SHORTCUT_APP_NONE, "return to their default actions"):
     * opens Even AI (`PROTOCOL_NATIVE.md` §1.4). Unverified on hardware.
     */
    val DEFAULT_LONG_PRESS = ShortcutAction.EvenAi

    /** `ShortcutApplicationType` 0..10 (`g2_setting.proto`); 11 SHORTCUT_APP_NOTE has no [ShortcutAction]. */
    private val APPS = listOf(
        ShortcutAction.None, ShortcutAction.EvenAi, ShortcutAction.Menu, ShortcutAction.QuickNote,
        ShortcutAction.QuickList, ShortcutAction.Notification, ShortcutAction.Conversate, ShortcutAction.Translate,
        ShortcutAction.Teleprompt, ShortcutAction.Navigate, ShortcutAction.Terminal,
    )

    /** `Shortcut_Glasses_Target`: 1 left, 2 right. */
    private const val TARGET_LEFT = 1
    private const val TARGET_RIGHT = 2

    fun action(view: GlassesView, source: InputSource, pattern: ShortcutPattern, context: InputContext): FirmwareAction =
        when (pattern) {
            ShortcutPattern.SingleTap -> FirmwareAction.Select
            ShortcutPattern.DoubleTap -> FirmwareAction.Back
            ShortcutPattern.TripleTap -> FirmwareAction.NoAction
            ShortcutPattern.LongPress -> longPress(view.longPress, source, context)
            // "Now you can use Tap then long-press to open the menu, even while the display is off."
            ShortcutPattern.TapThenLongPress ->
                if (context.inFeature()) FirmwareAction.FeatureMenu else FirmwareAction.Opens(ShortcutAction.Menu)
            ShortcutPattern.PressHoldLeft -> if (source == InputSource.LeftTouchpad) hold(context) else FirmwareAction.NoAction
            ShortcutPattern.PressHoldRight -> if (source == InputSource.RightTouchpad) hold(context) else FirmwareAction.NoAction
        }

    private fun longPress(lp: LongPressView?, source: InputSource, context: InputContext): FirmwareAction {
        if (context == InputContext.HubPage) return FirmwareAction.ExitPrompt
        return if (source == InputSource.Ring) ringLongPress(lp, context) else touchpadLongPress(lp, source, context)
    }

    /** "Custom Long-press using the ring will only work while no features are running or on the Dashboard." */
    private fun ringLongPress(lp: LongPressView?, context: InputContext): FirmwareAction = when {
        context == InputContext.Feature -> FirmwareAction.FeatureControl
        context == InputContext.DisplayOff && lp?.ringWhileDisplayOff != true -> FirmwareAction.NoAction
        else -> opens(lp?.ringApp ?: 0)
    }

    /**
     * The shortcut touchpad runs its shortcut; "the other one will behave as normal and will allow long-presses to
     * be used on feature specific interactions".
     */
    private fun touchpadLongPress(lp: LongPressView?, source: InputSource, context: InputContext): FirmwareAction {
        val target = if (source == InputSource.LeftTouchpad) TARGET_LEFT else TARGET_RIGHT
        return when {
            lp != null && lp.glassesTarget == target -> opens(lp.glassesApp)
            context == InputContext.Feature -> FirmwareAction.FeatureControl
            else -> opens(0)
        }
    }

    private fun hold(context: InputContext): FirmwareAction = when (context) {
        InputContext.Feature -> FirmwareAction.FeatureControl
        InputContext.HubPage -> FirmwareAction.ExitPrompt
        InputContext.Dashboard, InputContext.DisplayOff -> FirmwareAction.NoAction
    }

    private fun opens(app: Int): FirmwareAction {
        val action = APPS.getOrNull(app) ?: return FirmwareAction.NoAction
        return FirmwareAction.Opens(if (action == ShortcutAction.None) DEFAULT_LONG_PRESS else action)
    }

    private fun InputContext.inFeature() = this == InputContext.Feature || this == InputContext.HubPage
}
