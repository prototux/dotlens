package net.prototux.nothingeven.ui.glasses

import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern

data class ShortcutSlot(val source: InputSource, val pattern: ShortcutPattern) {
    val kind: SlotKind get() = SlotKind.of(pattern)
    val touchpad: Boolean get() = source != InputSource.Ring
}

/**
 * What one cell of the matrix can do with the 2.4.1 firmware. Source: the 2.4.1 app strings ("Default
 * gestures": single tap Select, double tap Return/Wake display; "Long-press customization"; "You can only
 * customize one of your TouchPads") and :device:g2 `ShortcutPlan`, which sends long-press only.
 *
 * Configure-only cells are never something a feature may wait for: the stock firmware runs them itself and,
 * as far as known, does not forward them to the phone (custom firmware does, `expectbugs_report.md` §5).
 * Unverified on hardware (capture C6).
 */
enum class SlotKind {
    /** A fixed system gesture; on the app's own pages it is forwarded as input (click, double click). */
    Default,

    /** Configure-only: a shortcut the firmware runs by itself. */
    Shortcut,

    /** Configure-only and not settable: no 2.4.1 message sets it (tap-then-long-press, newer ring firmware). */
    Unsettable,
    ;

    val configureOnly: Boolean get() = this != Default
    val editable: Boolean get() = this == Shortcut

    companion object {
        fun of(pattern: ShortcutPattern): SlotKind = when (pattern) {
            ShortcutPattern.SingleTap, ShortcutPattern.DoubleTap -> Default
            ShortcutPattern.LongPress -> Shortcut
            else -> Unsettable
        }
    }
}

/**
 * Every gesture pattern on every source (PLAN §4b "shortcut matrix"); only the [SlotKind.Shortcut] cells carry
 * an action and only they are sent. At most one touchpad has a shortcut: setting one clears the other.
 */
data class ShortcutMatrix(val actions: Map<ShortcutSlot, ShortcutAction>, val dominantHand: Hand) {
    fun action(slot: ShortcutSlot): ShortcutAction = actions[slot] ?: ShortcutAction.None

    /** Ignored for a cell that is not editable. */
    fun with(slot: ShortcutSlot, action: ShortcutAction): ShortcutMatrix {
        if (!slot.kind.editable) return this
        val cleared = if (slot.touchpad && action != ShortcutAction.None) {
            actions.filterKeys { !(it.touchpad && it.pattern == slot.pattern && it != slot) }
        } else {
            actions
        }
        return copy(actions = cleared + (slot to action))
    }

    /**
     * What the firmware takes: the ring's long-press and the one touchpad with a shortcut (none when neither has
     * one), all with [dominantHand]. The ring entry is always there, so the dominant hand is always sent.
     */
    fun toConfigs(): List<ShortcutConfig> = SLOTS
        .filter { it.kind.editable && (!it.touchpad || action(it) != ShortcutAction.None) }
        .map { ShortcutConfig(it.source, it.pattern, action(it), dominantHand) }

    companion object {
        val SLOTS: List<ShortcutSlot> =
            InputSource.entries.flatMap { source -> ShortcutPattern.entries.map { ShortcutSlot(source, it) } }

        /**
         * Cells the glasses did not report are [ShortcutAction.None]; entries for cells that are not editable are
         * dropped. The dominant hand comes from the first config (default right).
         */
        fun from(configs: List<ShortcutConfig>): ShortcutMatrix = ShortcutMatrix(
            actions = configs.map { ShortcutSlot(it.source, it.pattern) to it.action }.filter { it.first.kind.editable }.toMap(),
            dominantHand = configs.firstOrNull()?.dominantHand ?: Hand.Right,
        )
    }
}
