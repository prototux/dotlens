package net.prototux.nothingeven.core.device

/**
 * Gesture patterns as named in the 2.4.1 app strings (single_tap, double_tap, triple_tap, long_press,
 * tap_then_long_press, press_hold_left, press_hold_right). Which of them stock firmware forwards or lets the app
 * configure is in :device:g2 (`G2Gestures`).
 */
enum class ShortcutPattern { SingleTap, DoubleTap, TripleTap, LongPress, TapThenLongPress, PressHoldLeft, PressHoldRight }

/** Mirrors 2.4.1 `ShortcutApplicationType` without its wire numbers (those live in :device:g2). */
enum class ShortcutAction {
    None, EvenAi, Menu, QuickNote, QuickList, Notification, Conversate, Translate, Teleprompt, Navigate, Terminal,
}

/** What the firmware does by itself on a pattern (G2: `APP_Send_Gesture_Control`, set via [SettingsPort]). */
data class ShortcutConfig(
    val source: InputSource,
    val pattern: ShortcutPattern,
    val action: ShortcutAction,
    val dominantHand: Hand,
)
