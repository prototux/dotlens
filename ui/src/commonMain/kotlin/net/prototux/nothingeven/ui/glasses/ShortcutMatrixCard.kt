package net.prototux.nothingeven.ui.glasses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.theme.ThemedButton

/**
 * Every pattern on every source (left/right temple, ring), with Apply/Revert for the whole matrix. Fixed
 * gestures show their function; configure-only cells say that the app is not told about them.
 */
@Composable
internal fun ShortcutMatrixCard(ui: GlassesSettingsUi, model: GlassesSettingsModel) {
    SectionCard("Shortcuts") {
        SupportingText("The glasses run these themselves. Changes are sent together with Apply.")
        SupportingText("Only one TouchPad can carry a long-press shortcut; the other keeps its feature functions.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Dominant hand", style = MaterialTheme.typography.bodyLarge)
            Hand.entries.forEach { hand ->
                FilterChip(
                    selected = ui.shortcuts.dominantHand == hand,
                    onClick = { model.setDominantHand(hand) },
                    label = { Text(hand.name) },
                )
            }
        }
        InputSource.entries.forEach { source ->
            Text(sourceLabel(source), style = MaterialTheme.typography.titleSmall)
            ShortcutPattern.entries.forEach { pattern ->
                val slot = ShortcutSlot(source, pattern)
                SlotRow(slot, ui.shortcuts.action(slot)) { model.setShortcut(slot, it) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(onClick = model::applyShortcuts, enabled = ui.shortcutsEdited && !ui.actions.isRunning(GlassesSettingsModel.SHORTCUTS)) {
                Text("Apply")
            }
            TextButton(onClick = model::revertShortcuts, enabled = ui.shortcutsEdited) { Text("Revert") }
        }
    }
}

@Composable
private fun SlotRow(slot: ShortcutSlot, action: ShortcutAction, onPick: (ShortcutAction) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(patternLabel(slot.pattern), style = MaterialTheme.typography.bodyMedium)
            slotNote(slot.kind)?.let { SupportingText(it) }
        }
        when (slot.kind) {
            SlotKind.Default -> Text(defaultFunction(slot.pattern), style = MaterialTheme.typography.bodyMedium)
            else -> ChoiceButton(actionLabel(action), ShortcutAction.entries, ::actionLabel, onPick, enabled = slot.kind.editable)
        }
    }
}

/** What the user must know about a cell; null for fixed gestures, which explain themselves. */
internal fun slotNote(kind: SlotKind): String? = when (kind) {
    SlotKind.Default -> null
    SlotKind.Shortcut -> "Configure only: the glasses act, the app is not told"
    SlotKind.Unsettable -> "Configure only, not settable yet: needs newer firmware (unverified)"
}

/** The 2.4.1 "Default gestures" texts. */
internal fun defaultFunction(p: ShortcutPattern): String = when (p) {
    ShortcutPattern.SingleTap -> "Select"
    ShortcutPattern.DoubleTap -> "Return, wake display"
    else -> "Default"
}

private fun sourceLabel(s: InputSource) = when (s) {
    InputSource.LeftTouchpad -> "Left temple"
    InputSource.RightTouchpad -> "Right temple"
    InputSource.Ring -> "R1 ring"
}

private fun patternLabel(p: ShortcutPattern) = when (p) {
    ShortcutPattern.SingleTap -> "Single tap"
    ShortcutPattern.DoubleTap -> "Double tap"
    ShortcutPattern.LongPress -> "Long press"
    ShortcutPattern.TapThenLongPress -> "Tap, then long press"
    // 2.4.1 app strings triple_tap, press_hold_left, press_hold_right.
    ShortcutPattern.TripleTap -> "Triple tap"
    ShortcutPattern.PressHoldLeft -> "Press & hold left"
    ShortcutPattern.PressHoldRight -> "Press & hold right"
}

private fun actionLabel(a: ShortcutAction) = when (a) {
    // The 2.4.1 reset text: "Long-press settings will return to their default actions" (open menu).
    ShortcutAction.None -> "Default"
    ShortcutAction.EvenAi -> "Even AI"
    ShortcutAction.QuickNote -> "Quick note"
    ShortcutAction.QuickList -> "QuickList"
    else -> a.name
}
